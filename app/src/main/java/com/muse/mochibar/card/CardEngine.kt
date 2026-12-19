package com.muse.mochibar.card

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.provider.MediaStore
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.muse.mochibar.animation.Params
import kotlin.math.abs
import kotlin.math.sqrt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One kept poster tile: grid cell, boosted color, assembly order. */
class PosterTile(
    val col: Int, val row: Int, val color: Int,
    val radius: Float,          // 0 core .. 1 edge (assembly order)
    val seedX: Float, val seedY: Float, val seedJ: Float,
    // v3.6: normalised source cell in the poster bitmap, so the tile
    // draws the photo's real local texture, not a flat average colour
    val srcL: Float, val srcT: Float, val srcR: Float, val srcB: Float
)

/** v4.1 photo details for the long-press island panel: label/value
 *  rows (拍摄时间/尺寸/大小/格式/地点), precomputed at load. */
data class PhotoDetails(val lines: List<Pair<String, String>>)

/** One photo card: bitmap + pre-sampled pixel grid for particle spawning. */
class PhotoCard(val bitmap: Bitmap, val poster: Bitmap = bitmap,
                val details: PhotoDetails? = null) {
    val image: ImageBitmap = bitmap.asImageBitmap()

    /**
     * v3.4: photo + white paper border baked into one bitmap once, so
     * the subtle absorption deformation can strip-draw border and photo
     * as a single surface (they stretch together, no seam). Border is
     * 4dp at the card's 166dp width => ~2.25px/dp on the 374px source.
     */
    val bordered: Bitmap = run {
        // v3.7 frame redesign (user: dark transparent style): slim
        // smoked-glass frame, hairline inner highlight + faint light
        // outer edge, same language as the blank home card.
        val b = 5
        val out = Bitmap.createBitmap(bitmap.width + 2 * b, bitmap.height + 2 * b,
            Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, out.height.toFloat(),
            intArrayOf(0xE63C3C44.toInt(), 0xD916161A.toInt()), null,
            Shader.TileMode.CLAMP)
        cv.drawRoundRect(0f, 0f, out.width.toFloat(), out.height.toFloat(),
            32f, 32f, p)
        p.shader = null
        val clip = android.graphics.Path().apply {
            addRoundRect(b.toFloat(), b.toFloat(), (b + bitmap.width).toFloat(),
                (b + bitmap.height).toFloat(), 27f, 27f,
                android.graphics.Path.Direction.CW)
        }
        cv.save(); cv.clipPath(clip)
        cv.drawBitmap(bitmap, b.toFloat(), b.toFloat(), p)
        cv.restore()
        // inner hairline highlight just inside the photo edge
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f
        p.color = 0x66FFFFFF
        cv.drawRoundRect(b + 1f, b + 1f, (b + bitmap.width - 1).toFloat(),
            (b + bitmap.height - 1).toFloat(), 26f, 26f, p)
        // faint light outer edge so the dark frame separates from
        // the near-black ground
        p.strokeWidth = 1.2f; p.color = 0x40FFFFFF
        cv.drawRoundRect(0.6f, 0.6f, out.width - 0.6f, out.height - 0.6f,
            31f, 31f, p)
        out
    }
    val cols = 72; val rows = 96
    val samples = IntArray(cols * rows)
    init {
        val small = Bitmap.createScaledBitmap(bitmap, cols, rows, true)
        small.getPixels(samples, 0, cols, 0, 0, cols, rows)
        if (small !== bitmap) small.recycle()
    }
    fun colorAt(u: Float, v: Float): Int {
        val x = (u * (cols - 1)).toInt().coerceIn(0, cols - 1)
        val y = (v * (rows - 1)).toInt().coerceIn(0, rows - 1)
        return samples[y * cols + x]
    }

    // ---- v3.5 pixel-mosaic poster tiles, precomputed once ----
    // Static reference: <=200 square mineral tiles on warm paper,
    // dense readable core dissolving to sparse edge scatter. We
    // score a candidate grid by radial density + color saliency,
    // keep the best POSTER_TILE_COUNT, boost colors toward the
    // brightest/most vivid version of the source area.
    val posterTiles: List<PosterTile> = run {
        val cols = Params.POSTER_COLS; val rows = Params.POSTER_ROWS
        val small = Bitmap.createScaledBitmap(poster, cols, rows, true)
        val px = IntArray(cols * rows)
        small.getPixels(px, 0, cols, 0, 0, cols, rows)
        if (small !== poster) small.recycle()
        var mr = 0f; var mg = 0f; var mb = 0f
        for (c in px) {
            mr += android.graphics.Color.red(c)
            mg += android.graphics.Color.green(c)
            mb += android.graphics.Color.blue(c)
        }
        mr /= px.size; mg /= px.size; mb /= px.size
        data class Cand(val tile: PosterTile, val score: Float)
        val cands = ArrayList<Cand>(cols * rows)
        val hsv = FloatArray(3)
        for (row in 0 until rows) for (col in 0 until cols) {
            val i = row * cols + col
            val u = (col + 0.5f) / cols; val v = (row + 0.5f) / rows
            val dx = (u - 0.5f) * 2f; val dy = (v - 0.5f) * 2f
            val r = sqrt(dx * dx + dy * dy) / 1.4142f   // 0..1
            // v3.6: gentler falloff — subject stays readable, only
            // the far corners dissolve into the paper
            // v3.9: steeper falloff so dissolving edge tiles hug
            // the subject instead of scattering to the page edges
            val density = kotlin.math.exp(-2.35f * r * r)
            val c = px[i]
            val dev = (abs(android.graphics.Color.red(c) - mr) +
                abs(android.graphics.Color.green(c) - mg) +
                abs(android.graphics.Color.blue(c) - mb)) / 765f
            android.graphics.Color.colorToHSV(c, hsv)
            val saliency = (dev * 1.6f + hsv[1] * 0.55f).coerceIn(0f, 1f)
            val score = density * 0.62f + saliency * 0.34f +
                hash01(i, 41) * 0.20f
            // brighten + saturate, keep natural variation (no neon)
            hsv[1] = (hsv[1] * 1.28f + 0.04f).coerceIn(0f, 0.92f)
            hsv[2] = (hsv[2] + (1f - hsv[2]) * 0.20f).coerceIn(0f, 1f)
            val jitter = 0.94f + hash01(i, 97) * 0.12f
            var boosted = android.graphics.Color.HSVToColor(hsv)
            boosted = android.graphics.Color.rgb(
                (android.graphics.Color.red(boosted) * jitter).toInt().coerceIn(0, 255),
                (android.graphics.Color.green(boosted) * jitter).toInt().coerceIn(0, 255),
                (android.graphics.Color.blue(boosted) * jitter).toInt().coerceIn(0, 255))
            cands.add(Cand(PosterTile(col, row, boosted, r,
                hash01(i, 37) * 2f - 1f, hash01(i, 53) * 2f - 1f,
                hash01(i, 71),
                col.toFloat() / cols, row.toFloat() / rows,
                (col + 1f) / cols, (row + 1f) / rows), score))
        }
        cands.sortByDescending { it.score }
        cands.take(Params.POSTER_TILE_COUNT).map { it.tile }
            .sortedBy { it.radius }
    }

    /** Deterministic 0..1 hash; same tiles every replay, no RNG state. */
    private fun hash01(i: Int, salt: Int): Float {
        var h = (i + 1) * 2654435761L + salt * 40503L
        h = h xor (h ushr 13); h *= 1274126177L; h = h xor (h ushr 16)
        return ((h and 0xFFFFFFL).toFloat() / 0x1000000L)
    }
}

object CardEngine {
    data class Library(
        val cards: List<PhotoCard>, val total: Int, val subtitle: String,
        val fromGallery: Boolean,
        /** v3.5: user-picked via Photo Picker (1..12, exact count). */
        val selected: Boolean = false,
        /** Bottom title override; null = "<total> new photos". */
        val title: String? = null
    )

    fun load(context: Context): Library {
        return try {
            val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val proj = arrayOf(MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT,
                MediaStore.Images.Media.SIZE, MediaStore.Images.Media.MIME_TYPE)
            val cards = mutableListOf<PhotoCard>()
            var total = 0; var latest = 0L
            context.contentResolver.query(uri, proj, null, null,
                MediaStore.Images.Media.DATE_TAKEN + " DESC")?.use { c ->
                total = c.count
                while (c.moveToNext() && cards.size < 12) {
                    val id = c.getLong(0)
                    if (latest == 0L) latest = c.getLong(1)
                    val itemUri = ContentUris.withAppendedId(uri, id)
                    val bmp = try {
                        context.contentResolver.openInputStream(itemUri)?.use { input ->
                            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                            BitmapFactory.decodeStream(input, null, opts)
                        }
                    } catch (e: Exception) { null }
                    if (bmp != null) {
                        val card = centerCrop(bmp, 374, 470)
                        val poster = centerCrop(bmp, 540, 600)
                        if (bmp !== card && bmp !== poster) bmp.recycle()
                        cards.add(PhotoCard(card, poster, galleryDetails(
                            c.getLong(1), c.getInt(2), c.getInt(3),
                            c.getLong(4), c.getString(5))))
                    }
                }
            }
            if (cards.size >= 4) {
                val fmt = SimpleDateFormat("MMM d, yyyy", Locale.US)
                val sub = if (latest > 0) fmt.format(Date(latest)) + ". Swipe to browse"
                          else "Recent photos. Swipe to browse"
                Library(cards, minOf(total, 64).coerceAtLeast(cards.size), sub, true)
            } else placeholder()
        } catch (e: Exception) { placeholder() }
    }

    /** Why one picked image could not load; shown to the user. */
    enum class DecodeFailure(val label: String) {
        PERMISSION("没有读取权限"),
        NOT_FOUND("文件不存在"),
        FORMAT("格式不支持"),
        IO("读取失败"),
        MEMORY("图片太大"),
        UNKNOWN("载入失败")
    }

    data class FileLoadResult(
        val library: Library?,
        val loadedFiles: List<java.io.File>,
        val failures: List<Pair<java.io.File, DecodeFailure>>
    )

    /**
     * v3.8: decode picked images from app-private files copied by
     * SelectionStore at pick time (no URI grants involved). Each
     * file is independent: a failure is recorded with its reason
     * and skipped, never failing the batch — including
     * OutOfMemoryError, which escaped the old per-image
     * catch (Exception) and killed whole batches.
     */
    fun loadFromFiles(files: List<java.io.File>): FileLoadResult {
        val cards = mutableListOf<PhotoCard>()
        val loaded = mutableListOf<java.io.File>()
        val failures = mutableListOf<Pair<java.io.File, DecodeFailure>>()
        for (file in files.take(Params.MOSAIC_MAX_PICK)) {
            try {
                val (bmp, reason) = decodeFile(file)
                if (bmp == null) {
                    failures.add(file to (reason ?: DecodeFailure.FORMAT))
                    continue
                }
                val card = centerCrop(bmp, 374, 470)
                val poster = centerCrop(bmp, 540, 600)
                if (bmp !== card && bmp !== poster) bmp.recycle()
                cards.add(PhotoCard(card, poster, detailsOf(file)))
                loaded.add(file)
            } catch (t: Throwable) {
                failures.add(file to when (t) {
                    is OutOfMemoryError -> DecodeFailure.MEMORY
                    is SecurityException -> DecodeFailure.PERMISSION
                    is java.io.FileNotFoundException -> DecodeFailure.NOT_FOUND
                    is java.io.IOException -> DecodeFailure.IO
                    else -> DecodeFailure.UNKNOWN
                })
            }
        }
        if (cards.isEmpty()) return FileLoadResult(null, loaded, failures)
        val n = cards.size
        val library = Library(
            cards = cards, total = n,
            subtitle = "已选 $n 张 · 点下方按钮开始",
            fromGallery = false, selected = true,
            title = if (n == 1) "1 selected photo" else "$n selected photos"
        )
        return FileLoadResult(library, loaded, failures)
    }


    /** v4.1: details from the private copy — EXIF capture time and
     *  GPS when present, bounds for resolution/format, file size.
     *  Every field degrades independently; never throws. */
    private fun detailsOf(file: java.io.File): PhotoDetails? {
        return try {
            val lines = mutableListOf<Pair<String, String>>()
            val exif = try { ExifInterface(file.absolutePath) }
                catch (t: Throwable) { null }
            val taken = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif?.getAttribute(ExifInterface.TAG_DATETIME)
            val takenText = taken?.let { formatExifTime(it) }
                ?: if (file.lastModified() > 0)
                    formatMillis(file.lastModified()) else null
            if (takenText != null) lines.add("拍摄时间" to takenText)
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            try { BitmapFactory.decodeFile(file.absolutePath, bounds) }
            catch (t: Throwable) { }
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                val rot = exif?.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL) ?: 1
                val swap = rot == ExifInterface.ORIENTATION_ROTATE_90 ||
                    rot == ExifInterface.ORIENTATION_ROTATE_270 ||
                    rot == ExifInterface.ORIENTATION_TRANSPOSE ||
                    rot == ExifInterface.ORIENTATION_TRANSVERSE
                val w = if (swap) bounds.outHeight else bounds.outWidth
                val h = if (swap) bounds.outWidth else bounds.outHeight
                lines.add("尺寸" to "$w × $h")
            }
            if (file.length() > 0) lines.add("大小" to formatBytes(file.length()))
            val fmt = bounds.outMimeType?.substringAfter('/')?.uppercase()
                ?: file.extension.uppercase().ifBlank { null }
            if (!fmt.isNullOrBlank()) lines.add("格式" to fmt)
            val latLong = FloatArray(2)
            if (exif != null && exif.getLatLong(latLong) &&
                (latLong[0] != 0f || latLong[1] != 0f)) {
                lines.add("地点" to String.format(Locale.US,
                    "%.5f, %.5f", latLong[0], latLong[1]))
            }
            if (lines.isEmpty()) null else PhotoDetails(lines)
        } catch (t: Throwable) { null }
    }

    private fun galleryDetails(takenMs: Long, w: Int, h: Int,
                               size: Long, mime: String?): PhotoDetails? {
        val lines = mutableListOf<Pair<String, String>>()
        if (takenMs > 0) lines.add("拍摄时间" to formatMillis(takenMs))
        if (w > 0 && h > 0) lines.add("尺寸" to "$w × $h")
        if (size > 0) lines.add("大小" to formatBytes(size))
        mime?.substringAfter('/')?.uppercase()?.let {
            if (it.isNotBlank()) lines.add("格式" to it)
        }
        return if (lines.isEmpty()) null else PhotoDetails(lines)
    }

    private fun formatExifTime(raw: String): String? = try {
        val parsed = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
            .parse(raw.trim())
        parsed?.let { formatMillis(it.time) }
    } catch (t: Throwable) { null }

    private fun formatMillis(ms: Long): String =
        SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA)
            .format(Date(ms))

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024 * 1024 ->
            String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024 ->
            String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    /**
     * Bounded, retrying decode of one private file. Sample size is
     * driven by long edge + pixel cap (the old both-dimensions rule
     * decoded panoramas near full size); on null/OOM it retries at
     * double sample, then falls back to ImageDecoder (API 28+,
     * covers HEIC/HEIF paths BitmapFactory may refuse).
     */
    private fun decodeFile(file: java.io.File): Pair<Bitmap?, DecodeFailure?> {
        if (!file.exists() || file.length() <= 0L) {
            return null to DecodeFailure.NOT_FOUND
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeFile(file.absolutePath, bounds)
        } catch (t: Throwable) { /* fall through to ImageDecoder */ }
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            var sample = 1
            val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
            while (longEdge / (sample * 2) >= 1600) sample *= 2
            while ((bounds.outWidth / sample).toLong() *
                   (bounds.outHeight / sample) > 4_000_000L && sample < 64) {
                sample *= 2
            }
            var lastReason: DecodeFailure = DecodeFailure.FORMAT
            while (sample <= 64) {
                try {
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
                    if (bmp != null) return orient(file, bmp) to null
                    lastReason = DecodeFailure.FORMAT
                } catch (t: OutOfMemoryError) {
                    lastReason = DecodeFailure.MEMORY
                } catch (t: Throwable) {
                    lastReason = DecodeFailure.FORMAT
                }
                sample *= 2
            }
            // BitmapFactory refused at every size: try ImageDecoder
            // before giving up (HEIC/HEIF on some OEM builds).
            decodeWithImageDecoder(file)?.let { return orient(file, it) to null }
            return null to lastReason
        }
        decodeWithImageDecoder(file)?.let { return orient(file, it) to null }
        return null to DecodeFailure.FORMAT
    }

    private fun decodeWithImageDecoder(file: java.io.File): Bitmap? {
        if (android.os.Build.VERSION.SDK_INT < 28) return null
        return try {
            val source = android.graphics.ImageDecoder.createSource(file)
            android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width; val h = info.size.height
                val longEdge = maxOf(w, h)
                if (longEdge > 1600) {
                    val scale = 1600f / longEdge
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1))
                }
            }
        } catch (t: Throwable) { null }
    }

    /** EXIF orientation from the private file; failure = as-is. */
    private fun orient(file: java.io.File, bmp: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (t: Throwable) { ExifInterface.ORIENTATION_NORMAL }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
            else -> return bmp
        }
        return try {
            val rotated = Bitmap.createBitmap(
                bmp, 0, 0, bmp.width, bmp.height, matrix, true)
            if (rotated !== bmp) bmp.recycle()
            rotated
        } catch (t: Throwable) { bmp }
    }

    private fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (src.width * scale).toInt().coerceAtLeast(w)
        val sh = (src.height * scale).toInt().coerceAtLeast(h)
        val scaled = Bitmap.createScaledBitmap(src, sw, sh, true)
        val out = Bitmap.createBitmap(scaled, (sw - w) / 2, (sh - h) / 2, w, h)
        if (scaled !== src && scaled !== out) scaled.recycle()
        return out
    }

    /** Self-drawn gradient landscapes, no external assets. */
    fun placeholder(): Library {
        val palettes = listOf(
            intArrayOf(0xFFF7A8B8.toInt(), 0xFF7A4E8F.toInt(), 0xFF2E1A47.toInt()),
            intArrayOf(0xFFF6D365.toInt(), 0xFFD98E4A.toInt(), 0xFF6B3A2A.toInt()),
            intArrayOf(0xFF9BE7C4.toInt(), 0xFF2E7D5B.toInt(), 0xFF123524.toInt()),
            intArrayOf(0xFFA8D8F7.toInt(), 0xFF4E7AB8.toInt(), 0xFF1A2E4E.toInt()),
            intArrayOf(0xFFF7C8A8.toInt(), 0xFFB86A4E.toInt(), 0xFF47231A.toInt()),
            intArrayOf(0xFFD8B8F7.toInt(), 0xFF6A4EB8.toInt(), 0xFF2A1A47.toInt()),
            intArrayOf(0xFFB8F7E0.toInt(), 0xFF4EB8A0.toInt(), 0xFF1A4740.toInt()),
            intArrayOf(0xFFF7E8A8.toInt(), 0xFFB8A04E.toInt(), 0xFF47401A.toInt())
        )
        val cards = palettes.map { pal ->
            val bmp = Bitmap.createBitmap(374, 470, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = LinearGradient(0f, 0f, 0f, 470f, pal, null, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, 374f, 470f, p)
            p.shader = null; p.color = 0xCCFFFFFF.toInt()
            cv.drawCircle(280f, 120f, 42f, p) // sun/moon
            p.color = pal[2]
            val path = android.graphics.Path().apply {
                moveTo(0f, 470f); lineTo(0f, 330f); lineTo(120f, 250f)
                lineTo(230f, 340f); lineTo(310f, 270f); lineTo(374f, 350f); lineTo(374f, 470f); close()
            }
            cv.drawPath(path, p)
            PhotoCard(bmp, Bitmap.createScaledBitmap(bmp, 540, 600, true))
        }
        return Library(cards, 64, "Lisbon, last weekend. Swipe to browse", false)
    }
}
