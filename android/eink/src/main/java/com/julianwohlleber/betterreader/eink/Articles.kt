package com.julianwohlleber.betterreader.eink

import android.content.Context
import android.util.Log
import com.julianwohlleber.betterreader.audio.AudioReader
import com.julianwohlleber.betterreader.data.BookCache
import com.julianwohlleber.betterreader.data.BookSpec
import com.julianwohlleber.betterreader.data.Kind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * The articles saved with betterWeb and the books sent through it, kept on the
 * device as EPUBs. The server says which of the two each one is.
 *
 * The server's list is the truth and this is a copy of it, with one exception:
 * an article removed here is hidden at once and stays hidden until the server
 * has been told, however long the phone is offline.
 *
 * One instance per process, because the activity and [SyncJob] both use it.
 */
class Articles private constructor(private val context: Context) {

    @Serializable
    private data class Entry(
        val id: String,
        val title: String,
        val author: String = "",
        val site: String = "",
        val lang: String = "",
        val words: Int = 0,
        val added: Long = 0,
        val kind: String = "article",
    )

    sealed interface State {
        data object Idle : State
        data object Unreachable : State
        data object NoServer : State
    }

    private val folder = File(context.filesDir, "articles").apply { mkdirs() }
    private val index = File(folder, "index.json")
    private val prefs = context.getSharedPreferences("eink.articles", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val syncing = Any()

    @Volatile
    private var entries: List<Entry> = runCatching {
        json.decodeFromString<List<Entry>>(index.readText())
    }.getOrDefault(emptyList())

    private val _specs = MutableStateFlow(specs())
    val specs: StateFlow<List<BookSpec>> = _specs.asStateFlow()

    private val _state = MutableStateFlow(if (SERVER.isEmpty()) State.NoServer else State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    // MARK: - Removing

    /** Hidden, but the reader may still take it back, so not yet the server's business. */
    @Volatile
    private var undoable: String? = null

    private var hidden: Set<String>
        get() = prefs.getStringSet(KEY_HIDDEN, null).orEmpty().toSet()
        set(value) = prefs.edit().putStringSet(KEY_HIDDEN, value).apply()

    @Synchronized
    fun hide(spec: BookSpec) {
        val id = spec.id.removePrefix(PREFIX)
        undoable = id
        hidden = hidden + id
        _specs.value = specs()
    }

    @Synchronized
    fun bringBack(spec: BookSpec) {
        undoable = null
        unhide(spec.id.removePrefix(PREFIX))
    }

    /** Too late to undo: the next [sync] tells the server. */
    fun settle() {
        undoable = null
    }

    @Synchronized
    private fun unhide(id: String) {
        hidden = hidden - id
        _specs.value = specs()
    }

    // MARK: - Syncing

    /** Blocking; call it off the main thread. False when the server did not answer. */
    fun sync(): Boolean = synchronized(syncing) {
        if (SERVER.isEmpty()) return true
        try {
            for (id in hidden) if (id != undoable) {
                request("DELETE", "/api/articles/$id") { }
                drop(id)
                unhide(id)
            }
            val listed = request("GET", "/api/articles") { input ->
                json.decodeFromString<List<Entry>>(input.reader().readText())
            }.filter { ID.matches(it.id) }

            for (entry in listed) if (!file(entry.id).isFile) {
                // One that fails is tried again next time and holds up nothing.
                runCatching { download(entry.id) }.onFailure { Log.w(TAG, "download failed") }
            }
            for (gone in entries.map { it.id } - listed.map { it.id }.toSet()) drop(gone)

            val part = File(folder, "index.part")
            part.writeText(json.encodeToString(listed))
            part.renameTo(index)
            entries = listed
            _specs.value = specs()
            _state.value = State.Idle
            true
        } catch (error: Exception) {
            Log.w(TAG, "sync failed: ${error.javaClass.simpleName}")
            _state.value = State.Unreachable
            false
        }
    }

    private fun drop(id: String) {
        entries.firstOrNull { it.id == id }?.spec()?.let {
            BookCache.forget(context, it)
            AudioReader.forgetPosition(context, it)
        }
        file(id).delete()
        entries = entries.filterNot { it.id == id }
    }

    private fun download(id: String) {
        val part = File(folder, "$id.part")
        request("GET", "/api/articles/$id.epub") { input ->
            part.outputStream().use { input.copyTo(it) }
        }
        if (!part.renameTo(file(id))) throw IOException("could not store the article")
    }

    private fun <T> request(method: String, path: String, read: (java.io.InputStream) -> T): T {
        val connection = URL(SERVER + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("X-BetterWeb", "1")
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }

    // MARK: - As books

    private fun file(id: String) = File(folder, "$id.epub")

    private fun specs(): List<BookSpec> {
        val without = hidden
        return entries.filter { it.id !in without && file(it.id).isFile }.map { it.spec() }
    }

    private fun Entry.spec() = BookSpec(
        id = PREFIX + id,
        asset = "",
        title = title,
        author = author,
        // There are two voices. Anything that is not German is read by the
        // English one; the row still names the language the text is in.
        language = if (lang == "de") "de" else "en-us",
        locale = Locale.forLanguageTag(lang.ifEmpty { "en" }),
        edition = listOf(site, length(words))
            .filter { it.isNotEmpty() }.joinToString(" · "),
        kind = if (kind == "book") Kind.BOOK else Kind.ARTICLE,
        file = file(id),
    )

    private fun length(words: Int): String {
        val minutes = (words / 200).coerceAtLeast(1)
        return if (minutes < 90) "$minutes Min." else "${(minutes + 30) / 60} Std."
    }

    companion object {
        private const val TAG = "Articles"
        private const val PREFIX = "article-"
        private const val KEY_HIDDEN = "hidden"
        private val SERVER = BuildConfig.BETTERWEB_URL.trimEnd('/')
        private val ID = Regex("[0-9a-f]{16}")

        @Volatile
        private var instance: Articles? = null

        fun of(context: Context): Articles = instance ?: synchronized(this) {
            instance ?: Articles(context.applicationContext).also { instance = it }
        }
    }
}
