package com.muse.mochibar.dynamicbar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import com.muse.mochibar.animation.Params
import com.muse.mochibar.morph.MorphEngine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class BarMode { IDLE, INFO, BACKING_UP, SAVED, PAUSED }

/** Independent state for the interactive top bar (InteractiveTopBar). */
class DynamicBarState {
    var mode: BarMode = BarMode.IDLE
    var expand: Float = 0f        // 0 collapsed capsule, 1 expanded
    var pressScale: Float = 1f
    var count: Int = 0
    var total: Int = 64
    var progress: Float = 0f
    var mouthStrength: Float = 0f // gooey mouth depth factor
    var intake: Float = 0f        // island liquid intake deformation 0..1
    var recoil: Float = 0f        // elastic recoil after flash (-1..1)
    var light: Float = 0f         // light-source response 0..1 (rim/glass)
    var time: Float = 0f
    // v3.4: island anchor = display cutout center (360-base units),
    // set at runtime; fallback matches Xiaomi 15 system island.
    var anchorCenterX: Float = 180f
    var anchorCenterY: Float = Params.FALLBACK_CENTER_Y
    // v4.1 long-press detail panel: 0 capsule .. 1 expanded panel,
    // animated by spring in MainActivity; geometry morphs
    // continuously between the two (never a hard cut).
    var detail: Float = 0f
    var detailLines: List<Pair<String, String>> = emptyList()
    // v4.3: pre-rendered pixel-art bitmap for the expanded card
    // image area (pixel art only, never the original photo).
    var detailBitmap: android.graphics.Bitmap? = null
    // v4.4 expanded gallery: every card on show, focused one wide
    // in the middle, neighbours as narrow strips on both sides.
    var galleryItems: List<GalleryItem> = emptyList()
    var galleryFocus: Float = 0f   // fractional, animated on switch
    // v5.2: expanded-gallery animation clock. Advanced by the
    // frame loop whenever the island is expanded, independent
    // of controller.paused / phase, so the pixel pillars keep
    // rising and falling in the expanded view.
    var detailTime: Float = 0f
    // v6.3 收藏夹: the same island morph opens as a rectangular
    // favourites shelf (tap island / drag pixel art onto it)
    // instead of the gallery (pull-down / long-press island).
    // v6.5 history one-take: 0 = expanded island, 1 = the same
    // island (gallery subject unchanged) expanded to full screen.
    // Driven by panelProgress while panelKind == 1 in MainActivity.
    var historyExpand: Float = 0f
    var screenHUnits: Float = 800f
    // v6.7 device screen corner radii (360-base units), read
    // from WindowInsets roundedCorner (API 31+) in MainActivity;
    // fallback estimate until/if the device reports none.
    var screenCornerTL: Float = 28f
    var screenCornerTR: Float = 28f
    var screenCornerBR: Float = 28f
    var screenCornerBL: Float = 28f
    // v6.7 true while the history spring is travelling: pillar
    // clusters freeze and glass goes lite so the expansion
    // itself owns the frame budget.
    var historyMoving: Boolean = false
    var favMode: Boolean = false
    var favItems: List<FavItem> = emptyList()
    var favHover: Boolean = false  // dragged card is over the shelf
}

/** One favourite pixel poster on the shelf. [colors] is a
 *  coarse sampled grid of the stored bitmap, captured once at
 *  load so the pillar clusters animate without per-frame
 *  getPixel calls. */
class FavItem(
    val bitmap: android.graphics.Bitmap?,
    val file: java.io.File,
    val timeMs: Long,
    val colors: IntArray,
    val cols: Int,
    val rows: Int
)

/**
 * One island-gallery card. [card] is set for live selection photos
 * (pixel pillars animate on those); history entries carry only
 * their stored pixel bitmap; a blank item is an empty glass strip
 * (single photo, no history yet — never a duplicated fake photo).
 */
class GalleryItem(
    val bitmap: android.graphics.Bitmap?,
    val card: com.muse.mochibar.card.PhotoCard?,
    val pageIndex: Int,
    val lines: List<Pair<String, String>>,
    val historyFile: java.io.File? = null,
    val blank: Boolean = false
)

object DynamicBar {
    private var cachedLinesRef: List<Pair<String, String>>? = null
    private var cachedPanelW: Float = Params.DETAIL_CARD_W
    private val clipRadii = FloatArray(8)
    const val COLLAPSED_W = Params.BAR_COLLAPSED_W
    const val EXPANDED_W = Params.BAR_EXPANDED_W
    const val COLLAPSED_H = Params.BAR_COLLAPSED_H
    const val EXPANDED_H = Params.BAR_EXPANDED_H
    const val TOP = Params.BAR_TOP

    /** Bar geometry in 360-base units; shared by Canvas morph layer and
     *  the mochi-compose glass button overlay so they fuse seamlessly. */
    data class Geometry(val w: Float, val h: Float, val top: Float,
                        val mouthW: Float, val waveAmp: Float, val sag: Float,
                        val wavePhase: Float = 0f,
                        val cx: Float = 180f, val centerY: Float = Params.FALLBACK_CENTER_Y,
                        // actual mochi-button visual center (top + h/2);
                        // intake/recoil shift it off the anchor line, and
                        // the v3.5 wave must emanate from the button
                        // itself, so it reads this, not the anchor
                        val visualCenterY: Float = Params.FALLBACK_CENTER_Y,
                        // v4.2 morphing corner radius (360-base):
                        // h/2 capsule -> ~26 rounded rectangle
                        val cornerR: Float = h / 2f,
                        // v4.3 button strip height inside the
                        // expanded card (0 while collapsed)
                        val detailStripH: Float = 0f,
                        // v4.7 empty breathing space inside the
                        // expanded view above the gallery
                        val detailTopPad: Float = 0f,
                        // v6.7 per-corner radii: history expansion
                        // interpolates each corner to the device
                        // screen corner so the full-screen page
                        // hugs the physical display curve.
                        val cornerTL: Float = cornerR,
                        val cornerTR: Float = cornerR,
                        val cornerBR: Float = cornerR,
                        val cornerBL: Float = cornerR) {
        /** Single intake anchor: wave mean surface, light
         *  source, beam top and particle target all read this
         *  one Y (v5.9: bottom edge + sag + mean wave offset),
         *  so the glow can never detach below the island. */
        val mouthTipY: Float get() = top + h + sag + waveAmp * 0.30f
    }

    fun geometry(st: DynamicBarState): Geometry {
        val e = st.expand.coerceIn(0f, 1f)
        val intake = st.intake.coerceIn(0f, 1f)
        val breathe = 1f + 0.004f * sin(st.time * 5.2f) * st.light
        val w = (COLLAPSED_W + (EXPANDED_W - COLLAPSED_W) * e) *
            st.pressScale * breathe * (1f - 0.026f * intake - 0.030f * st.recoil)
        val h = (COLLAPSED_H + (EXPANDED_H - COLLAPSED_H) * e) *
            (1f + 0.085f * intake + 0.055f * st.recoil +
                0.012f * st.mouthStrength * sin(st.time * 8f))
        // center line anchored to cutout; expand/intake/recoil grow
        // around it, top never leaves the screen
        val centerY = st.anchorCenterY.coerceIn(Params.CENTER_Y_MIN, Params.CENTER_Y_MAX)
        val top = (centerY - h / 2f + 2.6f * intake - 1.5f * st.recoil)
            .coerceAtLeast(1f)
        // v5.9 (user: intake deformation becomes a water wave,
        // as wide as the particle entry band, amplitude just a
        // hint): bottom edge ripples with a small travelling
        // sine, amplitude breathing with intake and flattening
        // elastically through the recoil; body pinch/probe
        // (w/h/top above) kept. One continuous barPath in the
        // island's own black, no blob, no protruding layer.
        val mouthBreathe = 0.86f + 0.14f * sin(st.time * 7.5f) *
            st.mouthStrength
        val waveAmp = Params.WAVE_AMP * intake * mouthBreathe *
            (1f - 0.55f * st.recoil.coerceIn(-1f, 1f))
                .coerceAtLeast(0.15f)
        val wavePhase = st.time * Params.WAVE_SPEED
        val mouthW = Params.MOUTH_W * (1f + 0.34f * intake)
        val sag = Params.MOUTH_SAG * intake + 0.8f * st.mouthStrength
        // v4.1 detail panel morph: capsule grows into a rounded
        // panel hanging from the island anchor; mouth/sag melt
        // away as it opens. v4.3 Q弹: the jelly spring drives
        // st.detail past 1 (overshoot) and below 0 on close
        // (undershoot); geometry extrapolates both ways so the
        // card visibly冲过目标再回弹 settle.
        val d = st.detail.coerceIn(-0.03f, 1.05f)
        if (d <= 0.001f && d >= -0.001f) {
            return Geometry(w, h, top, mouthW, waveAmp, sag,
                wavePhase = wavePhase,
                cx = st.anchorCenterX, centerY = centerY,
                visualCenterY = top + h / 2f, cornerR = h / 2f)
        }
        // v4.3: expanded CARD in the responsive-card reference's
        // spirit — fixed card size, the cover-crop image window
        // pulls open inside it, absolute corner radius constant
        // through the morph (the path clamps it to the capsule
        // while small, so the strip reads as a pill and the card
        // as a rounded rectangle with the same radius). Width
        // still breathes a little with the detail text length
        // (v4.2 按内容形变), height = image area + button strip.
        // v6.7: geometry() runs many times per frame (every
        // overlay + both draw layers); measuring caption text
        // each call was pure waste — cache by lines identity.
        val panelW = if (st.detailLines === cachedLinesRef) {
            cachedPanelW
        } else {
            val lines = st.detailLines.take(5)
            detailValuePaint.textSize = 12.5f
            var widest = 0f
            for ((label, value) in lines) {
                val rowW = detailValuePaint
                    .measureText("$label $value")
                if (rowW > widest) widest = rowW
            }
            val w = (Params.DETAIL_CARD_W +
                (widest - 220f).coerceIn(-16f, 8f))
                .coerceIn(300f, 332f)
            cachedLinesRef = st.detailLines
            cachedPanelW = w
            w
        }
        // v4.7: panel = top empty space + gallery + button strip;
        // the morph still grows out of the island anchor above it
        val panelH = if (st.favMode)
            Params.FAV_TOP_PAD + Params.FAV_IMAGE_H +
                Params.DETAIL_STRIP_H
        else Params.DETAIL_GALLERY_TOP_PAD +
            Params.DETAIL_IMAGE_H + Params.DETAIL_STRIP_H
        // v4.8 (user: 直接在原灵动岛展开，而不是整个展开页面
        // 向下): the panel grows IN PLACE out of the island —
        // its top edge stays pinned to the island's own top edge
        // for the whole morph, the body extends downward and
        // sideways from there, and collapse shrinks back into
        // the same spot. No whole-page downward travel (the
        // v4.5-v4.7 mTop interpolation to DETAIL_PANEL_TOP read
        // as the page sliding down). Breathing room above the
        // gallery lives INSIDE the view (DETAIL_GALLERY_TOP_PAD).
        // v4.4 squash & stretch, toned right down (user: 太 q 弹
        // 了，别那么夸张): a hint of vertical stretch on the small
        // remaining overshoot, a hint of sideways bulge on rebound.
        val over = (d - 1f).coerceAtLeast(0f)
        val under = (-d).coerceAtLeast(0f)
        val mw = (w + (panelW - w) * d) *
            (1f - 0.10f * over + 0.15f * under)
        val mh = (h + (panelH - h) * d) *
            (1f + 0.06f * over - 0.10f * under)
        val mTop = top
        val panelCx = st.anchorCenterX.coerceIn(
            panelW / 2f + 8f, 360f - panelW / 2f - 8f)
        val mcx = st.anchorCenterX +
            (panelCx - st.anchorCenterX) * d.coerceIn(0f, 1f)
        val melt = (1f - d).coerceIn(0f, 1f)
        val stripH = Params.DETAIL_STRIP_H * d.coerceIn(0f, 1.05f)
        val topPad = (if (st.favMode) Params.FAV_TOP_PAD
            else Params.DETAIL_GALLERY_TOP_PAD) *
            d.coerceIn(0f, 1.05f)
        // v6.5 history one-take (user: 点击历史时，从展开的灵动岛
        // 扩展到全屏，画廊不变，通过画廊为主体体现一镜到底):
        // the SAME geometry keeps growing — width to the full
        // 360, top edge to 0, height to the screen, corner radius
        // melting to 0. The gallery is drawn from this geometry
        // (slots fill the width, image height = h - strip - pad),
        // so the focused card and its side strips only scale and
        // translate with the container: no hard cut, no relayout,
        // content identical through the whole move. The strip
        // below the gallery grows into the history grid area and
        // the top pad into the title space; closing reverses the
        // exact same interpolation back into the expanded island.
        val hx = if (st.favMode) 0f else
            st.historyExpand.coerceIn(-0.05f, 1.05f)
        if (hx <= 0.001f && hx >= -0.001f) {
            return Geometry(mw, mh, mTop, mouthW * melt,
                waveAmp * melt, sag * melt, wavePhase = wavePhase,
                cx = mcx, centerY = centerY,
                visualCenterY = mTop + mh / 2f,
                cornerR = Params.DETAIL_CORNER_R,
                detailStripH = stripH, detailTopPad = topPad)
        }
        val screenH = st.screenHUnits.coerceAtLeast(mh)
        val galleryH = Params.DETAIL_IMAGE_H +
            (384f - Params.DETAIL_IMAGE_H) * hx.coerceIn(0f, 1f)
        val fullStrip = (screenH - 96f - galleryH).coerceAtLeast(120f)
        // v6.7 Q弹 spring overshoot (hx slightly > 1) pushes the
        // edges a hair past the screen and the corners a hair
        // tighter, then it settles exactly edge-to-edge with
        // each corner radius equal to the device screen corner
        // (user: 展开页面四周没有铺满，展开过程没有适配机型的
        // 圆角). Closing undershoots below the expanded island
        // the same elastic way. No margin survives at rest:
        // width 360, top 0, height = full screen height.
        val hw = mw + (360f - mw) * hx
        val hh = mh + (screenH - mh) * hx
        val hTop = mTop * (1f - hx)
        val hcx = mcx + (180f - mcx) * hx
        fun corner(screen: Float): Float =
            (Params.DETAIL_CORNER_R +
                (screen - Params.DETAIL_CORNER_R) * hx)
                .coerceAtLeast(0f)
        val cTL = corner(st.screenCornerTL)
        val cTR = corner(st.screenCornerTR)
        val cBR = corner(st.screenCornerBR)
        val cBL = corner(st.screenCornerBL)
        return Geometry(hw, hh, hTop, mouthW * melt * (1f - hx),
            waveAmp * melt * (1f - hx), sag * melt * (1f - hx),
            wavePhase = wavePhase, cx = hcx, centerY = centerY,
            visualCenterY = hTop + hh / 2f,
            cornerR = (cTL + cTR + cBR + cBL) / 4f,
            detailStripH = stripH + (fullStrip - stripH) * hx,
            detailTopPad = topPad + (96f - topPad) * hx,
            cornerTL = cTL, cornerTR = cTR,
            cornerBR = cBR, cornerBL = cBL)
    }

    /**
     * v5.3 top-bar glass gradient (user: 加上顶栏玻璃渐变):
     * a full-width translucent glass band behind the island that
     * dissolves into the content below on a smootherstep curve —
     * no hard edge under the top bar, same handover language as
     * the gallery/button glass band. Height and density follow
     * the island state: it thins while absorbing (v5.5: fully
     * dissolved, no rectangular band on the black stage) and
     * stretches with the
     * detail panel, thinning so the gallery stays clear.
     * Drawn over content, under the morph/button layers.
     */
    fun drawTopGlassGradient(scope: DrawScope, st: DynamicBarState,
                             scale: Float, alphaScale: Float = 1f) {
        val g = geometry(st)
        val detail = st.detail.coerceIn(0f, 1f)
        val intake = st.intake.coerceIn(0f, 1f)
        // v5.5 (user: 吸入特效的时候上方为啥会有矩形的东西):
        // the band showed as a visible rectangle on the black
        // absorption stage — the seam hairline plus the sheen
        // rect hard-clipped at bandBottom. Fixes: seam deleted,
        // sheen is a radial glow that reaches zero well inside
        // the band (never clipped), the tail is longer, and
        // density DROPS while absorbing so the gradient fully
        // dissolves into the black stage. No visible rectangular
        // boundary in any phase.
        val bandBottom = (g.mouthTipY + 96f + 40f * intake) * scale
        if (bandBottom <= 1f || alphaScale <= 0.01f) return
        val density = (0.34f - 0.20f * intake + 0.06f * st.light -
            0.14f * detail).coerceIn(0.05f, 0.48f) * alphaScale
        val tint = Color(0xFF0B0B0E)
        val stops = Array(13) { i ->
            val f = i / 12f
            val sm = 1f - f * f * f * (f * (f * 6f - 15f) + 10f)
            f to tint.copy(alpha = density * sm * sm)
        }
        with(scope) {
            drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    colorStops = stops, startY = 0f, endY = bandBottom),
                Offset(0f, 0f), Size(size.width, bandBottom))
            // glass sheen pooling around the island: radial glow
            // whose radius ends above bandBottom, alpha zero at
            // its rim — no clipped rectangle edge anywhere
            val cx = g.cx * scale
            val cy = (g.top + g.h * 0.5f) * scale
            val sheenR = (g.w * 0.72f + 34f) * scale
            drawCircle(
                androidx.compose.ui.graphics.Brush.radialGradient(
                    listOf(
                        Color.White.copy(alpha =
                            (0.045f + 0.06f * st.light) * alphaScale *
                                (1f - detail * 0.6f) *
                                (1f - 0.55f * intake)),
                        Color.Transparent),
                    center = Offset(cx, cy), radius = sheenR),
                sheenR, Offset(cx, cy))
        }
    }

    /** Morph layer under the mochi glass button: liquid island body
     *  as one continuous path, clean bottom edge (v5.5: no mouth
     *  lump); swallowed particles show as a light ring flowing
     *  around the button contour. The button supplies the glass
     *  material + interaction on top. */
    fun drawMorph(scope: DrawScope, st: DynamicBarState, scale: Float,
                  ringLevel: Float = 0f, ringColor: Color = Color.White,
                  ringPalette: FloatArray? = null) {
        val cx = geometry(st).cx * scale
        val e = st.expand.coerceIn(0f, 1f)
        val intake = st.intake.coerceIn(0f, 1f)
        val g = geometry(st)
        val w = g.w * scale; val h = g.h * scale; val top = g.top * scale
        val path = MorphEngine.barPath(cx, top, w, h,
            g.mouthW * scale, g.waveAmp * scale, g.sag * scale,
            g.cornerR * scale, g.wavePhase,
            cornerTL = g.cornerTL * scale,
            cornerTR = g.cornerTR * scale,
            cornerBR = g.cornerBR * scale,
            cornerBL = g.cornerBL * scale)
        with(scope) {
            MorphEngine.drawRim(this, path, 0.45f + 0.55f * e, st.light, scale)
            drawPath(path, MorphEngine.glassBrush(top, h, st.light,
                st.detail.coerceIn(0f, 1f), intake))
            // ring only on the capsule, never around the
            // expanded gallery panel
            if (st.detail < 0.02f) MorphEngine.drawIntakeRing(
                this, cx, top, w, h, g.cornerR * scale,
                ringLevel, ringColor, st.time, scale,
                mouthHalfW = g.mouthW * scale * 0.46f,
                tipY = g.mouthTipY * scale, intake = intake,
                palette = ringPalette)
        }
    }

    /** Content drawn inside the mochi glass button (camera dot, progress
     *  ring / Saved check, count). Scope size = button size in px. */
    fun drawContent(scope: DrawScope, st: DynamicBarState) {
        val g = geometry(st)
        if (g.w <= 0f) return
        val scale = scope.size.width / g.w
        val cx = scope.size.width / 2f
        val w = scope.size.width
        val cy = scope.size.height / 2f
        val e = st.expand.coerceIn(0f, 1f)
        with(scope) {
            if (st.detail > 0.02f) {
                if (st.favMode) drawFavorites(st, g, scale)
                else drawDetailCard(st, g, scale)
                return@with
            }
            val camX = cx - w / 2f + 17f * scale
            drawCircle(Color(0xFF14141A), 5f * scale, Offset(camX, cy))
            drawCircle(Color(0xFF2A3550), 2f * scale, Offset(camX, cy))
            if (e > 0.3f) {
                val a = ((e - 0.3f) / 0.7f).coerceIn(0f, 1f)
                when (st.mode) {
                    BarMode.BACKING_UP, BarMode.PAUSED -> {
                        val ringC = Offset(cx - w / 2f + 40f * scale, cy)
                        val r = 7.5f * scale
                        drawArc(Color.White.copy(alpha = 0.22f * a), -90f, 360f, false,
                            Offset(ringC.x - r, ringC.y - r), Size(r * 2, r * 2),
                            style = Stroke(2.1f * scale, cap = StrokeCap.Round))
                        drawArc(Color.White.copy(alpha = a), -90f, 360f * st.progress, false,
                            Offset(ringC.x - r, ringC.y - r), Size(r * 2, r * 2),
                            style = Stroke(2.1f * scale, cap = StrokeCap.Round))
                        if (st.mode == BarMode.PAUSED) {
                            val bw = 1.8f * scale; val bh = 6f * scale
                            drawRect(Color.White.copy(alpha = a),
                                Offset(ringC.x - 3.2f * scale, cy - bh / 2), Size(bw, bh))
                            drawRect(Color.White.copy(alpha = a),
                                Offset(ringC.x + 1.4f * scale, cy - bh / 2), Size(bw, bh))
                        }
                        drawTextRight("${st.count}/${st.total}",
                            cx + w / 2f - 14f * scale, cy, 12.5f * scale, a)
                    }
                    BarMode.SAVED -> {
                        val checkC = Offset(cx - w / 2f + 40f * scale, cy)
                        drawCircle(Color(0xFF34C759).copy(alpha = a), 7.5f * scale, checkC)
                        val pth = androidx.compose.ui.graphics.Path().apply {
                            moveTo(checkC.x - 3.4f * scale, cy + 0.2f * scale)
                            lineTo(checkC.x - 1.0f * scale, cy + 2.8f * scale)
                            lineTo(checkC.x + 3.8f * scale, cy - 3.0f * scale)
                        }
                        drawPath(pth, Color.White.copy(alpha = a),
                            style = Stroke(1.9f * scale, cap = StrokeCap.Round))
                        drawTextRight("Saved", cx + w / 2f - 14f * scale, cy, 12.5f * scale, a)
                    }
                    BarMode.INFO -> drawTextRight("Mochi Bar",
                        cx + w / 2f - 14f * scale, cy, 12.5f * scale, a)
                    BarMode.IDLE -> Unit
                }
            }
        }
    }

    fun draw(scope: DrawScope, st: DynamicBarState, scale: Float) {
        val cx = st.anchorCenterX * scale
        val e = st.expand.coerceIn(0f, 1f)
        val intake = st.intake.coerceIn(0f, 1f)
        // --- island liquid deformation (the morph lives in the island
        // itself; cards keep the original dissolve). All continuous:
        // body probes downward and pinches slightly at intake peak,
        // bottom edge sags, mouth elongates and breathes with the
        // particle flow, flash triggers a damped elastic recoil,
        // Saved retracts the mouth back into a plain capsule.
        val breathe = 1f + 0.004f * sin(st.time * 5.2f) * st.light
        val w = (COLLAPSED_W + (EXPANDED_W - COLLAPSED_W) * e) * scale *
            st.pressScale * breathe * (1f - 0.026f * intake - 0.030f * st.recoil)
        val h = (COLLAPSED_H + (EXPANDED_H - COLLAPSED_H) * e) * scale *
            (1f + 0.085f * intake + 0.055f * st.recoil +
                0.012f * st.mouthStrength * sin(st.time * 8f))
        val centerY = st.anchorCenterY.coerceIn(Params.CENTER_Y_MIN, Params.CENTER_Y_MAX)
        val top = ((centerY - (COLLAPSED_H + (EXPANDED_H - COLLAPSED_H) * e) *
            (1f + 0.085f * intake + 0.055f * st.recoil) / 2f +
            2.6f * intake - 1.5f * st.recoil).coerceAtLeast(1f)) * scale
        // v5.9 water-wave intake edge, fused one-path deformation
        val waveAmp = Params.WAVE_AMP * intake *
            (0.86f + 0.14f * sin(st.time * 7.5f) * st.mouthStrength) *
            (1f - 0.55f * st.recoil.coerceIn(-1f, 1f))
                .coerceAtLeast(0.15f) * scale
        val mouthW = Params.MOUTH_W * scale * (1f + 0.34f * intake)
        val sag = (Params.MOUTH_SAG * intake + 0.8f * st.mouthStrength) * scale
        val path = MorphEngine.barPath(cx, top, w, h, mouthW, waveAmp, sag,
            wavePhase = st.time * Params.WAVE_SPEED)
        with(scope) {
            MorphEngine.drawRim(this, path, 0.45f + 0.55f * e, st.light, scale)
            drawPath(path, MorphEngine.glassBrush(top, h, st.light, 0f, intake))
            val cy = top + h / 2f
            // camera dot, far left, subtle
            val camX = cx - w / 2f + 17f * scale
            drawCircle(Color(0xFF14141A), 5f * scale, Offset(camX, cy))
            drawCircle(Color(0xFF2A3550), 2f * scale, Offset(camX, cy))
            if (e > 0.3f) {
                val a = ((e - 0.3f) / 0.7f).coerceIn(0f, 1f)
                when (st.mode) {
                    BarMode.BACKING_UP, BarMode.PAUSED -> {
                        val ringC = Offset(cx - w / 2f + 40f * scale, cy)
                        val r = 7.5f * scale
                        drawArc(Color.White.copy(alpha = 0.22f * a), -90f, 360f, false,
                            Offset(ringC.x - r, ringC.y - r), Size(r * 2, r * 2),
                            style = Stroke(2.1f * scale, cap = StrokeCap.Round))
                        drawArc(Color.White.copy(alpha = a), -90f, 360f * st.progress, false,
                            Offset(ringC.x - r, ringC.y - r), Size(r * 2, r * 2),
                            style = Stroke(2.1f * scale, cap = StrokeCap.Round))
                        if (st.mode == BarMode.PAUSED) {
                            // two pause bars inside the ring
                            val bw = 1.8f * scale; val bh = 6f * scale
                            drawRect(Color.White.copy(alpha = a),
                                Offset(ringC.x - 3.2f * scale, cy - bh / 2), Size(bw, bh))
                            drawRect(Color.White.copy(alpha = a),
                                Offset(ringC.x + 1.4f * scale, cy - bh / 2), Size(bw, bh))
                        }
                        drawTextRight("${st.count}/${st.total}",
                            cx + w / 2f - 14f * scale, cy, 12.5f * scale, a)
                    }
                    BarMode.SAVED -> {
                        val checkC = Offset(cx - w / 2f + 40f * scale, cy)
                        drawCircle(Color(0xFF34C759).copy(alpha = a), 7.5f * scale, checkC)
                        val p = androidx.compose.ui.graphics.Path().apply {
                            moveTo(checkC.x - 3.4f * scale, cy + 0.2f * scale)
                            lineTo(checkC.x - 1.0f * scale, cy + 2.8f * scale)
                            lineTo(checkC.x + 3.8f * scale, cy - 3.0f * scale)
                        }
                        drawPath(p, Color.White.copy(alpha = a),
                            style = Stroke(1.9f * scale, cap = StrokeCap.Round))
                        drawTextRight("Saved", cx + w / 2f - 14f * scale, cy, 12.5f * scale, a)
                    }
                    BarMode.INFO -> drawTextRight("Mochi Bar",
                        cx + w / 2f - 14f * scale, cy, 12.5f * scale, a)
                    BarMode.IDLE -> Unit
                }
            }
        }
    }

    // v4.1 detail panel text (inside the mochi glass button scope,
    // so it inherits the glass material and morph geometry).
    private val detailLabelPaint = android.graphics.Paint().apply {
        isAntiAlias = true
        color = 0xFF9A9AA5.toInt()
        typeface = android.graphics.Typeface.create(
            "sans-serif", android.graphics.Typeface.NORMAL)
        textAlign = android.graphics.Paint.Align.LEFT
    }
    private val detailValuePaint = android.graphics.Paint().apply {
        isAntiAlias = true
        color = android.graphics.Color.WHITE
        typeface = android.graphics.Typeface.create(
            "sans-serif-medium", android.graphics.Typeface.NORMAL)
        textAlign = android.graphics.Paint.Align.RIGHT
    }
    private val detailTitlePaint = android.graphics.Paint().apply {
        isAntiAlias = true
        color = android.graphics.Color.WHITE
        typeface = android.graphics.Typeface.create(
            "sans-serif-medium", android.graphics.Typeface.BOLD)
        textAlign = android.graphics.Paint.Align.LEFT
    }

    private val detailImgPaint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG or
            android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val detailSrc = android.graphics.Rect()
    private val detailDst = android.graphics.RectF()
    private val detailClip = android.graphics.Path()

    /** One laid-out gallery slot, 360-base units from panel left. */
    data class GallerySlot(val itemIndex: Int, val offset: Int,
                           val x: Float, val w: Float, val dist: Float)

    /**
     * v4.4 gallery layout: the focused card wide in the middle,
     * neighbours narrow strips on BOTH sides (always shown, user:
     * 左右两边可以少展示一点，但不能不展示), widths interpolating
     * continuously with the fractional focus so switching is the
     * reference's 此消彼长联动, never a jump. Indices wrap, so the
     * first/last photo still has a neighbour on each side. Total
     * width is fixed: strips + gaps always fill [totalW].
     */
    fun gallerySlots(count: Int, focus: Float,
                     totalW: Float): List<GallerySlot> {
        if (count <= 0 || totalW <= 0f) return emptyList()
        val range = minOf(count, Params.GALLERY_MAX_SLOTS)
        val startOff = -(range / 2)
        val base = kotlin.math.round(focus).toInt()
        val frac = focus - base
        fun widthAt(dist: Float): Float {
            // piecewise: focused / side / far / edge sliver / gone
            // (branch form: no per-call floatArray allocation)
            val side = Params.GALLERY_SIDE_W
            val far = Params.GALLERY_FAR_W
            val edge = Params.GALLERY_EDGE_W
            return when {
                dist <= 1f -> 240f + (side - 240f) * dist
                dist <= 2f -> side + (far - side) * (dist - 1f)
                dist <= 3f -> far + (edge - far) * (dist - 2f)
                dist < 3.6f -> edge * (1f - (dist - 3f) / 0.6f)
                else -> 0f
            }
        }
        var sum = 0f
        for (o in startOff until startOff + range) {
            sum += widthAt(kotlin.math.abs(o - frac))
        }
        val gaps = Params.GALLERY_GAP * (range - 1)
        val avail = (totalW - gaps).coerceAtLeast(1f)
        val k = if (sum > 0f) avail / sum else 0f
        val out = ArrayList<GallerySlot>(range)
        var x = 0f
        for (o in startOff until startOff + range) {
            val dist = kotlin.math.abs(o - frac)
            val w = widthAt(dist) * k
            out += GallerySlot(
                ((base + o) % count + count) % count, o, x, w, dist)
            x += w + Params.GALLERY_GAP
        }
        return out
    }

    /**
     * v4.4 expanded GALLERY (user: 整个画廊都展示出来): long-press
     * morphs the island into the full expanding gallery — focused
     * pixel card wide in the middle, neighbour pixel cards as
     * narrow strips on both sides, tap a strip and widths trade
     * places （此消彼长）. Pixel art only, never the original.
     * Focused + neighbouring live cards carry the same pixel-
     * pillar cluster animation as the poster page. Caption (icon +
     * two white lines, bottom-left of the focused card) fades in
     * late and cross-fades on switch. Below the gallery the
     * 历史/分享 strip joins through a glass gradient band instead
     * of the old hard black cut. Scope = mochi button px size.
     */
    private fun DrawScope.drawDetailCard(st: DynamicBarState,
                                         g: Geometry, scale: Float) {
        val d = st.detail.coerceIn(0f, 1f)
        val nc = drawContext.canvas.nativeCanvas
        val wPx = size.width; val hPx = size.height
        val stripPx = g.detailStripH * scale
        // v4.7: gallery sits below an empty breathing space inside
        // the expanded view (user: 画廊的上面留一点空位)
        val imgTop = g.detailTopPad * scale
        val imgH = (hPx - stripPx - imgTop).coerceAtLeast(1f)
        val imgBottom = imgTop + imgH
        val r = (g.cornerR * scale).coerceAtMost(minOf(wPx, hPx) / 2f)
        val imgA = ((d - 0.08f) / 0.42f).coerceIn(0f, 1f)
        val capA = ((d - 0.62f) / 0.38f).coerceIn(0f, 1f)
        val items = st.galleryItems
        val totalW = wPx / scale
        val slots = gallerySlots(items.size, st.galleryFocus, totalW)
        val cardR = 20f * scale
        nc.save()
        detailClip.reset()
        clipRadii[0] = g.cornerTL * scale; clipRadii[1] = clipRadii[0]
        clipRadii[2] = g.cornerTR * scale; clipRadii[3] = clipRadii[2]
        clipRadii[4] = g.cornerBR * scale; clipRadii[5] = clipRadii[4]
        clipRadii[6] = g.cornerBL * scale; clipRadii[7] = clipRadii[6]
        detailClip.addRoundRect(0f, 0f, wPx, hPx, clipRadii,
            android.graphics.Path.Direction.CW)
        nc.clipPath(detailClip)
        // v6.7 full-bleed history backdrop: as the island grows
        // to full screen its own dark glass fills every edge
        // (title zone, strip, corners) so no poster margin shows
        // around the page (user: 四周没有铺满).
        val hxBg = st.historyExpand.coerceIn(0f, 1f)
        if (hxBg > 0.01f) drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(Color(0xFF101014).copy(alpha = 0.92f * hxBg),
                    Color(0xFF0A0A0E).copy(alpha = 0.96f * hxBg)),
                startY = 0f, endY = hPx),
            Offset(0f, 0f), Size(wPx, hPx))
        if (slots.isEmpty() || imgA <= 0.01f) {
            if (imgA > 0.01f) drawRect(
                Color(Params.POSTER_PAPER).copy(alpha = imgA),
                Offset(0f, imgTop), Size(wPx, imgH))
        } else {
            // neighbours first, focused card last (on top);
            // selection loop instead of sortedByDescending so
            // the draw path allocates nothing per frame
            var drawnMask = 0
            for (pass in slots.indices) {
                var best = -1; var bestDist = -1f
                for (i in slots.indices) {
                    if (drawnMask and (1 shl i) != 0) continue
                    if (slots[i].dist > bestDist) {
                        bestDist = slots[i].dist; best = i
                    }
                }
                if (best < 0) break
                drawnMask = drawnMask or (1 shl best)
                val slot = slots[best]
                val item = items[slot.itemIndex]
                val x0 = slot.x * scale
                val cw = slot.w * scale
                if (cw < 2f) continue
                nc.save()
                detailClip.reset()
                detailClip.addRoundRect(x0, imgTop, x0 + cw, imgBottom,
                    cardR, cardR, android.graphics.Path.Direction.CW)
                nc.clipPath(detailClip)
                val bmp = item.bitmap
                if (item.blank || bmp == null || bmp.isRecycled) {
                    // empty glass strip: translucent smoke + faint
                    // plus, clearly a placeholder, never a fake photo
                    drawRect(Color(0xFF232329).copy(alpha = 0.72f * imgA),
                        Offset(x0, imgTop), Size(cw, imgH))
                    if (cw > 20f * scale) {
                        val pcx = x0 + cw / 2f
                        val pcy = imgTop + imgH / 2f
                        val arm = 7f * scale
                        val col = Color.White.copy(alpha = 0.38f * imgA)
                        drawLine(col, Offset(pcx - arm, pcy),
                            Offset(pcx + arm, pcy), 2f * scale,
                            androidx.compose.ui.graphics.StrokeCap.Round)
                        drawLine(col, Offset(pcx, pcy - arm),
                            Offset(pcx, pcy + arm), 2f * scale,
                            androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                } else {
                    // cover crop into the slot window: the crop
                    // window pulls open/shut, image never stretches
                    val s = maxOf(cw / bmp.width, imgH / bmp.height)
                    val srcW = cw / s; val srcH = imgH / s
                    val srcL = (bmp.width - srcW) / 2f
                    val srcT = (bmp.height - srcH) / 2f
                    detailSrc.set(srcL.toInt(), srcT.toInt(),
                        (srcL + srcW).toInt()
                            .coerceAtLeast(srcL.toInt() + 1),
                        (srcT + srcH).toInt()
                            .coerceAtLeast(srcT.toInt() + 1))
                    detailDst.set(x0, imgTop, x0 + cw, imgBottom)
                    detailImgPaint.alpha =
                        (imgA * 255f).toInt().coerceIn(0, 255)
                    nc.drawBitmap(bmp, detailSrc, detailDst,
                        detailImgPaint)
                    // pixel pillars, same clusters as the poster
                    // page, mapped through the cover transform.
                    // Subject box inside the square pixel bitmap:
                    // drawPixelPoster at scale 2 (720px).
                    val card = item.card
                    // v6.7: pillars freeze while the history
                    // spring travels (frame budget to the
                    // expansion); they resume on settle
                    if (card != null && !st.historyMoving &&
                        slot.dist <= 1.05f &&
                        bmp.width == bmp.height) {
                        val bs = bmp.width / 360f
                        val subjW = Params.POSTER_SUBJECT_W * bs
                        val subjH = Params.POSTER_SUBJECT_H * bs
                        val subjX = (bmp.width - subjW) / 2f
                        val subjY = (bmp.height - subjH) / 2f +
                            16f * bs
                        val offX = x0 - srcL * s
                        val offY = imgTop - srcT * s
                        com.muse.mochibar.render.RenderEngine
                            .drawPillarsInRect(this, card,
                                item.pageIndex,
                                subjX * s + offX, subjY * s + offY,
                                subjW * s, subjH * s,
                                Params.POSTER_TILE * bs * s, scale,
                                st.detailTime,
                                imgA * (1f - 0.45f * slot.dist))
                    }
                    // neighbours sit a touch darker than the focus
                    val dim = (slot.dist * 0.13f).coerceAtMost(0.30f)
                    if (dim > 0.01f) drawRect(
                        Color.Black.copy(alpha = dim * imgA),
                        Offset(x0, imgTop), Size(cw, imgH))
                }
                nc.restore()
                // hairline glass edge per card
                drawRoundRect(
                    Color.White.copy(alpha = 0.14f * imgA),
                    Offset(x0 + 0.5f, imgTop + 0.5f),
                    Size(cw - 1f, imgH - 1f),
                    androidx.compose.ui.geometry.CornerRadius(cardR),
                    style = Stroke(1f * scale))
            }
        }
        // ---- v4.7 empty space above the gallery: quiet glass
        // sheen only, so the view still reads as grown out of
        // the island above
        if (imgTop > 4f * scale && imgA > 0.01f) {
            drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.07f * imgA),
                        Color.Transparent),
                    startY = 0f, endY = imgTop),
                Offset(0f, 0f), Size(wPx, imgTop))
            // v5.0: indicator pill removed (user: 灵动岛画廊
            // 上面的指示条可以删了); the empty space stays quiet
        }
        // v6.6 gradient blur on both gallery edges (user:
        // 画廊左右两边加上渐变模糊): layered horizontal
        // gradients dissolve the side strips into the island
        // body — dark falloff plus a faint glass sheen — wider
        // and stronger in the full-screen history expansion
        if (imgA > 0.01f) {
            val hxE = st.historyExpand.coerceIn(0f, 1f)
            val edgeW = (30f + 22f * hxE) * scale
            val edgeA = (0.42f + 0.30f * hxE) * imgA
            drawRect(
                androidx.compose.ui.graphics.Brush
                    .horizontalGradient(
                        listOf(
                            Color(0xFF050505).copy(alpha = edgeA),
                            Color(0xFF050505).copy(
                                alpha = edgeA * 0.45f),
                            Color.Transparent),
                        startX = 0f, endX = edgeW),
                Offset(0f, imgTop), Size(edgeW, imgH))
            drawRect(
                androidx.compose.ui.graphics.Brush
                    .horizontalGradient(
                        listOf(
                            Color.Transparent,
                            Color(0xFF050505).copy(
                                alpha = edgeA * 0.45f),
                            Color(0xFF050505).copy(alpha = edgeA)),
                        startX = wPx - edgeW, endX = wPx),
                Offset(wPx - edgeW, imgTop), Size(edgeW, imgH))
            // glass sheen just inside each falloff
            val sheenW = edgeW * 0.45f
            drawRect(
                androidx.compose.ui.graphics.Brush
                    .horizontalGradient(
                        listOf(Color.Transparent,
                            Color.White.copy(alpha = 0.10f * imgA),
                            Color.Transparent),
                        startX = edgeW * 0.35f,
                        endX = edgeW * 0.35f + sheenW),
                Offset(edgeW * 0.35f, imgTop),
                Size(sheenW, imgH))
            drawRect(
                androidx.compose.ui.graphics.Brush
                    .horizontalGradient(
                        listOf(Color.Transparent,
                            Color.White.copy(alpha = 0.10f * imgA),
                            Color.Transparent),
                        startX = wPx - edgeW * 0.35f - sheenW,
                        endX = wPx - edgeW * 0.35f),
                Offset(wPx - edgeW * 0.35f - sheenW, imgTop),
                Size(sheenW, imgH))
        }
        // ---- glass gradient handover: gallery -> button strip ----
        // The pixel art dissolves through a translucent glass band
        // into the button area (user: 交接用玻璃渐变过渡一下）,
        // replacing the hard black strip edge of v4.3.
        val band = Params.DETAIL_GLASS_BAND * scale
        val bandTop = (imgBottom - band).coerceAtLeast(imgTop)
        drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(
                    Color.Transparent,
                    Color(0xFFF7F2E9).copy(alpha = 0.10f * imgA),
                    Color(0xFF17171C).copy(alpha = 0.46f * imgA),
                    Color(0xFF101014).copy(alpha = 0.78f * imgA)),
                startY = bandTop, endY = hPx),
            Offset(0f, bandTop), Size(wPx, hPx - bandTop))
        // soft highlight seam where glass meets the gallery,
        // fading out toward both edges
        drawRect(
            androidx.compose.ui.graphics.Brush.horizontalGradient(
                listOf(Color.Transparent,
                    Color.White.copy(alpha = 0.20f * imgA),
                    Color.White.copy(alpha = 0.20f * imgA),
                    Color.Transparent)),
            Offset(0f, imgBottom - 1f * scale), Size(wPx, 1f * scale))
        nc.restore()
        if (capA <= 0.01f || slots.isEmpty()) return
        // caption on the focused card; cross-fades while switching
        val focusSlot = slots.minByOrNull { it.dist } ?: return
        val item = items[focusSlot.itemIndex]
        val switchFade = (1f - focusSlot.dist * 1.6f).coerceIn(0f, 1f)
        val a = capA * switchFade
        if (a <= 0.01f) return
        val byLabel = item.lines.toMap()
        val line1 = byLabel["拍摄时间"] ?: byLabel["时间"]
            ?: if (item.blank) "暂无更多照片" else "像素拼贴"
        val line2 = listOfNotNull(
            byLabel["尺寸"], byLabel["大小"], byLabel["格式"],
            byLabel["地点"]).joinToString(" · ")
            .ifEmpty { if (item.blank) "生成后会出现在这里" else "点两侧卡片切换" }
        val fx = focusSlot.x * scale
        val padX = fx + 16f * scale
        val baseY = imgBottom - 16f * scale
        val iconR = 11f * scale
        val iconCx = padX + iconR
        val iconCy = baseY - 13f * scale
        drawCircle(Color.White.copy(alpha = 0.20f * a), iconR,
            Offset(iconCx, iconCy))
        val cell = 3.4f * scale; val gap = 1.6f * scale
        for (row in 0..2) for (col in 0..2) {
            if ((row + col) % 2 == 1 && row != 1) continue
            drawRect(Color.White.copy(alpha = 0.92f * a),
                Offset(iconCx + (col - 1) * (cell + gap) - cell / 2f,
                    iconCy + (row - 1) * (cell + gap) - cell / 2f),
                Size(cell, cell))
        }
        val textX = padX + iconR * 2f + 10f * scale
        detailTitlePaint.textSize = 14.5f * scale
        detailTitlePaint.alpha = (a * 255).toInt().coerceIn(0, 255)
        detailTitlePaint.setShadowLayer(6f * scale, 0f, 1f * scale,
            android.graphics.Color.argb((a * 140).toInt(), 0, 0, 0))
        nc.drawText(line1, textX, baseY - 16f * scale, detailTitlePaint)
        detailLabelPaint.textSize = 11.5f * scale
        detailLabelPaint.color = 0xFFE8E4DA.toInt()
        detailLabelPaint.alpha = (a * 235).toInt().coerceIn(0, 255)
        detailLabelPaint.setShadowLayer(6f * scale, 0f, 1f * scale,
            android.graphics.Color.argb((a * 140).toInt(), 0, 0, 0))
        nc.drawText(line2, textX, baseY + 2f * scale, detailLabelPaint)
        detailTitlePaint.clearShadowLayer()
        detailLabelPaint.clearShadowLayer()
    }

    // Reused paint: no per-frame allocation in the draw path.
    private val textPaint = android.graphics.Paint().apply {
        isAntiAlias = true
        color = android.graphics.Color.WHITE
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        textAlign = android.graphics.Paint.Align.RIGHT
    }

    private fun DrawScope.drawTextRight(text: String, rightX: Float, cy: Float, sizePx: Float, alpha: Float) {
        textPaint.textSize = sizePx
        textPaint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        val fm = textPaint.fontMetrics
        drawContext.canvas.nativeCanvas.drawText(
            text, rightX, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }


    /** One laid-out shelf slot, 360-base units from panel left.
     *  [stack] = depth inside the left pile (0 = spread card). */
    data class FavSlot(val itemIndex: Int, val x: Float,
                       val w: Float, val stack: Int)

    /**
     * v6.3 shelf layout (user: 横向排列，如果有超过三个像素图，
     * 从左边第一个开始堆叠): up to three favourites spread in a
     * horizontal row; beyond three, the oldest overflow piles
     * up at the leftmost position (each card peeking out from
     * behind the next) and the newest three stay spread.
     */
    fun favSlots(count: Int, totalW: Float): List<FavSlot> {
        if (count <= 0 || totalW <= 0f) return emptyList()
        val cw = Params.FAV_CARD_W
        val gap = Params.FAV_GAP
        val out = ArrayList<FavSlot>(count)
        if (count <= 3) {
            val rowW = cw * count + gap * (count - 1)
            var x = (totalW - rowW) / 2f
            for (i in 0 until count) {
                out += FavSlot(i, x, cw, 0); x += cw + gap
            }
            return out
        }
        val pile = count - 3
        val pileW = cw + (pile - 1).coerceAtMost(5) * 7f
        val rowW = pileW + gap + cw * 3 + gap * 2
        var x = (totalW - rowW) / 2f
        for (i in 0 until pile) {
            out += FavSlot(i, x + i.coerceAtMost(5) * 7f, cw,
                pile - i)
        }
        x += pileW + gap
        for (i in pile until count) {
            out += FavSlot(i, x, cw, 0); x += cw + gap
        }
        return out
    }

    /**
     * v6.3 收藏夹 shelf inside the island morph: title zone,
     * horizontal pixel cards (overflow stacked at the left),
     * every card carrying the pixel-pillar cluster animation,
     * glass gradient handover into the button strip below —
     * same morph/spring language as the pull-down gallery.
     */
    private fun DrawScope.drawFavorites(st: DynamicBarState,
                                        g: Geometry, scale: Float) {
        val d = st.detail.coerceIn(0f, 1f)
        val nc = drawContext.canvas.nativeCanvas
        val wPx = size.width; val hPx = size.height
        val stripPx = g.detailStripH * scale
        val imgTop = g.detailTopPad * scale
        val imgH = (hPx - stripPx - imgTop).coerceAtLeast(1f)
        val imgBottom = imgTop + imgH
        val r = (g.cornerR * scale).coerceAtMost(minOf(wPx, hPx) / 2f)
        val imgA = ((d - 0.08f) / 0.42f).coerceIn(0f, 1f)
        nc.save()
        detailClip.reset()
        detailClip.addRoundRect(0f, 0f, wPx, hPx, r, r,
            android.graphics.Path.Direction.CW)
        nc.clipPath(detailClip)
        // v6.7 shelf backdrop IS liquid glass (user: 收藏夹的
        // 背景不是玻璃哦): the island surface above this canvas
        // is the Kyant Backdrop real-refraction button, so the
        // shelf must not paint an opaque fill over it — only a
        // whisper of tint/sheen so the refracted poster behind
        // reads through the whole expanded space.
        drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(Color(0xFF1B1B20).copy(alpha = 0.16f * imgA),
                    Color(0xFF141419).copy(alpha = 0.26f * imgA)),
                startY = 0f, endY = hPx),
            Offset(0f, 0f), Size(wPx, hPx))
        drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.07f * imgA),
                    Color.Transparent),
                startY = 0f, endY = imgTop + imgH * 0.4f),
            Offset(0f, 0f), Size(wPx, imgTop + imgH * 0.4f))
        if (st.favHover) {
            // drop target breathing rim while a card hovers
            val pulse = 0.55f + 0.45f *
                kotlin.math.sin(st.detailTime * 6f)
            drawRoundRect(
                Color(0xFFFFD98A).copy(alpha = 0.35f * pulse * imgA),
                Offset(6f * scale, 6f * scale),
                Size(wPx - 12f * scale, imgBottom - 4f * scale),
                androidx.compose.ui.geometry.CornerRadius(
                    (g.cornerR - 4f).coerceAtLeast(8f) * scale),
                style = Stroke(2f * scale))
        }
        // title
        val titleA = ((d - 0.35f) / 0.45f).coerceIn(0f, 1f)
        if (titleA > 0.01f) {
            detailTitlePaint.textSize = 16f * scale
            detailTitlePaint.alpha =
                (titleA * 255).toInt().coerceIn(0, 255)
            detailTitlePaint.clearShadowLayer()
            nc.drawText("收藏夹", 20f * scale,
                imgTop - 14f * scale, detailTitlePaint)
            detailLabelPaint.textSize = 11.5f * scale
            detailLabelPaint.color = 0xFFB9B4A8.toInt()
            detailLabelPaint.alpha =
                (titleA * 235).toInt().coerceIn(0, 255)
            detailLabelPaint.clearShadowLayer()
            detailLabelPaint.textAlign =
                android.graphics.Paint.Align.RIGHT
            nc.drawText(
                if (st.favItems.isEmpty()) "长按像素画拖进来"
                else "${st.favItems.size} 张 · 点看 · 长按移除",
                wPx - 20f * scale, imgTop - 14f * scale,
                detailLabelPaint)
            detailLabelPaint.textAlign =
                android.graphics.Paint.Align.LEFT
        }
        val items = st.favItems
        if (items.isEmpty()) {
            if (imgA > 0.01f) {
                // empty shelf: dashed-feel placeholder card
                val cw = Params.FAV_CARD_W * scale
                val ch = Params.FAV_CARD_H * scale
                val x0 = (wPx - cw) / 2f
                val y0 = imgTop + (imgH - ch) / 2f
                drawRoundRect(
                    Color.White.copy(alpha = 0.10f * imgA),
                    Offset(x0, y0), Size(cw, ch),
                    androidx.compose.ui.geometry.CornerRadius(
                        16f * scale),
                    style = Stroke(1.4f * scale))
                val pcx = wPx / 2f; val pcy = y0 + ch / 2f
                val arm = 10f * scale
                val col = Color.White.copy(alpha = 0.45f * imgA)
                drawLine(col, Offset(pcx - arm, pcy),
                    Offset(pcx + arm, pcy), 2.4f * scale,
                    androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(col, Offset(pcx, pcy - arm),
                    Offset(pcx, pcy + arm), 2.4f * scale,
                    androidx.compose.ui.graphics.StrokeCap.Round)
                detailLabelPaint.textSize = 12f * scale
                detailLabelPaint.color = 0xFFC9C4B8.toInt()
                detailLabelPaint.alpha =
                    (imgA * 235).toInt().coerceIn(0, 255)
                detailLabelPaint.textAlign =
                    android.graphics.Paint.Align.CENTER
                nc.drawText("还没有收藏", pcx,
                    y0 + ch + 24f * scale, detailLabelPaint)
                detailLabelPaint.textAlign =
                    android.graphics.Paint.Align.LEFT
            }
        } else if (imgA > 0.01f) {
            val slots = favSlots(items.size, wPx / scale)
            val ch = Params.FAV_CARD_H * scale
            val y0 = imgTop + (imgH - ch) / 2f
            // pile under-cards first, spread cards after
            for (slot in slots.sortedByDescending { it.stack }) {
                val item = items[slot.itemIndex]
                val x0 = slot.x * scale
                val cw = slot.w * scale
                val rot = if (slot.stack > 0)
                    -2.2f * slot.stack.coerceAtMost(4) else 0f
                val dim = if (slot.stack > 0)
                    (0.10f + 0.05f * slot.stack).coerceAtMost(0.3f)
                else 0f
                nc.save()
                if (rot != 0f) nc.rotate(rot, x0 + cw / 2f,
                    y0 + ch / 2f)
                // soft shadow
                drawRoundRect(
                    Color.Black.copy(alpha = 0.35f * imgA),
                    Offset(x0, y0 + 5f * scale), Size(cw, ch),
                    androidx.compose.ui.geometry.CornerRadius(
                        16f * scale))
                detailClip.reset()
                detailClip.addRoundRect(x0, y0, x0 + cw, y0 + ch,
                    16f * scale, 16f * scale,
                    android.graphics.Path.Direction.CW)
                nc.clipPath(detailClip)
                val bmp = item.bitmap
                if (bmp != null && !bmp.isRecycled) {
                    val s = maxOf(cw / bmp.width, ch / bmp.height)
                    val srcW = cw / s; val srcH = ch / s
                    val srcL = (bmp.width - srcW) / 2f
                    val srcT = (bmp.height - srcH) / 2f
                    detailSrc.set(srcL.toInt(), srcT.toInt(),
                        (srcL + srcW).toInt()
                            .coerceAtLeast(srcL.toInt() + 1),
                        (srcT + srcH).toInt()
                            .coerceAtLeast(srcT.toInt() + 1))
                    detailDst.set(x0, y0, x0 + cw, y0 + ch)
                    detailImgPaint.alpha =
                        (imgA * 255f).toInt().coerceIn(0, 255)
                    nc.drawBitmap(bmp, detailSrc, detailDst,
                        detailImgPaint)
                    drawFavPillars(item, x0, y0, cw, ch, scale,
                        st.detailTime + slot.itemIndex * 1.7f,
                        imgA * (1f - dim))
                } else {
                    drawRect(Color(0xFFF7F2E9).copy(alpha = imgA),
                        Offset(x0, y0), Size(cw, ch))
                }
                if (dim > 0.01f) drawRect(
                    Color.Black.copy(alpha = dim * imgA),
                    Offset(x0, y0), Size(cw, ch))
                nc.restore()
                drawRoundRect(
                    Color.White.copy(alpha = 0.16f * imgA),
                    Offset(x0 + 0.5f, y0 + 0.5f),
                    Size(cw - 1f, ch - 1f),
                    androidx.compose.ui.geometry.CornerRadius(
                        16f * scale),
                    style = Stroke(1f * scale))
            }
        }
        // glass gradient handover into the button strip
        val band = Params.DETAIL_GLASS_BAND * scale
        val bandTop = (imgBottom - band).coerceAtLeast(imgTop)
        drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(
                    Color.Transparent,
                    Color(0xFFF7F2E9).copy(alpha = 0.08f * imgA),
                    Color(0xFF17171C).copy(alpha = 0.26f * imgA),
                    Color(0xFF101014).copy(alpha = 0.42f * imgA)),
                startY = bandTop, endY = hPx),
            Offset(0f, bandTop), Size(wPx, hPx - bandTop))
        nc.restore()
    }

    /**
     * Pixel-pillar clusters on a stored favourite: sampled
     * colour grid, a few clusters of neighbouring cells rise
     * together and sink back (same envelope language as the
     * poster pillars), top face in the cell colour, darker
     * side, soft shadow. Deterministic per card, no allocation.
     */
    private fun DrawScope.drawFavPillars(item: FavItem,
                                         x0: Float, y0: Float,
                                         cw: Float, ch: Float,
                                         scale: Float, time: Float,
                                         alpha: Float) {
        if (alpha <= 0.01f || item.cols <= 0 || item.rows <= 0)
            return
        val cellW = cw / item.cols
        val cellH = ch / item.rows
        val period = 3.4f
        for (slot in 0 until 5) {
            val local = time + slot * (period / 5f)
            val cycle = kotlin.math.floor(local / period).toInt()
            val phase = local / period - cycle
            if (phase > 0.94f) continue
            val env = when {
                phase < 0.38f -> {
                    val f = phase / 0.38f
                    f * f * f * (f * (f * 6f - 15f) + 10f)
                }
                phase < 0.58f -> 1f
                else -> {
                    val f = 1f - (phase - 0.58f) / 0.36f
                    val c = f.coerceIn(0f, 1f)
                    c * c * c * (c * (c * 6f - 15f) + 10f)
                }
            }
            if (env <= 0.01f) continue
            fun hash(a: Int, b: Int): Float {
                var h = (a + 1) * 2654435761L + (b + 7) * 40503L +
                    slot * 65599L
                h = h xor (h ushr 13); h *= 1274126177L
                h = h xor (h ushr 16)
                return ((h and 0xFFFFFFL).toFloat() / 0x1000000L)
            }
            val cc = (hash(cycle, 1) * item.cols).toInt()
                .coerceIn(0, item.cols - 1)
            val rr = (hash(cycle, 2) * item.rows).toInt()
                .coerceIn(0, item.rows - 1)
            val lift = env * 7f * scale
            for (dr in -1..1) for (dc in -1..1) {
                if (dr != 0 && dc != 0 &&
                    hash(cycle + dr * 3 + dc, 5) < 0.55f) continue
                val c = cc + dc; val r = rr + dr
                if (c !in 0 until item.cols ||
                    r !in 0 until item.rows) continue
                val col = item.colors[r * item.cols + c]
                val cxp = x0 + c * cellW
                val cyp = y0 + r * cellH
                val w = cellW * 0.92f; val h = cellH * 0.92f
                // side + shadow, then raised top face
                drawRect(Color.Black.copy(alpha = 0.22f * alpha * env),
                    Offset(cxp + 1.5f * scale, cyp - lift + h * 0.55f),
                    Size(w, lift + h * 0.45f))
                drawRect(Color(col).copy(alpha = alpha),
                    Offset(cxp, cyp - lift), Size(w, h))
                drawRect(Color.White.copy(alpha = 0.18f * alpha * env),
                    Offset(cxp, cyp - lift), Size(w, h * 0.28f))
            }
        }
    }

    /** Faint radial speed lines converging on the bar (atmosphere layer). */
    fun drawSpeedLines(scope: DrawScope, cx: Float, cy: Float, strength: Float, time: Float) {
        if (strength <= 0.01f) return
        with(scope) {
            val maxR = size.maxDimension
            for (i in 0 until 110) {
                val ang = (i / 110f) * 2f * PI.toFloat() + 0.13f * sin(i * 7.3f)
                // mostly downward fan like the original, skip straight up
                if (sin(ang) < -0.55f) continue
                val speed = 0.34f + 0.30f * ((i * 37) % 10) / 10f
                val phase = (time * speed + (i * 0.618f) % 1f) % 1f
                val r0 = maxR * (1f - phase) * 0.8f + 40f
                val len = 30f + 84f * phase
                val dx = cos(ang); val dy = sin(ang)
                drawLine(
                    Color(0xFFFFF3E0).copy(alpha = 0.10f * strength * (1f - phase) * (0.35f + 0.65f * phase)),
                    Offset(cx + dx * r0, cy + dy * r0),
                    Offset(cx + dx * (r0 - len), cy + dy * (r0 - len)),
                    strokeWidth = 1.2f
                )
            }
        }
    }
}
