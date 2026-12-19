package com.muse.mochibar.card

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.muse.mochibar.Diagnostics
import com.muse.mochibar.animation.Params
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * v3.8 selection persistence, rebuilt after the device report
 * "显示无法载入" (picking photos ended in a load failure).
 *
 * Root causes found reviewing the v3.7 path:
 *  - The whole flow depended on transient content-URI grants.
 *    Photo Picker URIs do NOT support persistable grants, so
 *    takePersistableUriPermission threw SecurityException (swallowed)
 *    and the URI strings saved to SharedPreferences were dead on
 *    relaunch — a restored selection could never load again.
 *  - Every decode failure was swallowed as `catch -> null` with no
 *    reason recorded, so an all-fail batch was undiagnosable.
 *  - The sample-size loop required BOTH dimensions to stay large,
 *    so extreme-aspect images decoded near full size; the resulting
 *    OutOfMemoryError is an Error, not an Exception, so it escaped
 *    the per-image catch and failed the whole batch at once.
 *
 * Robust route: the moment the picker returns, copy each image's
 * original bytes through ContentResolver.openInputStream into the
 * app-private filesDir/selected/ directory, then only ever load
 * from those private files. No URI grant lifetime, no MediaStore
 * query, no permission needed after the copy. Each image is
 * copied/decoded independently: one failure is skipped and reported
 * with its reason, never failing the batch. A new import only
 * replaces the previous selection once at least one image loaded,
 * so a failed re-pick keeps the working selection.
 */
object SelectionStore {

    private const val PREFS = "selection"
    private const val KEY_FILES = "files"
    private const val KEY_LEGACY_URIS = "uris"   // v3.5-v3.7, dead grants
    private const val DIR = "selected"

    data class Result(
        val library: CardEngine.Library?,
        val successCount: Int,
        val failures: List<CardEngine.DecodeFailure>
    ) {
        /** Short human summary of why images failed, e.g. "格式不支持×2". */
        fun failureSummary(): String = failures
            .groupingBy { it }.eachCount().entries
            .joinToString("、") { (reason, n) ->
                if (n > 1) "${reason.label}×$n" else reason.label
            }
    }

    /**
     * Copy picker/document URIs into private storage and decode.
     * Runs on the caller's background thread.
     */
    fun importUris(context: Context, uris: List<Uri>): Result {
        val failures = mutableListOf<CardEngine.DecodeFailure>()
        val stamp = System.currentTimeMillis()
        val staging = File(context.filesDir, "${DIR}_import_$stamp")
        staging.mkdirs()
        val copied = mutableListOf<File>()
        uris.take(Params.MOSAIC_MAX_PICK).forEachIndexed { i, uri ->
            val ext = extensionFor(context, uri)
            val dest = File(staging, "pick_${i}.$ext")
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw FileNotFoundException("openInputStream null")
                input.use { stream ->
                    dest.outputStream().use { out -> stream.copyTo(out) }
                }
                if (dest.length() <= 0L) throw IOException("empty copy")
                copied.add(dest)
                Diagnostics.step(context,
                    "import_copy i=$i ok bytes=${dest.length()} ext=$ext")
            } catch (t: Throwable) {
                val reason = classify(t)
                failures.add(reason)
                dest.delete()
                Diagnostics.step(context,
                    "import_copy i=$i fail ${reason.name} ${t.javaClass.simpleName}")
            }
        }
        val loaded = CardEngine.loadFromFiles(copied)
        loaded.failures.forEach { (file, reason) ->
            failures.add(reason)
            file.delete()
            Diagnostics.step(context,
                "import_decode fail ${reason.name} file=${file.name}")
        }
        Diagnostics.step(context,
            "import_done ok=${loaded.loadedFiles.size} fail=${failures.size}")
        if (loaded.library == null) {
            // keep any previous working selection untouched
            staging.deleteRecursively()
            return Result(null, 0, failures)
        }
        // Promote staging to the live selection directory.
        val live = File(context.filesDir, DIR)
        live.deleteRecursively()
        val finalDir = if (staging.renameTo(live)) live else staging
        val finalFiles = loaded.loadedFiles.map { File(finalDir, it.name) }
            .filter { it.exists() }
        savePaths(context, finalFiles)
        // clean any older staging dirs left by interrupted imports
        context.filesDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("${DIR}_import_") }
            ?.forEach { it.deleteRecursively() }
        return Result(loaded.library, finalFiles.size, failures)
    }

    /**
     * Restore the persisted private-file selection. Also clears the
     * v3.5-v3.7 legacy URI record (dead grants) so an upgraded user
     * lands on a clean blank card instead of a stuck load failure.
     */
    fun loadPersisted(context: Context): Result {
        clearLegacy(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = try { prefs.getString(KEY_FILES, null) } catch (t: Throwable) { null }
        if (saved.isNullOrBlank()) return Result(null, 0, emptyList())
        val failures = mutableListOf<CardEngine.DecodeFailure>()
        val files = saved.split("\n").filter { it.isNotBlank() }.map { File(it) }
        val existing = files.filter { file ->
            val ok = file.exists() && file.length() > 0L
            if (!ok) {
                failures.add(CardEngine.DecodeFailure.NOT_FOUND)
                Diagnostics.step(context, "restore_missing file=${file.name}")
            }
            ok
        }
        val loaded = CardEngine.loadFromFiles(existing)
        loaded.failures.forEach { (file, reason) ->
            failures.add(reason)
            Diagnostics.step(context,
                "restore_decode fail ${reason.name} file=${file.name}")
        }
        if (loaded.library == null) {
            // nothing survived: reset to a clean blank card
            try { prefs.edit().remove(KEY_FILES).apply() } catch (t: Throwable) { }
            File(context.filesDir, DIR).deleteRecursively()
            Diagnostics.step(context, "restore_empty cleared")
            return Result(null, 0, failures)
        }
        savePaths(context, loaded.loadedFiles)
        Diagnostics.step(context,
            "restore_ok n=${loaded.loadedFiles.size} fail=${failures.size}")
        return Result(loaded.library, loaded.loadedFiles.size, failures)
    }

    /** Drop the pre-v3.8 URI-string record; its grants are long dead. */
    fun clearLegacy(context: Context) {
        try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.contains(KEY_LEGACY_URIS)) {
                prefs.edit().remove(KEY_LEGACY_URIS).commit()
                Diagnostics.step(context, "legacy_uri_selection_cleared")
            }
        } catch (t: Throwable) { /* never block startup */ }
    }

    private fun savePaths(context: Context, files: List<File>) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_FILES, files.joinToString("\n") { it.absolutePath })
                .remove(KEY_LEGACY_URIS)
                .apply()
        } catch (t: Throwable) { /* session-only selection */ }
    }

    private fun extensionFor(context: Context, uri: Uri): String {
        val mime = try { context.contentResolver.getType(uri) } catch (t: Throwable) { null }
        val ext = mime?.let {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(it)
        }
        if (!ext.isNullOrBlank()) return ext.lowercase()
        val fromName = uri.lastPathSegment?.substringAfterLast('.', "")
            ?.lowercase()?.takeIf { it.length in 2..5 && it.all { c -> c.isLetterOrDigit() } }
        return fromName ?: "img"
    }

    private fun classify(t: Throwable): CardEngine.DecodeFailure = when (t) {
        is SecurityException -> CardEngine.DecodeFailure.PERMISSION
        is FileNotFoundException -> CardEngine.DecodeFailure.NOT_FOUND
        is OutOfMemoryError -> CardEngine.DecodeFailure.MEMORY
        is IOException -> CardEngine.DecodeFailure.IO
        else -> CardEngine.DecodeFailure.UNKNOWN
    }
}
