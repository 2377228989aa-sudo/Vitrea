package com.muse.mochibar.render

import android.content.Context
import android.graphics.Bitmap
import com.muse.mochibar.Diagnostics
import com.muse.mochibar.animation.Params
import java.io.File
import java.security.MessageDigest

/**
 * v6.3 收藏夹 (user: 长按像素画，靠近灵动岛按钮，自动展开
 * 一个长方形空间，叫收藏夹): favourite pixel posters live as
 * PNGs in app-private filesDir/favorites/, named by a content
 * hash of the sampled pixels so collecting the same poster
 * twice is a no-op (去重). Oldest-first order is the shelf
 * order (left to right; overflow stacks from the left).
 * Restart-safe: the directory itself is the index.
 */
object FavoritesStore {

    private const val DIR = "favorites"

    data class Entry(val timeMs: Long, val file: File)

    /** Content hash over a coarse pixel sample: stable for the
     *  same generated poster, cheap on a 720px bitmap. */
    private fun hashOf(bmp: Bitmap): String {
        val md = MessageDigest.getInstance("SHA-256")
        val stepX = (bmp.width / 36).coerceAtLeast(1)
        val stepY = (bmp.height / 36).coerceAtLeast(1)
        val buf = ByteArray(4)
        var y = stepY / 2
        while (y < bmp.height) {
            var x = stepX / 2
            while (x < bmp.width) {
                val p = bmp.getPixel(x, y)
                buf[0] = (p shr 24).toByte(); buf[1] = (p shr 16).toByte()
                buf[2] = (p shr 8).toByte(); buf[3] = p.toByte()
                md.update(buf)
                x += stepX
            }
            y += stepY
        }
        return md.digest().joinToString("") { "%02x".format(it) }
            .take(24)
    }

    /** Add one pixel poster. Returns true if newly collected,
     *  false if it was already in the shelf. Background thread. */
    fun add(context: Context, bmp: Bitmap): Boolean {
        if (bmp.isRecycled) return false
        return try {
            val dir = File(context.filesDir, DIR).apply { mkdirs() }
            val file = File(dir, "fav_${hashOf(bmp)}.png")
            if (file.exists() && file.length() > 0) {
                Diagnostics.step(context, "fav_add_dup")
                return false
            }
            file.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            // cap: oldest fall off the shelf
            val all = listFiles(dir)
            if (all.size > Params.FAV_MAX) {
                all.take(all.size - Params.FAV_MAX)
                    .forEach { it.delete() }
            }
            Diagnostics.step(context,
                "fav_add total=${listFiles(dir).size}")
            true
        } catch (t: Throwable) {
            Diagnostics.step(context,
                "fav_add_fail ${t.javaClass.simpleName}")
            false
        }
    }

    fun remove(context: Context, file: File): Boolean = try {
        val ok = file.delete()
        Diagnostics.step(context, "fav_remove ok=$ok")
        ok
    } catch (t: Throwable) { false }

    /** Oldest first (shelf order). Background thread. */
    fun list(context: Context): List<Entry> = try {
        listFiles(File(context.filesDir, DIR)).map { file ->
            Entry(file.lastModified(), file)
        }
    } catch (t: Throwable) { emptyList() }

    private fun listFiles(dir: File): List<File> =
        (dir.listFiles { f -> f.isFile && f.name.endsWith(".png") }
            ?.toList() ?: emptyList())
            .sortedBy { it.lastModified() }
}
