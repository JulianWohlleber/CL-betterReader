package com.julianwohlleber.betterreader.data

import android.content.Context
import android.util.Log
import com.julianwohlleber.betterreader.audio.ModelSpec
import java.io.File

/**
 * Puts a voice model where onnxruntime can mmap it.
 *
 * The model files are shipped inside the APK as assets, so the app is
 * self-contained and needs no network. onnxruntime, however, wants a path: the
 * alternative is handing it the weights as a byte array, which means the model
 * exists twice in memory on a phone with 3.8 GB of RAM. So the assets are
 * copied out once, on first launch, and the paths are used from then on.
 *
 * Copying is stamped with the APK's version code, so an install with new model
 * files replaces them and a reinstall of the same build does not pay the cost
 * again.
 */
object VoiceAssets {

    private const val TAG = "ReaderVoices"

    fun missing(context: Context, spec: ModelSpec): List<String> {
        val present = runCatching { context.assets.list(spec.directory)?.toSet() ?: emptySet() }
            .getOrDefault(emptySet())
        return spec.files.filterNot { it in present }
    }

    /**
     * Extract if needed and return the folder the model now lives in. Reports
     * progress as a fraction so the first launch can say what it is doing
     * instead of looking stuck.
     */
    fun prepare(
        context: Context,
        spec: ModelSpec,
        onProgress: (Float) -> Unit = {},
    ): File {
        val dir = File(context.filesDir, "model-${spec.directory.lowercase()}")
        val stamp = File(dir, ".version")
        val version = context.packageManager
            .getPackageInfo(context.packageName, 0).longVersionCode.toString()

        val complete = dir.isDirectory &&
            stamp.takeIf { it.isFile }?.readText() == version &&
            spec.files.all { File(dir, it).length() > 0 } &&
            (spec.phonemeTables == null || File(dir, "espeak-ng-data/phontab").length() > 0)

        if (complete) return dir

        Log.i(TAG, "extracting ${spec.label} to $dir")
        dir.deleteRecursively()
        dir.mkdirs()

        val started = System.nanoTime()
        val sizes = spec.files.map { name -> name to assetLength(context, spec, name) }
        val total = sizes.sumOf { it.second }.coerceAtLeast(1L)
        var done = 0L

        for ((name, size) in sizes) {
            copyAsset(context, "${spec.directory}/$name", File(dir, name)) { written ->
                onProgress((done + written).toFloat() / total)
            }
            done += size
            onProgress(done.toFloat() / total)
        }

        // The phoneme tables, for the models that need a frontend. One shared
        // copy in the assets, one per-model copy here — 1.8 MB, which is not
        // worth a second extraction path to avoid.
        spec.phonemeTables?.let { source ->
            copyAssetTree(context, source, File(dir, "espeak-ng-data"))
        }

        stamp.writeText(version)
        onProgress(1f)
        Log.i(TAG, "extracted in ${(System.nanoTime() - started) / 1_000_000} ms")
        return dir
    }

    private fun assetLength(context: Context, spec: ModelSpec, name: String): Long =
        runCatching { context.assets.openFd("${spec.directory}/$name").length }
            .getOrDefault(1L shl 20)

    /**
     * Copy a whole asset folder, recursively.
     *
     * `AssetManager.list` cannot tell a file from a folder: it returns an empty
     * array for a file, and also for an empty folder. espeak-ng's tables have
     * no empty folders, so an empty listing is treated as a file — try the
     * copy and let it fail loudly if it is not.
     */
    private fun copyAssetTree(context: Context, source: String, target: File) {
        val children = runCatching { context.assets.list(source) }.getOrNull().orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            copyAsset(context, source, target)
            return
        }
        target.mkdirs()
        for (child in children) copyAssetTree(context, "$source/$child", File(target, child))
    }

    private fun copyAsset(
        context: Context,
        asset: String,
        target: File,
        onWritten: (Long) -> Unit = {},
    ) {
        var written = 0L
        context.assets.open(asset).use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(1 shl 20)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    written += read
                    onWritten(written)
                }
            }
        }
    }


}
