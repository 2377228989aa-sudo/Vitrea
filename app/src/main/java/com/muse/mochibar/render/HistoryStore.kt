package com.muse.mochibar.render

import android.content.Context
import android.graphics.Bitmap
import com.muse.mochibar.Diagnostics
import com.muse.mochibar.animation.Params
import java.io.File

/**
 * v4.3 generation history: every time the chain finishes and the
 * pixel posters are generated, the clean pixel art (flat, no UI,
 * no original photo) is stored as a PNG in app-private
 * filesDir/history/, newest first, capped at Params.HISTORY_MAX.
 * The island card's 历史 button lists them with their generation
 * time; tapping one reopens that poster full-screen.
 */
object HistoryStore {

    private const val DIR = "history"

    data class Entry(val timeMs: Long, val file: File)

    /** Store one generated pixel poster. Background thread only. */
    fun record(context: Context, bitmaps: List<Bitmap>) {
        if (bitmaps.isEmpty()) return
        try {
            val dir = File(context.filesDir, DIR).apply { mkdirs() }
            val stamp = System.currentTimeMillis()
            bitmaps.forEachIndexed { i, bmp ->
                if (bmp.isRecycled) return@forEachIndexed
                val file = File(dir, "poster_${stamp}_$i.png")
                file.outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
            // prune oldest beyond the cap
            val all = listFiles(dir)
            if (all.size > Params.HISTORY_MAX) {
                all.drop(Params.HISTORY_MAX).forEach { it.delete() }
            }
            Diagnostics.step(context,
                "history_record n=${bitmaps.size} total=${listFiles(dir).size}")
        } catch (t: Throwable) {
            // history must never break the poster flow
            Diagnostics.step(context,
                "history_record_fail ${t.javaClass.simpleName}")
        }
    }

    /** Newest first. Background thread (directory scan). */
    fun list(context: Context): List<Entry> = try {
        listFiles(File(context.filesDir, DIR)).map { file ->
            Entry(timeOf(file), file)
        }
    } catch (t: Throwable) {
        emptyList()
    }

    private fun listFiles(dir: File): List<File> =
        (dir.listFiles { f -> f.isFile && f.name.endsWith(".png") }
            ?.toList() ?: emptyList())
            .sortedByDescending { timeOf(it) }

    private fun timeOf(file: File): Long {
        // poster_<millis>_<index>.png; fall back to file mtime
        val parts = file.name.removePrefix("poster_")
            .removeSuffix(".png").split("_")
        return parts.firstOrNull()?.toLongOrNull()
            ?: file.lastModified()
    }
}
