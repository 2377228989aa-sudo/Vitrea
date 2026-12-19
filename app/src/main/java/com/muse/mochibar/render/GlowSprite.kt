package com.muse.mochibar.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas

/**
 * Pre-rendered radial glow texture, drawn as a scaled bitmap.
 *
 * v3 crash audit: v1/v2 both returned to the launcher at ~59/64, exactly
 * when the completion flash fired. No finish()/moveTaskToBack exists in
 * the codebase. The flash (and beam/light source) built huge
 * BlendMode.Plus radial-gradient shaders every frame — a known native
 * HWUI/GPU abort risk on some OEM builds, which exits to launcher with
 * no Java crash dialog. A cached texture + drawBitmap removes per-frame
 * gradient shader creation entirely and is far cheaper at 120Hz.
 */
object GlowSprite {
    private val bitmap: Bitmap by lazy {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(
            size / 2f, size / 2f, size / 2f,
            intArrayOf(
                0xFFFFFFFF.toInt(), 0xB3FFF2DF.toInt(),
                0x33FFEFD8, 0x00000000
            ),
            floatArrayOf(0f, 0.35f, 0.7f, 1f),
            Shader.TileMode.CLAMP
        )
        cv.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        bmp
    }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()

    /** Draw glow centered at (cx,cy) with radii rx/ry, alpha 0..1. */
    fun draw(scope: DrawScope, cx: Float, cy: Float, rx: Float, ry: Float,
             alpha: Float, plus: Boolean = true) {
        if (alpha <= 0.003f || rx <= 1f || ry <= 1f) return
        if (!cx.isFinite() || !cy.isFinite() || !rx.isFinite() || !ry.isFinite()) return
        // v3.9: paint/dst are shared; poster export renders on an IO
        // thread while the UI draws — serialise to avoid torn rects
        // baking into saved images.
        synchronized(this) { drawLocked(scope, cx, cy, rx, ry, alpha, plus) }
    }

    private fun drawLocked(scope: DrawScope, cx: Float, cy: Float,
                           rx: Float, ry: Float, alpha: Float,
                           plus: Boolean) {
        paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        paint.xfermode = if (plus)
            android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
        else null
        dst.set(cx - rx, cy - ry, cx + rx, cy + ry)
        scope.drawContext.canvas.nativeCanvas.drawBitmap(bitmap, null, dst, paint)
        paint.xfermode = null
    }
}
