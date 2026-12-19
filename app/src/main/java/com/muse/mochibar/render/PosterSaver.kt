package com.muse.mochibar.render

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.muse.mochibar.card.PhotoCard
import java.io.File
import java.io.FileOutputStream

/**
 * v3.6 poster save: off-screen high-res render of the current poster
 * (pixel art only, or the whole page = original + pixel art), saved
 * to Pictures/MochiDynamicBar. No UI buttons or island in the image.
 * Android 10+ via MediaStore (no permission); older via public dir.
 */
object PosterSaver {

    fun save(
        context: Context, card: PhotoCard, pageIndex: Int,
        wholePage: Boolean
    ): Boolean {
        // v3.9: pixel-only is rendered as its own clean warm-paper
        // page (drawPixelPoster), not cropped from the whole page —
        // the crop inherited the photo seam bleed at its top edge.
        // Export contains only photo/paper/tiles/caption: no UI,
        // no toast, no buttons, no island (off-screen canvas).
        val out = if (wholePage) {
            renderPage(card, pageIndex, 1080, 2160)
        } else {
            renderPixel(card, pageIndex, 1080)
        } ?: return false
        val name = "MochiPoster_${System.currentTimeMillis()}" +
            (if (wholePage) "_page" else "_pixel") + ".png"
        val ok = try {
            if (Build.VERSION.SDK_INT >= 29) {
                saveViaMediaStore(context, out, name)
            } else {
                saveLegacy(context, out, name)
            }
        } catch (t: Throwable) {
            false
        }
        out.recycle()
        return ok
    }

    /**
     * v4.3 share: render the current pixel art (flat, clean — no
     * UI, no pillars mid-air, no original photo) to cache storage
     * and hand it to the system share sheet via FileProvider.
     * Returns false on any failure so the UI can say so.
     * Background thread for the render; chooser launch is posted
     * back by the caller if needed (startActivity is safe here
     * with the activity context).
     */
    /** Render + write the share PNG; null on failure. IO thread. */
    fun shareFile(
        context: Context, card: PhotoCard, pageIndex: Int
    ): File? {
        val out = renderPixel(card, pageIndex, 1080) ?: return null
        return try {
            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            val file = File(dir,
                "MochiPixel_${System.currentTimeMillis()}.png")
            val ok = file.outputStream().use { stream ->
                out.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            if (ok && file.length() > 0L) file else null
        } catch (t: Throwable) {
            null
        } finally {
            out.recycle()
        }
    }

    /** Launch the system share sheet for a prepared file. UI thread. */
    fun launchShare(context: Context, file: File): Boolean = try {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context, context.packageName + ".fileprovider", file)
        val intent = android.content.Intent(
            android.content.Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent
                .FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            android.content.Intent.createChooser(intent, "分享像素画"))
        true
    } catch (t: Throwable) {
        false
    }

    /** v4.4: save an already-rendered bitmap (history poster) to
     *  Pictures/MochiDynamicBar. IO thread. */
    fun saveBitmap(context: Context, bmp: Bitmap): Boolean {
        val name = "MochiPoster_${System.currentTimeMillis()}_pixel.png"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                saveViaMediaStore(context, bmp, name)
            } else {
                saveLegacy(context, bmp, name)
            }
        } catch (t: Throwable) {
            false
        }
    }

    private fun renderPage(
        card: PhotoCard, pageIndex: Int, width: Int, height: Int
    ): Bitmap? = try {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = androidx.compose.ui.graphics.Canvas(bmp.asImageBitmap())
        val density = object : Density {
            override val density: Float = 1f
            override val fontScale: Float = 1f
        }
        CanvasDrawScope().draw(
            density, LayoutDirection.Ltr, canvas,
            Size(width.toFloat(), height.toFloat())
        ) {
            // scale in 360-base units, matching the on-screen poster
            RenderEngine.drawPoster(
                this, card, pageIndex, 1f, 1f, width / 360f)
        }
        bmp
    } catch (t: Throwable) {
        null
    }

    private fun renderPixel(
        card: PhotoCard, pageIndex: Int, size: Int
    ): Bitmap? = try {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = androidx.compose.ui.graphics.Canvas(bmp.asImageBitmap())
        val density = object : Density {
            override val density: Float = 1f
            override val fontScale: Float = 1f
        }
        CanvasDrawScope().draw(
            density, LayoutDirection.Ltr, canvas,
            Size(size.toFloat(), size.toFloat())
        ) {
            RenderEngine.drawPixelPoster(
                this, card, pageIndex, size / 360f)
        }
        bmp
    } catch (t: Throwable) {
        null
    }

    private fun saveViaMediaStore(
        context: Context, bmp: Bitmap, name: String
    ): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/MochiDynamicBar")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        var ok = false
        try {
            resolver.openOutputStream(uri)?.use { stream ->
                ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
        } catch (t: Throwable) {
            ok = false
        }
        if (ok) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            try {
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) { /* still saved */ }
        } else {
            try {
                resolver.delete(uri, null, null)
            } catch (t: Throwable) { }
        }
        return ok
    }

    private fun saveLegacy(
        context: Context, bmp: Bitmap, name: String
    ): Boolean {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_PICTURES), "MochiDynamicBar")
        if (!dir.exists() && !dir.mkdirs()) return false
        val file = File(dir, name)
        val ok = FileOutputStream(file).use { stream ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        if (ok) {
            MediaScannerConnection.scanFile(
                context, arrayOf(file.absolutePath),
                arrayOf("image/png"), null)
        }
        return ok
    }
}
