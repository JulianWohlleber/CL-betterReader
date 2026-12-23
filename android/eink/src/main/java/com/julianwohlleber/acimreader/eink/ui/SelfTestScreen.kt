package com.julianwohlleber.acimreader.eink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.julianwohlleber.acimreader.data.BookSpec
import com.julianwohlleber.acimreader.eink.Panel
import com.julianwohlleber.acimreader.eink.ReaderModel
import com.julianwohlleber.acimreader.eink.SelfTest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The measurement, on the device, read off the screen.
 *
 * This screen is not a convenience. No phone was attached to the machine this
 * was built on and the owner installs the APK himself, so there is no
 * `adb logcat` for the target: the numbers that decide whether this reader
 * works at all can only arrive this way. The estimate it is there to replace is
 * written on the screen next to the result, so the two can be compared rather
 * than one quietly standing in for the other.
 */
@Composable
fun SelfTestScreen(model: ReaderModel) {
    val p = paper()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val light by model.lightVoice.collectAsStateWithLifecycle()
    val openBook by model.spec.collectAsStateWithLifecycle()

    var book by remember { mutableStateOf<BookSpec>(openBook ?: SelfTest.books.first()) }
    var threads by remember { mutableIntStateOf(0) }   // 0 = whatever the app uses
    var running by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<SelfTest.Result>>(emptyList()) }

    val partials by model.panel.partials.collectAsStateWithLifecycle()
    val flashing by model.panel.flashing.collectAsStateWithLifecycle()
    val underruns = model.reader.underrunCount

    Column(Modifier.fillMaxSize().background(p.paper)) {
        ScreenHeading("Selbsttest", onBack = { model.back() })
        Rule(strong = true)

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {

            Section("Dieses Gerät")
            for ((key, value) in SelfTest.device()) Fact(key, value)

            Section("Buch")
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Measure.margin, vertical = Measure.unit),
                horizontalArrangement = Arrangement.spacedBy(Measure.unit),
            ) {
                for (option in SelfTest.books) {
                    PaperButton(
                        option.title,
                        Modifier.weight(1f),
                        filled = option == book,
                        enabled = !running,
                    ) { book = option }
                }
            }
            Fact("Stimme", SelfTest.voiceFor(book, light).label)

            Section("Geschwindigkeit")
            Note(
                "Gemessen wird dieselbe Satzleiter wie in android/BENCHMARK.md: " +
                    "4, 8, 12, 16, 20 und 26 Wörter. RTF ist Rechenzeit geteilt " +
                    "durch Sprechdauer. Über 1,0 bleibt die Stimme stehen, und " +
                    "kein Vorlauf holt das auf."
            )
            Note(
                "Die Schätzung vor dieser Messung war 0,4–0,8 im Mittel " +
                    "(volle Stimme, aus Messungen auf zwei anderen Rechnern " +
                    "hochgerechnet). Was hier steht, gilt."
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Measure.margin, vertical = Measure.unit),
                horizontalArrangement = Arrangement.spacedBy(Measure.unit),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (option in listOf(0, 1, 2, 4)) {
                    PaperButton(
                        if (option == 0) "auto" else "$option",
                        Modifier.weight(1f),
                        filled = option == threads,
                        enabled = !running,
                    ) { threads = option }
                }
            }
            Note("Threads. „auto“ ist, was die App selbst wählt.")

            Row(
                Modifier.fillMaxWidth().padding(horizontal = Measure.margin, vertical = Measure.unit),
                horizontalArrangement = Arrangement.spacedBy(Measure.unit),
            ) {
                PaperButton("Messen", Modifier.weight(1f), enabled = !running, filled = true) {
                    running = true
                    scope.launch {
                        val spec = SelfTest.voiceFor(book, light)
                        val n = if (threads == 0) {
                            com.julianwohlleber.acimreader.audio.SpeechEngine.threadCount()
                        } else {
                            threads
                        }
                        val outcome = runCatching {
                            SelfTest.run(context, spec, book, n) { note = it }
                        }
                        outcome
                            .onSuccess { results = listOf(it) + results }
                            .onFailure { note = it.message ?: "Messung fehlgeschlagen" }
                        if (outcome.isSuccess) note = null
                        running = false
                    }
                }
                PaperButton("Leeren", Modifier.weight(1f), enabled = !running && results.isNotEmpty()) {
                    results = emptyList()
                }
            }
            note?.let { Note(it) }

            for (result in results) ResultCard(result)

            Section("War es lückenlos?")
            Note(
                "AudioTrack.getUnderrunCount() zählt jedes Mal, wenn die " +
                    "Tonspur leer lief. Über einen Lauf von Sätzen darf der " +
                    "Zähler sich nicht bewegen. Das wird gezählt, nicht gehört."
            )
            Fact("Leerläufe", underruns.toString())
            if (openBook == null) {
                Note("Für diesen Zähler ein Buch öffnen und ein paar Sätze vorlesen lassen.")
            }

            Section("Schirm")
            Note(
                "Teil-Auffrischungen seit der letzten Vollbild-Auffrischung. " +
                    "Das Schwarzbild ist die einzige herstellerunabhängige Art, " +
                    "eine Vollbild-Auffrischung anzufordern — ob dieser Schirm " +
                    "darauf anspricht, ist hier nicht gemessen worden."
            )
            Fact("Auffrischungen", partials.toString())
            Row(Modifier.fillMaxWidth().padding(horizontal = Measure.margin, vertical = Measure.unit)) {
                PaperButton("Jetzt auffrischen", Modifier.fillMaxWidth(), enabled = !flashing) {
                    scope.launch {
                        model.panel.beginFlash()
                        delay(Panel.FLASH_MS)
                        model.panel.endFlash()
                    }
                }
            }

            Spacer(Modifier.height(Measure.x(3f)))
        }
    }
}

@Composable
private fun Fact(key: String, value: String) {
    val p = paper()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Measure.margin, vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        BasicText(key, style = PaperType.mono.copy(color = p.ink), modifier = Modifier.weight(1f))
        Spacer(Modifier.width(Measure.unit))
        BasicText(
            value,
            style = PaperType.mono.copy(color = p.ink),
            modifier = Modifier.weight(1.4f),
        )
    }
}

/** One run of the ladder, as a table and one sentence of verdict. */
@Composable
private fun ResultCard(result: SelfTest.Result) {
    val p = paper()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Measure.margin, vertical = Measure.unit)
            .border(Measure.ruleStrong, p.ink)
            .padding(Measure.unit),
    ) {
        BasicText(
            "${result.label} · ${result.threads} Threads",
            style = PaperType.title(16f).copy(color = p.ink),
        )
        Spacer(Modifier.height(6.dp))
        TableRow("Wörter", "Ton", "Rechnen", "RTF", head = true)
        Rule()
        for (row in result.rows) {
            TableRow(
                row.words.toString(),
                "%.2f".format(row.audio),
                "%.2f".format(row.synthesis),
                "%.3f".format(row.rtf),
            )
        }
        Rule(strong = true)
        TableRow(
            "gesamt",
            "%.2f".format(result.audio),
            "%.2f".format(result.synthesis),
            "%.3f".format(result.rtf),
            head = true,
        )
        Spacer(Modifier.height(6.dp))
        Fact("schlechtester Satz", "%.3f".format(result.worst))
        Fact("Laden", "${result.loadMs} ms")
        Fact("Auspacken", "${result.extractMs} ms")
        Fact("Abtastrate", "${result.sampleRate} Hz")
        Spacer(Modifier.height(6.dp))
        // The verdict inverted, because it is the one line that has to be
        // readable from arm's length.
        Box(Modifier.fillMaxWidth().background(p.ink).padding(8.dp)) {
            BasicText(result.verdict, style = PaperType.title(16f).copy(color = p.paper))
        }
    }
}

@Composable
private fun TableRow(a: String, b: String, c: String, d: String, head: Boolean = false) {
    @Suppress("UNUSED_PARAMETER") val unused = head
    val p = paper()
    val style = PaperType.mono.copy(color = p.ink)
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        for ((text, weight) in listOf(a to 1.0f, b to 1.0f, c to 1.1f, d to 1.0f)) {
            BasicText(text, style = style, modifier = Modifier.weight(weight), maxLines = 1)
        }
    }
}
