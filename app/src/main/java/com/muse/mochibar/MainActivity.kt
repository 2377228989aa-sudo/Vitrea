package com.muse.mochibar

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.drawscope.translate
import kotlinx.coroutines.Job
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.animation.core.animateFloatAsState
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.muse.mochibar.animation.AnimationController
import com.muse.mochibar.animation.Params
import com.muse.mochibar.animation.Phase
import com.muse.mochibar.animation.Timeline
import com.muse.mochibar.audio.SoundEngine
import com.muse.mochibar.card.CardEngine
import com.muse.mochibar.card.SelectionStore
import com.muse.mochibar.dynamicbar.BarMode
import com.muse.mochibar.dynamicbar.DynamicBar
import com.muse.mochibar.dynamicbar.DynamicBarState
import com.muse.mochibar.interaction.InteractionManager
import com.muse.mochibar.particle.ParticleEngine
import com.muse.mochibar.render.CardPlacement
import com.muse.mochibar.render.RenderEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import com.muse.mochibar.glass.LiquidGlassButton
import com.muse.mochibar.glass.LiquidGlassPanel
import com.muse.mochibar.glass.rememberContentBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashGuard.install(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // v6.7 true edge-to-edge: draw into the cutout area and
        // keep system-bar backgrounds transparent so the
        // full-screen history page reaches every physical edge
        // (user: 展开页面四周没有铺满).
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams
                    .LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor =
            android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val abnormal = Diagnostics.beginSession(this)
        Diagnostics.step(this, "app_start abnormalPrev=$abnormal")
        setContent { MochiBarTheme { MochiBarApp() } }
    }

    override fun onPause() { super.onPause(); Diagnostics.step(this, "onPause") }
    override fun onStop() { super.onStop(); Diagnostics.step(this, "onStop") }
    override fun onDestroy() {
        Diagnostics.step(this, "onDestroy clean")
        Diagnostics.markCleanExit(this)
        super.onDestroy()
    }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        Diagnostics.step(this, "onTrimMemory level=$level")
    }
}

@Composable
fun MochiBarApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var library by remember { mutableStateOf<CardEngine.Library?>(null) }
    var coverIndex by remember { mutableIntStateOf(0) }
    var frame by remember { mutableIntStateOf(0) }
    var frameDt by remember { mutableFloatStateOf(1f / 60f) }
    val stepFlags = remember { mutableSetOf<String>() }
    // v5.3: diagnostics dialog removed (user: 把诊断这个页面
    // 消了) — internal step log still records silently.
    val gravity = com.muse.mochibar.interaction.rememberGravityTilt()
    fun stepOnce(name: String) {
        if (stepFlags.add(name)) Diagnostics.step(context, name)
    }
    var swipeX by remember { mutableFloatStateOf(0f) }
    // v3.5 photo-picker selection flow
    var hasSelection by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var posterIndex by remember { mutableIntStateOf(0) }
    var posterPageTime by remember { mutableFloatStateOf(0f) }
    var pickMessage by remember { mutableStateOf<String?>(null) }
    // v3.6: sound always on (no home toggle; silent/vibrate respected)
    val sound = remember { SoundEngine(context) }
    // v4.0 page motion: fractional page positions written directly
    // from the gesture stream (v3.6 launched a coroutine + snapTo
    // per move event, so follow-finger updates coalesced and the
    // flip was an index jump — user: 切换的时候没有动画).
    // homePage: fractional stack page (n>1); homeOffset: rubber-band
    // drag units for the blank / single card; posterOffset: poster
    // pager drag in 360-base units.
    var homePage by remember { mutableFloatStateOf(0f) }
    var homeOffset by remember { mutableFloatStateOf(0f) }
    // v4.1 poster pager is a fractional page like the home stack.
    // v4.0 used a pixel offset + slidePoster() that returned early
    // while its spring was active, so a swipe or tap landing during
    // the previous slide was silently dropped (user: 有时候划不动).
    // Now the finger writes the page directly, any grab cancels
    // the spring mid-flight, ends rubber-band instead of wrapping.
    var posterPage by remember { mutableFloatStateOf(0f) }
    var homeAnimJob by remember { mutableStateOf<Job?>(null) }
    var posterAnimJob by remember { mutableStateOf<Job?>(null) }
    var canvasW by remember { mutableIntStateOf(0) }
    var canvasH by remember { mutableIntStateOf(0) }
    var dragVelocity by remember { mutableFloatStateOf(0f) }
    var lastDragAt by remember { mutableStateOf(0L) }
    var lastDragX by remember { mutableFloatStateOf(0f) }
    // v4.0 spring helpers: animate() writes the state directly, so
    // gesture follow and spring settle share one value with no
    // snap/flip discontinuity. New touch cancels the running spring.
    fun springHomePage(target: Float, velocityPages: Float) {
        homeAnimJob?.cancel()
        val n = library?.cards?.size ?: 0
        homeAnimJob = scope.launch {
            animate(homePage, target, velocityPages,
                spring(dampingRatio = 0.50f, stiffness = 195f)) { v, _ ->
                homePage = v
            }
            if (n > 0) {
                val settled = ((kotlin.math.round(target).toInt() % n) + n) % n
                coverIndex = settled
                homePage = settled.toFloat() // wrap-normalise, same look
            }
        }
    }
    fun springHomeOffset(velocity: Float) {
        homeAnimJob?.cancel()
        homeAnimJob = scope.launch {
            animate(homeOffset, 0f, velocity,
                spring(dampingRatio = 0.46f, stiffness = 250f)) { v, _ ->
                homeOffset = v
            }
        }
    }
    /** Spring the poster pager to [target] page; interruptible. */
    fun springPosterPage(target: Float, velocityPages: Float = 0f) {
        posterAnimJob?.cancel()
        val n = library?.cards?.size ?: 0
        val clamped = target.coerceIn(0f, (n - 1).coerceAtLeast(0).toFloat())
        posterAnimJob = scope.launch {
            animate(posterPage, clamped, velocityPages,
                spring(dampingRatio = 0.78f, stiffness = 210f)) { v, _ ->
                posterPage = v
                if (n > 0) posterIndex = kotlin.math.round(v).toInt()
                    .coerceIn(0, n - 1)
            }
            posterPage = clamped
            if (n > 0) posterIndex = clamped.toInt()
            posterPageTime = Params.POSTER_DUR // already assembled
        }
    }
    fun tapPoster(dir: Int) {
        val n = library?.cards?.size ?: 0
        if (n <= 1) return
        val target = (kotlin.math.round(posterPage).toInt() + dir)
            .coerceIn(0, n - 1)
        // at the ends a tap gives a small rubber nudge, not a wrap
        if (target.toFloat() == posterPage) {
            posterAnimJob?.cancel()
            posterAnimJob = scope.launch {
                animate(posterPage, posterPage + dir * 0.10f, 0f,
                    spring(dampingRatio = 0.55f, stiffness = 320f)) { v, _ ->
                    posterPage = v
                }
                animate(posterPage, target.toFloat(), 0f,
                    spring(dampingRatio = 0.62f, stiffness = 260f)) { v, _ ->
                    posterPage = v
                }
            }
        } else springPosterPage(target.toFloat())
    }
    var showSaveChoice by remember { mutableStateOf(false) }
    var saveMessage by remember { mutableStateOf<String?>(null) }
    // v4.1: save feedback is transient — poster page carries no
    // permanent text over the artwork (user: 字全删了)
    LaunchedEffect(saveMessage) {
        if (saveMessage != null) {
            kotlinx.coroutines.delay(2200)
            saveMessage = null
        }
    }
    var saving by remember { mutableStateOf(false) }

    // v3.4: align island to the phone's real system island: anchor =
    // display cutout (punch hole) center in 360-base units. Cutout
    // insets are still delivered while system bars are hidden;
    // statusBars inset is the secondary source, recording-derived
    // fallback (Params.FALLBACK_CENTER_Y) the last resort.
    var anchor by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    // v6.7 device screen corners + safe areas (360-base units)
    var screenCorners by remember {
        mutableStateOf(floatArrayOf(28f, 28f, 28f, 28f))
    }
    var safeBottomUnits by remember { mutableFloatStateOf(0f) }
    var safeTopUnits by remember { mutableFloatStateOf(0f) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val decor = (context as? ComponentActivity)?.window?.decorView
        fun applyInsets(insets: android.view.WindowInsets?) {
            if (insets == null) return
            val compat = WindowInsetsCompat.toWindowInsetsCompat(insets)
            val widthPx = context.resources.displayMetrics.widthPixels.toFloat()
            if (widthPx <= 0f) return
            val rect = compat.displayCutout?.boundingRects?.firstOrNull()
            val statusTop = compat.getInsets(WindowInsetsCompat.Type.statusBars()).top
            // v6.7: real screen corner radii (API 31+ roundedCorner)
            // + navigation/status safe areas, all in 360 units.
            val navBottom = compat.getInsets(
                WindowInsetsCompat.Type.navigationBars()).bottom
            safeBottomUnits = navBottom * 360f / widthPx
            safeTopUnits = statusTop * 360f / widthPx
            if (Build.VERSION.SDK_INT >= 31 && insets != null) {
                fun corner(pos: Int): Float? =
                    insets.getRoundedCorner(pos)?.radius
                        ?.takeIf { it > 0 }
                        ?.let { it * 360f / widthPx }
                val tl = corner(
                    android.view.RoundedCorner.POSITION_TOP_LEFT)
                val tr = corner(
                    android.view.RoundedCorner.POSITION_TOP_RIGHT)
                val br = corner(
                    android.view.RoundedCorner.POSITION_BOTTOM_RIGHT)
                val bl = corner(
                    android.view.RoundedCorner.POSITION_BOTTOM_LEFT)
                if (tl != null || tr != null ||
                    br != null || bl != null) {
                    val cur = screenCorners
                    screenCorners = floatArrayOf(
                        tl ?: cur[0], tr ?: cur[1],
                        br ?: cur[2], bl ?: cur[3])
                }
            }
            val cxPx: Float; val cyPx: Float
            when {
                rect != null && rect.width() > 0 -> {
                    cxPx = (rect.left + rect.right) / 2f
                    cyPx = (rect.top + rect.bottom) / 2f
                }
                statusTop > 0 -> { cxPx = widthPx / 2f; cyPx = statusTop / 2f }
                else -> return // keep fallback
            }
            anchor = Pair(cxPx * 360f / widthPx, cyPx * 360f / widthPx)
        }
        applyInsets(decor?.rootWindowInsets)
        decor?.setOnApplyWindowInsetsListener { _, insets ->
            applyInsets(insets); insets
        }
        onDispose { decor?.setOnApplyWindowInsetsListener(null) }
    }

    val controller = remember { AnimationController() }
    val particles = remember { ParticleEngine() }
    val bar = remember { DynamicBarState() }
    val expandAnim = remember { Animatable(0f) }
    val pressAnim = remember { Animatable(1f) }
    // v4.1 long-press island -> expanded card (morph expand).
    // v4.3 user: 弹出动画变得更 q 弹一点 — jelly spring: size
    // overshoots the target then settles with squash & stretch
    // in the geometry, ~0.6-0.8s to rest; closing recoils with
    // the same spring (slight undershoot past the capsule).
    // v4.4 expanded gallery: items + fractional focus (tap a side
    // strip, widths trade places), and mochi morph panels that
    // the 历史/分享 buttons expand into.
    var galleryItems by remember {
        mutableStateOf<List<com.muse.mochibar.dynamicbar.GalleryItem>>(
            emptyList())
    }
    var galleryFocus by remember { mutableFloatStateOf(0f) }
    var galleryAnimJob by remember { mutableStateOf<Job?>(null) }
    var panelKind by remember { mutableStateOf(0) } // 0 none 1 history 2 share
    // v6.5 Kyant liquid glass: backdrop source is ONLY the main
    // Canvas below; glass overlays are siblings above it and
    // never sample themselves (see glass/LiquidGlass.kt).
    val contentBackdrop = rememberContentBackdrop()
    // v6.6 history expand fix (user recording: 展开过程缺失 —
    // expanded island hard-jumped to full-screen history and
    // back): the old Animatable spring runs on the frame clock,
    // and the first history composition stalled the main thread
    // (synchronous thumbnail decodeFile in composition + first
    // Kyant backdrop draw), so when frames resumed the spring
    // clock had already elapsed and the value landed at 1 —
    // no intermediate frames ever presented. The panel is now
    // stepped by the shared frame loop with a capped per-frame
    // increment (see below): a stall can delay the expansion,
    // never skip it. Thumbnails are pre-decoded off-thread and
    // the grid only composes late in the expansion.
    var panelProgress by remember { mutableFloatStateOf(0f) }
    var panelTarget by remember { mutableFloatStateOf(0f) }
    var panelVel by remember { mutableFloatStateOf(0f) }
    // shared-element start of the 「历史」 title: centre of the
    // 历史 button at tap time (360-base units), captured so the
    // title can translate from the button to its title spot
    var histTitleStartX by remember { mutableFloatStateOf(90f) }
    var histTitleStartY by remember { mutableFloatStateOf(430f) }
    // v6.7 Q弹 (user: 不是很 q 弹): panelProgress is now a
    // real spring value integrated in the frame loop — slight
    // overshoot past full screen, elastic settle, undershoot
    // on close. Damping stays restrained (别太夸张). The
    // spring itself is the easing, no smootherstep on top.
    fun panelEased(): Float =
        panelProgress.coerceIn(-0.05f, 1.05f)
    fun panelMoving(): Boolean =
        panelKind != 0 &&
            (kotlin.math.abs(panelTarget - panelProgress) > 0.0015f ||
                kotlin.math.abs(panelVel) > 0.02f)
    fun openPanel(kind: Int) {
        Diagnostics.step(context, "panel_open kind=$kind")
        if (kind == 1) {
            val g = DynamicBar.geometry(bar)
            val stripTop = g.top + g.h - g.detailStripH
            histTitleStartX = g.cx - g.w / 2f + 14f +
                (g.w - 28f - 10f) / 4f
            histTitleStartY = stripTop + 11f + 22f
        }
        panelKind = kind
        panelTarget = 1f
    }
    fun closePanel() {
        // reverse through the same stepped progress; panelKind
        // resets in the frame loop once progress reaches 0, so
        // no alpha~0 clickable shield stays composed (v5.1)
        panelTarget = 0f
    }
    fun focusedGalleryItem():
        com.muse.mochibar.dynamicbar.GalleryItem? {
        if (galleryItems.isEmpty()) return null
        val i = ((kotlin.math.round(galleryFocus).toInt() %
            galleryItems.size) + galleryItems.size) % galleryItems.size
        return galleryItems[i]
    }
    val detailAnim = remember { Animatable(0f) }
    var detailOpen by remember { mutableStateOf(false) }
    var detailAnimJob by remember { mutableStateOf<Job?>(null) }
    // v4.6 pull-down expand (user: 修改一下灵动岛展开的手势，
    // 变成下拉展开，主页面下拉都可以): while a vertical drag is
    // driving the morph, detailOverride holds the finger's exact
    // progress (0..1); -1 = the spring owns it. Long-press stays
    // as the alternative trigger.
    var detailOverride by remember { mutableFloatStateOf(-1f) }
    // v5.2 expanded-view animation clock (see frame loop)
    var detailClock by remember { mutableFloatStateOf(0f) }
    // v6.3 收藏夹: detailKind 0 = pull-down gallery,
    // 1 = favourites shelf (tap island / drag pixel art in)
    var detailKind by remember { mutableIntStateOf(0) }
    var favItems by remember {
        mutableStateOf<List<com.muse.mochibar.dynamicbar.FavItem>>(
            emptyList())
    }
    var favView by remember { mutableStateOf<java.io.File?>(null) }
    var favDragBitmap by remember {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    // v6.4: long-press moves the WHOLE generated pixel art, not
    // a copy — favDragBitmap is the full-screen transparent
    // pixel layer (layer 2) translated with the finger, the
    // poster underneath keeps only paper + original +
    // transition, and favStoreBitmap is the square pixel card
    // actually written to the shelf on drop.
    var favStoreBitmap by remember {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    var favDragIndex by remember { mutableIntStateOf(-1) }
    var favDragOriginX by remember { mutableFloatStateOf(0f) }
    var favDragOriginY by remember { mutableFloatStateOf(0f) }
    var favDragX by remember { mutableFloatStateOf(0f) }
    var favDragY by remember { mutableFloatStateOf(0f) }
    var favDragNear by remember { mutableStateOf(false) }
    val favView2 = LocalView.current
    fun refreshFavorites() {
        scope.launch {
            favItems = withContext(Dispatchers.IO) {
                com.muse.mochibar.render.FavoritesStore.list(context)
                    .mapNotNull { e ->
                        val bmp = try {
                            val opts = android.graphics.BitmapFactory
                                .Options().apply { inSampleSize = 2 }
                            android.graphics.BitmapFactory.decodeFile(
                                e.file.absolutePath, opts)
                        } catch (t: Throwable) { null }
                            ?: return@mapNotNull null
                        // sampled colour grid for pillar clusters
                        val cols = 16; val rows = 22
                        val colors = IntArray(cols * rows)
                        for (r in 0 until rows) for (c in 0 until cols) {
                            val px = ((c + 0.5f) / cols *
                                bmp.width).toInt()
                                .coerceIn(0, bmp.width - 1)
                            val py = ((r + 0.5f) / rows *
                                bmp.height).toInt()
                                .coerceIn(0, bmp.height - 1)
                            colors[r * cols + c] = bmp.getPixel(px, py)
                        }
                        com.muse.mochibar.dynamicbar.FavItem(
                            bmp, e.file, e.timeMs, colors, cols, rows)
                    }
            }
        }
    }
    LaunchedEffect(Unit) { refreshFavorites() }
    fun detailEff(): Float =
        if (detailOverride >= 0f) detailOverride else detailAnim.value
    fun setDetail(open: Boolean, kind: Int? = null) {
        if (kind != null) detailKind = kind
        if (open && detailKind == 1) refreshFavorites()
        detailOpen = open
        Diagnostics.step(context,
            "detail_set open=$open from=${detailEff()}")
        if (!open) closePanel()
        detailAnimJob?.cancel()
        detailAnimJob = scope.launch {
            detailAnim.animateTo(if (open) 1f else 0f,
                spring(dampingRatio = Params.DETAIL_SPRING_DAMPING,
                    stiffness = Params.DETAIL_SPRING_STIFFNESS))
            Diagnostics.step(context,
                "detail_anim_done open=$open v=${detailAnim.value}")
        }
    }
    // pull state shared by the canvas gesture, the outside-tap
    // catcher, the island box and the bottom column, so a pull
    // starting anywhere on the main page drives the same morph
    val pullStart = remember { FloatArray(3) } // detail, timeMs, dy
    fun pullAllowed(): Boolean =
        (controller.phase == Phase.IDLE ||
            controller.phase == Phase.POSTER) && panelKind == 0
    fun beginPull() {
        // pull-down always opens the gallery; pulling up from an
        // open shelf just closes it (kind unchanged mid-gesture)
        if (!detailOpen) detailKind = 0
        detailAnimJob?.cancel()
        detailAnimJob = null
        pullStart[0] = detailEff()
        pullStart[1] = System.currentTimeMillis().toFloat()
        pullStart[2] = 0f
    }
    fun updatePull(totalDyUnits: Float) {
        pullStart[2] = totalDyUnits
        val raw = pullStart[0] +
            totalDyUnits / Params.DETAIL_PULL_UNITS
        // rubber-band past both ends, morph follows the finger
        val p = when {
            raw < 0f -> raw * 0.25f
            raw > 1f -> 1f + (raw - 1f) * 0.25f
            else -> raw
        }
        detailOverride = p.coerceIn(-0.03f, 1.05f)
        if (p > 0.02f) detailOpen = true
    }
    fun endPull(velocityUnits: Float) {
        val p = detailEff()
        val open = when {
            velocityUnits > Params.DETAIL_PULL_VELOCITY -> true
            velocityUnits < -Params.DETAIL_PULL_VELOCITY -> false
            else -> p > 0.45f
        }
        Diagnostics.step(context,
            "pull_end p=$p vel=$velocityUnits open=$open")
        // v5.1: settle through the same owned job as setDetail;
        // detailOverride is released synchronously so the spring
        // (and every click gate reading detailEff) can never be
        // stranded at a mid-morph value by a cancelled coroutine
        detailAnimJob?.cancel()
        detailOpen = open
        if (!open) closePanel()
        val from = p.coerceIn(0f, 1f)
        detailAnimJob = scope.launch {
            detailAnim.snapTo(from)
            detailOverride = -1f
            detailAnim.animateTo(if (open) 1f else 0f,
                spring(dampingRatio = Params.DETAIL_SPRING_DAMPING,
                    stiffness = Params.DETAIL_SPRING_STIFFNESS),
                initialVelocity = velocityUnits /
                    Params.DETAIL_PULL_UNITS)
            Diagnostics.step(context,
                "detail_anim_done open=$open v=${detailAnim.value}")
        }
        detailOverride = -1f
    }
    // incremental variant for detectVerticalDragGestures overlays
    // (catcher / island box / bottom column): same morph, velocity
    // tracked from drag segments
    val pullVel = remember { FloatArray(3) }
    fun pullDragStart() {
        beginPull()
        pullVel[0] = System.currentTimeMillis().toFloat()
        pullVel[1] = 0f; pullVel[2] = 0f
    }
    fun pullDragBy(deltaUnits: Float) {
        val total = pullStart[2] + deltaUnits
        val now = System.currentTimeMillis().toFloat()
        val dtMs = (now - pullVel[0]).coerceAtLeast(1f)
        pullVel[2] = (total - pullVel[1]) / dtMs * 1000f
        pullVel[0] = now; pullVel[1] = total
        updatePull(total)
    }
    fun pullDragEnd() = endPull(pullVel[2])
    fun cancelPull() {
        val p = detailEff()
        detailOverride = -1f
        setDetail(detailOpen && p > 0.45f)
    }
    // v4.3 history / share (island card buttons, real functions)
    var historyEntries by remember {
        mutableStateOf<List<com.muse.mochibar.render.HistoryStore.Entry>>(
            emptyList())
    }
    // v6.6: history thumbnails pre-decoded on IO when the panel
    // opens — never decodeFile inside composition (that stall
    // swallowed the whole expand animation, see panelProgress)
    var historyThumbs by remember {
        mutableStateOf<Map<String, android.graphics.Bitmap>>(
            emptyMap())
    }
    var historyView by remember {
        mutableStateOf<com.muse.mochibar.render.HistoryStore.Entry?>(null)
    }
    // v6.7: preload history entries + thumbnails as soon as
    // the gallery opens, so tapping 历史 never waits on decode
    // or first-upload during the expansion (user: 有点卡).
    fun loadHistory() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val entries = com.muse.mochibar.render
                    .HistoryStore.list(context)
                val thumbs = entries.mapNotNull { e ->
                    val bmp = try {
                        val opts = android.graphics
                            .BitmapFactory.Options()
                            .apply { inSampleSize = 3 }
                        android.graphics.BitmapFactory.decodeFile(
                            e.file.absolutePath, opts)
                    } catch (t: Throwable) { null }
                    bmp?.let { e.file.absolutePath to it }
                }.toMap()
                entries to thumbs
            }
            historyEntries = loaded.first
            historyThumbs = loaded.second
        }
    }
    LaunchedEffect(detailOpen) {
        if (detailOpen && detailKind == 0) loadHistory()
    }
    var sharing by remember { mutableStateOf(false) }
    // v6.2: 4 placed cards + up to 8 ghost particle sources
    // (photos 5..12) each track their own dissolve progress
    val prevDissolve = remember { FloatArray(12) }
    val rnd = remember { Random(7) }
    val soundPrevPhase = remember { mutableStateOf(Phase.IDLE) }
    val soundPrevPaused = remember { mutableStateOf(false) }
    fun soundSeconds(): Float = when (controller.phase) {
        Phase.RUNNING -> controller.time
        Phase.SAVED -> Params.SAVED_AT + controller.time
        Phase.WAVE -> Params.SOUND_WAVE_START + controller.time
        Phase.POSTER -> Params.SOUND_WAVE_START + Params.WAVE_DUR +
            controller.time
        else -> 0f
    }
    // Backgrounding freezes the frame clock; pause sound with it and
    // resync on return instead of letting the track run ahead.
    androidx.compose.runtime.DisposableEffect(sound) {
        val activity = context as? ComponentActivity
        val observer = object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) {
                sound.pause()
            }
            override fun onResume(owner: LifecycleOwner) {
                if (!controller.paused &&
                    (controller.phase == Phase.RUNNING ||
                        controller.phase == Phase.SAVED ||
                        controller.phase == Phase.WAVE)) {
                    sound.resumeOrStart(soundSeconds())
                }
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose {
            activity?.lifecycle?.removeObserver(observer)
            sound.release()
        }
    }

    // v3.7 photo picking, hardened after the device report
    // "无法添加图片": v3.6 launched PickMultipleVisualMedia and
    // silently returned on an empty result, so a system picker that
    // finishes immediately (unavailable / over its max limit on some
    // OEM builds) looked like tapping did nothing. Now: availability
    // + max-limit clamp up front, an ACTION_OPEN_DOCUMENT fallback
    // when the photo picker is unavailable, throws, or returns empty
    // almost instantly, and a visible message for every outcome.
    var pickLaunchedAt by remember { mutableStateOf(0L) }
    // handlePicked (below) may need the document launcher before its
    // declaration point; route through a remembered holder.
    val docLauncherRef = remember {
        arrayOfNulls<androidx.activity.result.ActivityResultLauncher<
            Array<String>>>(1)
    }
    var pickFallbackTried by remember { mutableStateOf(false) }
    fun handlePicked(uris: List<android.net.Uri>, source: String) {
        Diagnostics.step(context, "pick_result src=$source n=${uris.size}")
        if (uris.isEmpty()) {
            val instant = System.currentTimeMillis() - pickLaunchedAt < 800L
            if (source == "picker" && instant && !pickFallbackTried) {
                pickFallbackTried = true
                pickMessage = "系统选图器没打开，换文件选图试试"
                Diagnostics.step(context, "pick_fallback instant_empty")
                try {
                    docLauncherRef[0]?.launch(arrayOf("image/*"))
                        ?: throw IllegalStateException("no doc launcher")
                    pickLaunchedAt = System.currentTimeMillis()
                } catch (t: Throwable) {
                    CrashGuard.record(context, t)
                    pickMessage = "选图器没能打开，再点卡片试一次"
                }
            } else {
                pickMessage = "没有选择照片，点卡片可再试"
            }
            return
        }
        picking = true; pickMessage = null
        scope.launch {
            // v3.8: copy picks into app-private storage immediately
            // (URI grants are transient and Photo Picker grants are
            // not persistable), then decode from private files.
            // Per-image failures are skipped with a reason; a failed
            // re-pick keeps the previous working selection.
            val result = try {
                withContext(Dispatchers.IO) {
                    SelectionStore.importUris(context, uris)
                }
            } catch (t: Throwable) {
                CrashGuard.record(context, t)
                SelectionStore.Result(null, 0,
                    listOf(CardEngine.DecodeFailure.UNKNOWN))
            }
            picking = false
            val lib = result.library
            if (lib != null) {
                library = lib
                hasSelection = true
                coverIndex = 0
                homePage = 0f; homeOffset = 0f
                posterIndex = 0; posterPage = 0f
                bar.total = lib.total.coerceAtLeast(1)
                particles.clear(); prevDissolve.fill(0f)
                Diagnostics.step(context, "picked n=${lib.total}")
                if (result.failures.isNotEmpty()) {
                    pickMessage = "已载入 ${result.successCount} 张，" +
                        "${result.failures.size} 张没能载入" +
                        "（${result.failureSummary()}）"
                }
            } else {
                pickMessage = "没能载入（${result.failureSummary()}），" +
                    "换几张试试"
            }
        }
    }
    val pickMax = remember {
        if (Build.VERSION.SDK_INT >= 33) {
            val limit = try {
                android.provider.MediaStore.getPickImagesMaxLimit()
            } catch (t: Throwable) { Params.MOSAIC_MAX_PICK }
            minOf(Params.MOSAIC_MAX_PICK, limit).coerceAtLeast(2)
        } else Params.MOSAIC_MAX_PICK
    }
    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(pickMax)
    ) { uris -> handlePicked(uris, "picker") }
    val docLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> handlePicked(uris.take(Params.MOSAIC_MAX_PICK), "documents") }
    docLauncherRef[0] = docLauncher
    fun launchPicker() {
        if (controller.phase != Phase.IDLE || picking) {
            pickMessage = "等当前动画结束再选图"
            return
        }
        pickMessage = null
        pickFallbackTried = false
        pickLaunchedAt = System.currentTimeMillis()
        val pickerAvailable = try {
            ActivityResultContracts.PickVisualMedia
                .isPhotoPickerAvailable(context)
        } catch (t: Throwable) { false }
        Diagnostics.step(context,
            "pick_launch available=$pickerAvailable max=$pickMax")
        try {
            if (pickerAvailable) {
                pickLauncher.launch(
                    PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.ImageOnly))
            } else {
                pickFallbackTried = true
                docLauncher.launch(arrayOf("image/*"))
            }
        } catch (t: Throwable) {
            CrashGuard.record(context, t)
            Diagnostics.step(context, "pick_launch_threw fallback")
            try {
                pickFallbackTried = true
                pickLaunchedAt = System.currentTimeMillis()
                docLauncher.launch(arrayOf("image/*"))
            } catch (t2: Throwable) {
                CrashGuard.record(context, t2)
                pickMessage = "选图器没能打开，再点卡片试一次"
            }
        }
    }
    LaunchedEffect(Unit) {
        // v3.8: restore the private-file selection; the pre-v3.8
        // URI-string record (dead grants) is cleared inside, so an
        // upgraded user lands on a clean blank card, not stuck.
        val result = try {
            withContext(Dispatchers.IO) { SelectionStore.loadPersisted(context) }
        } catch (t: Throwable) { null }
        var restored = false
        val lib = result?.library
        if (lib != null) {
            library = lib; hasSelection = true
            bar.total = lib.total.coerceAtLeast(1)
            restored = true
            Diagnostics.step(context, "selection_restored n=${lib.total}")
            if (result.failures.isNotEmpty()) {
                pickMessage = "上次有 ${result.failures.size} 张没能恢复" +
                    "（${result.failureSummary()}）"
            }
        }
        if (!restored) {
            // v3.6 blank-card home: no auto gallery photos, the user
            // taps the blank card to add their own pictures
            library = null
            hasSelection = false
            bar.total = 0
        }
    }

    // Single shared clock: state machine + particles + bar time.
    // Pausing freezes the same clock; nothing restarts or duplicates.
    LaunchedEffect(Unit) {
        var last = withFrameMillis { it }
        while (true) {
            val now = withFrameMillis { it }
            val rawDt = ((now - last) / 1000f).coerceIn(0f, 0.25f)
            // v6.3: adaptive particle budget from real frame
            // time; animation clock steps the full elapsed time
            // (substepped in the controller) so sound + animation
            // stay aligned and complete under load
            particles.onFrameDt(rawDt)
            frameDt = rawDt
            val dt = rawDt
            last = now
            try { controller.update(dt) } catch (t: Throwable) { CrashGuard.record(context, t) }
            // persisted completion-chain steps (diagnosable build)
            when (controller.phase) {
                Phase.RUNNING -> {
                    stepOnce("run_start")
                    if (controller.runTime >= Params.FLASH_AT - 0.5f) stepOnce("pre_flash t=3.5")
                    if (controller.runTime >= Params.FLASH_AT) stepOnce("flash t=4.0 count60")
                }
                Phase.WAVE -> stepOnce("island_wave")
                Phase.POSTER -> stepOnce("poster_shown")
                Phase.SAVED -> stepOnce("saved_shown")
                Phase.RESETTING -> stepOnce("resetting")
                Phase.CANCELLING -> stepOnce("cancelling")
                Phase.IDLE -> {
                    if (stepFlags.contains("saved_shown")) {
                        stepOnce("back_to_idle_ok"); stepFlags.clear()
                    } else if (stepFlags.contains("poster_shown") ||
                        stepFlags.contains("island_wave")) {
                        stepFlags.clear()
                    }
                }
            }
            // v3.5 sound follows the same state machine/clock:
            // start on absorption, seamless through Saved into the
            // wave, pause with the island, fade out on cancel/reset.
            val curPhase = controller.phase
            if (curPhase != soundPrevPhase.value) {
                when (curPhase) {
                    Phase.RUNNING -> sound.startAt(controller.time)
                    Phase.WAVE -> sound.syncWave(
                        Params.SOUND_WAVE_START + controller.time)
                    Phase.CANCELLING, Phase.RESETTING -> sound.fadeStop()
                    else -> Unit // SAVED/POSTER: same track continues
                }
                soundPrevPhase.value = curPhase
            }
            if (controller.paused != soundPrevPaused.value) {
                if (controller.paused) sound.pause()
                else if (curPhase == Phase.RUNNING) {
                    sound.resumeOrStart(soundSeconds())
                }
                soundPrevPaused.value = controller.paused
            }
            // silent/vibrate toggled mid-run: stop forcing sound;
            // back to normal resumes in sync (checked twice a second)
            if (frame % 30 == 0 && !controller.paused &&
                (curPhase == Phase.RUNNING || curPhase == Phase.SAVED ||
                    curPhase == Phase.WAVE)) {
                if (!sound.canPlay()) sound.pause()
                else sound.resumeOrStart(soundSeconds())
            }
            if (!controller.paused) bar.time += dt
            // v5.3 gravity parallax spring on the shared clock;
            // active only on the home phase, blends out elsewhere
            gravity.step(minOf(dt, 0.05f), controller.phase == Phase.IDLE ||
                controller.phase == Phase.POSTER)
            // v5.2: expanded view has its own clock, advanced
            // whenever the island is expanded regardless of
            // phase/paused, so gallery pillars never freeze.
            // Heartbeat log every ~3s while expanded: frame
            // count + clock + focus + panel prove on device
            // whether frames and animation time are advancing.
            if (detailEff() > 0.02f) {
                // v6.7: pillar clock freezes while the history
                // spring travels — expansion owns the frame
                if (!(panelKind == 1 && panelMoving()))
                    detailClock += minOf(dt, 0.05f)
                bar.detailTime = detailClock
                if (frame % 180 == 0) {
                    Diagnostics.step(context,
                        "detail_frame f=$frame " +
                            "clock=$detailClock " +
                            "eff=${detailEff()} " +
                            "focus=$galleryFocus " +
                            "panel=${panelEased()}")
                }
            }
            // v6.6 capped stepping (a stall delays, never skips)
            // + v6.7 Q弹 spring: substepped semi-implicit
            // integration, dt capped at 1/30 so a hitch cannot
            // teleport the value or destabilise the spring.
            if (panelKind != 0 && panelMoving()) {
                val stiffness = if (panelKind == 1) 165f else 190f
                val zeta = if (panelKind == 1) 0.76f else 0.82f
                val damp = 2f * zeta *
                    kotlin.math.sqrt(stiffness)
                var remain = minOf(dt, 1f / 30f)
                while (remain > 0f) {
                    val h = minOf(remain, 1f / 240f)
                    val accel = stiffness *
                        (panelTarget - panelProgress) -
                        damp * panelVel
                    panelVel += accel * h
                    panelProgress += panelVel * h
                    remain -= h
                }
                if (kotlin.math.abs(panelTarget - panelProgress) <=
                        0.0015f &&
                    kotlin.math.abs(panelVel) <= 0.02f) {
                    panelProgress = panelTarget
                    panelVel = 0f
                    if (panelTarget == 0f) panelKind = 0
                }
            } else if (panelKind != 0 && panelTarget == 0f &&
                panelProgress == 0f) {
                panelKind = 0
            }
            if (controller.phase == Phase.POSTER &&
                posterPageTime < Params.POSTER_DUR) {
                posterPageTime = minOf(Params.POSTER_DUR, posterPageTime + dt)
            }
            frame++
        }
    }

    val lib = library
    // v4.5 home flowing-pixel background: palettes extracted once
    // per library (centred card colour), renderer reused per frame
    val homeBg = remember {
        com.muse.mochibar.render.HomeBackground()
    }
    val homePalettes = remember(library) {
        library?.cards?.map {
            com.muse.mochibar.render.HomeBackground.paletteOf(it)
        } ?: emptyList()
    }
    // v3.5 chain: wave reveals the poster of the front card first
    LaunchedEffect(controller.phase) {
        if (controller.phase == Phase.WAVE) {
            val n = library?.cards?.size ?: 0
            if (n > 0) posterIndex = ((coverIndex % n) + n) % n
            posterPage = posterIndex.toFloat()
            posterPageTime = 0f
            particles.clear()
            prevDissolve.fill(0f)
        }
        if (controller.phase == Phase.POSTER &&
            posterPageTime == 0f) {
            // v4.2: the complete generated poster was already
            // under the water for the whole ripple, so the
            // poster phase starts settled — no re-assembly.
            posterPageTime = Params.POSTER_DUR
        }
    }
    // v4.0: pre-render settled poster pages (current + neighbours)
    // off the UI thread so paging draws cached bitmaps only and
    // never computes 760 tiles mid-swipe.
    LaunchedEffect(controller.phase, posterIndex, canvasW, canvasH) {
        // v4.2: also pre-render during Saved/wave so the poster
        // page is cached before the water calms.
        if ((controller.phase != Phase.POSTER &&
                controller.phase != Phase.SAVED &&
                controller.phase != Phase.WAVE) || canvasW < 2) {
            return@LaunchedEffect
        }
        val cards = library?.cards ?: return@LaunchedEffect
        if (cards.isEmpty()) return@LaunchedEffect
        val n = cards.size
        val cur = if (controller.phase == Phase.POSTER)
            ((posterIndex % n) + n) % n
            else ((coverIndex % n) + n) % n
        withContext(Dispatchers.Default) {
            for (d in intArrayOf(0, 1, -1)) {
                val idx = ((cur + d) % n + n) % n
                RenderEngine.posterPageBitmap(cards[idx], idx,
                    canvasW, canvasH)
            }
        }
    }
    // v4.3: generation complete -> record every generated pixel
    // poster into history (private PNGs, newest first). Fires once
    // per entry into POSTER; replaying records a fresh generation.
    LaunchedEffect(controller.phase) {
        if (controller.phase != Phase.POSTER) return@LaunchedEffect
        val cards = library?.cards ?: return@LaunchedEffect
        if (cards.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val bitmaps = cards.mapIndexedNotNull { i, card ->
                RenderEngine.pixelCardBitmap(card, i)
            }
            com.muse.mochibar.render.HistoryStore.record(context, bitmaps)
        }
    }
    // v4.4: build the island gallery items off the UI thread.
    // Multi-select: one pixel card per photo. Single photo:
    // history pixel posters fill the side strips (newest skipped,
    // it is usually this same generation), blank glass strips if
    // there is no history — never a duplicated fake photo. No
    // selection: history cards, or blank strips. Bitmaps are the
    // cached square pixel posters; long-press never computes
    // 760 tiles mid-morph.
    LaunchedEffect(library, detailOpen) {
        val cards = library?.cards ?: emptyList()
        val built = withContext(Dispatchers.IO) {
            val items = ArrayList<
                com.muse.mochibar.dynamicbar.GalleryItem>()
            fun historyItems(skip: Int, max: Int):
                List<com.muse.mochibar.dynamicbar.GalleryItem> {
                val entries = com.muse.mochibar.render.HistoryStore
                    .list(context).drop(skip).take(max)
                return entries.mapNotNull { e ->
                    val bmp = try {
                        val opts = android.graphics.BitmapFactory
                            .Options().apply { inSampleSize = 2 }
                        android.graphics.BitmapFactory.decodeFile(
                            e.file.absolutePath, opts)
                    } catch (t: Throwable) { null }
                    bmp?.let {
                        com.muse.mochibar.dynamicbar.GalleryItem(
                            bitmap = it, card = null, pageIndex = 0,
                            lines = listOf(
                                "拍摄时间" to java.text
                                    .SimpleDateFormat(
                                        "yyyy年M月d日 HH:mm",
                                        java.util.Locale.CHINA)
                                    .format(java.util.Date(e.timeMs)),
                                "格式" to "历史海报"),
                            historyFile = e.file)
                    }
                }
            }
            fun blank() = com.muse.mochibar.dynamicbar.GalleryItem(
                bitmap = null, card = null, pageIndex = 0,
                lines = emptyList(), blank = true)
            when {
                cards.size >= 2 -> cards.forEachIndexed { i, card ->
                    items += com.muse.mochibar.dynamicbar.GalleryItem(
                        bitmap = RenderEngine.pixelCardBitmap(card, i),
                        card = card, pageIndex = i,
                        lines = card.details?.lines ?: emptyList())
                }
                cards.size == 1 -> {
                    val hist = historyItems(skip = 1, max = 2)
                    items += hist.getOrNull(0) ?: blank()
                    items += com.muse.mochibar.dynamicbar.GalleryItem(
                        bitmap = RenderEngine.pixelCardBitmap(
                            cards[0], 0),
                        card = cards[0], pageIndex = 0,
                        lines = cards[0].details?.lines
                            ?: emptyList())
                    items += hist.getOrNull(1) ?: blank()
                }
                else -> {
                    val hist = historyItems(skip = 0, max = 7)
                    if (hist.size >= 3) items += hist
                    else {
                        items += hist.getOrNull(0) ?: blank()
                        items += hist.getOrNull(1) ?: blank()
                        items += blank()
                    }
                }
            }
            items
        }
        galleryItems = built
        // focus lands on the current photo when the gallery opens
        val cur = if (controller.phase == Phase.POSTER) posterIndex
            else coverIndex
        val pos = built.indexOfFirst {
            it.card != null && it.pageIndex ==
                ((cur % maxOf(cards.size, 1)) + maxOf(cards.size, 1)) %
                maxOf(cards.size, 1)
        }
        galleryAnimJob?.cancel()
        galleryFocus = if (pos >= 0) pos.toFloat()
            else (built.size / 2).toFloat()
        bar.detailBitmap = built.getOrNull(
            kotlin.math.round(galleryFocus).toInt())?.bitmap
    }
    // Bar/light state computed in composition (not in Canvas draw) so
    // the mochi button overlay and the Canvas morph layer share the
    // exact same geometry every frame — no one-frame lag misalignment.
    @Suppress("UNUSED_EXPRESSION") frame
    anchor?.let { bar.anchorCenterX = it.first; bar.anchorCenterY = it.second }
    bar.detail = detailEff()
    // v6.5 history one-take: panelProgress drives the island ->
    // full-screen expansion while history is open/closing
    bar.historyExpand = if (panelKind == 1) panelEased() else 0f
    bar.historyMoving = panelKind == 1 && panelMoving()
    bar.screenCornerTL = screenCorners[0]
    bar.screenCornerTR = screenCorners[1]
    bar.screenCornerBR = screenCorners[2]
    bar.screenCornerBL = screenCorners[3]
    if (canvasW > 0 && canvasH > 0)
        bar.screenHUnits = canvasH * 360f / canvasW
    // v4.4 gallery state rides the same per-frame composition
    bar.favMode = detailKind == 1
    bar.favItems = favItems
    bar.favHover = favDragNear && favDragBitmap != null
    bar.galleryItems = galleryItems
    bar.galleryFocus = galleryFocus
    bar.detailLines = focusedGalleryItem()?.lines ?: emptyList()
    val phase = controller.phase
    val t = controller.runTime
    val running = phase == Phase.RUNNING || phase == Phase.SAVED
    val transF = controller.transitionF
        // ---- bar + light state from the unified timeline ----
        var gather = 0f; var beamForm = 0f; var beamStrength = 0f
        var dissolve = 0f; var cardAlpha = 1f; var response = 0f
        var deform = 0f
        when (phase) {
            Phase.RUNNING, Phase.SAVED -> {
                bar.expand = Timeline.expandProgress(t)
                bar.count = Timeline.countAt(t, bar.total)
                bar.progress = Timeline.progressAt(t)
                bar.mode = when {
                    phase == Phase.SAVED -> BarMode.SAVED
                    controller.paused -> BarMode.PAUSED
                    else -> BarMode.BACKING_UP
                }
                // v3.4: light point fades out after absorption so
                // Saved holds clean; deform grows with the dissolve
                gather = Timeline.lightPoint(t)
                beamForm = Timeline.beamForm(t)
                beamStrength = Timeline.beamStrength(t)
                dissolve = Timeline.dissolveProgress(t)
                response = Timeline.cardResponse(t)
                deform = Timeline.cardDeform(t)
                bar.mouthStrength = beamStrength * Timeline.mouthFade(t)
                bar.intake = if (controller.paused) bar.intake else Timeline.intake(t)
                bar.recoil = Timeline.recoil(t)
                bar.light = gather
            }
            Phase.WAVE -> {
                // top mochi button emits the dome wave downward:
                // one liquid elastic pulse during the burst, mouth
                // retracts, Saved content dissolves into IDLE while
                // the edge afterglow decays
                val f = transF
                val burstF = (f / Params.WAVE_BURST_END)
                    .coerceIn(0f, 1f)
                val pulse = sin(burstF * Math.PI.toFloat())
                bar.expand = 1f - 0.55f *
                    (f / 0.65f).coerceIn(0f, 1f)
                bar.intake = pulse * 0.75f
                bar.recoil = sin(burstF * 12f) *
                    (1f - burstF) * 0.6f
                bar.mouthStrength = (1f - burstF * 1.6f)
                    .coerceIn(0f, 1f)
                bar.light = 0.35f + 0.65f * pulse
                bar.mode = if (f < 0.22f) BarMode.SAVED else BarMode.IDLE
                cardAlpha = 0f
                gather = pulse * 0.8f; beamForm = 1f
                beamStrength = pulse * 0.35f
            }
            Phase.POSTER -> {
                // poster holds; island collapsed + sharp above photo,
                // only a faint rim light answers the tiles
                bar.intake = 0f; bar.recoil = 0f
                bar.expand = 0f
                bar.mouthStrength = 0f
                bar.light = 0.18f + 0.22f *
                    (posterPageTime / Params.POSTER_DUR).coerceIn(0f, 1f)
                bar.mode = BarMode.IDLE
                cardAlpha = 0f
            }
            Phase.RESETTING -> {
                // dark beat / poster fade, then stack reappears
                val f = transF
                bar.intake = 0f; bar.recoil = 0f
                bar.expand = 1f - f
                bar.mouthStrength = (1f - f * 2f).coerceIn(0f, 1f)
                bar.light = (1f - f * 2f).coerceIn(0f, 1f)
                bar.mode = if (f < 0.5f) BarMode.SAVED else BarMode.IDLE
                cardAlpha = ((f - 0.25f) / 0.6f).coerceIn(0f, 1f)
                beamStrength = (1f - f * 2.2f).coerceIn(0f, 1f) * 0.4f
                gather = beamStrength; beamForm = 1f
            }
            Phase.CANCELLING -> {
                // smooth interrupt: beam/light decay, cards come back
                val f = transF
                bar.intake *= (1f - f); bar.recoil = 0f
                bar.expand = 1f - f
                bar.mouthStrength = 1f - f
                bar.light = 1f - f
                bar.mode = BarMode.BACKING_UP
                cardAlpha = 1f
                dissolve = (1f - f) * prevDissolve.max()
                deform = dissolve
                beamStrength = (1f - f) * 0.8f
                gather = 1f - f; beamForm = 1f
            }
            Phase.IDLE -> {
                bar.intake = 0f; bar.recoil = 0f
                bar.expand = expandAnim.value
                bar.mouthStrength = 0f
                bar.light = expandAnim.value * 0.25f
                if (!controller.infoMode) bar.mode = BarMode.IDLE
            }
        }
        bar.pressScale = if (phase == Phase.WAVE) {
            1f + Params.WAVE_ISLAND_PULSE * sin(
                (transF / Params.WAVE_BURST_END).coerceIn(0f, 1f) *
                    Math.PI.toFloat())
        } else pressAnim.value
    // v3.7: gesture callbacks must read the CURRENT library, not the
    // value captured when pointerInput(Unit) first composed (null on
    // a blank-card home, which also killed page-flip/poster swipe).
    val libState = rememberUpdatedState(lib)
    // v5.1: back to mochi-compose; no backdrop recording layer
    // sits between the Canvas and the glass overlays any more.
    Box(Modifier.fillMaxSize().background(Color(0xFF050505))) {
        Canvas(Modifier.fillMaxSize()
            .layerBackdrop(contentBackdrop)
            .pointerInput(Unit) {
                // v4.0 ONE unified gesture detector, fractional-page
                // motion. Tap vs drag by displacement in a single
                // stream. Drag writes page state directly (no
                // per-event coroutine), so cards/poster follow the
                // finger every frame; release springs to the target
                // page with overshoot. Nothing flips by index jump.
                val slop = viewConfiguration.touchSlop
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downPos = down.position
                        val downAt = System.currentTimeMillis()
                        var favDragging = false
                        var dragging = false
                        // v4.6 direction lock: horizontal = card /
                        // poster swipe, vertical = pull-down island
                        // expand (main page anywhere). First axis
                        // past slop wins for the whole gesture.
                        var pulling = false
                        var velY = 0f; var lastDyUnits = 0f
                        var lastDx = 0f; var lastDy = 0f
                        swipeX = 0f; dragVelocity = 0f; lastDragX = 0f
                        lastDragAt = System.currentTimeMillis()
                        val startPage = homePage
                        val startOffset = homeOffset
                        val startPoster = posterPage
                        var lastUnits = 0f
                        while (true) {
                            // v6.3 long-press pixel art: wake at
                            // 430ms even if the finger is still
                            val remain = 430L -
                                (System.currentTimeMillis() - downAt)
                            val event = if (!dragging && !pulling &&
                                !favDragging && remain > 0)
                                withTimeoutOrNull(remain) {
                                    awaitPointerEvent()
                                } else awaitPointerEvent()
                            if (event == null) {
                                val libNow = libState.value
                                val inPixel = downPos.y >
                                    size.height * 0.50f &&
                                    downPos.y < size.height * 0.92f &&
                                    kotlin.math.abs(downPos.x -
                                        size.width / 2f) <
                                        size.width * 0.42f
                                if (controller.phase == Phase.POSTER &&
                                    !detailOpen && panelKind == 0 &&
                                    posterPageTime >= Params.POSTER_DUR &&
                                    inPixel && libNow != null &&
                                    libNow.cards.isNotEmpty()) {
                                    val idx = ((posterIndex %
                                        libNow.cards.size) +
                                        libNow.cards.size) %
                                        libNow.cards.size
                                    // v6.4: lift the whole pixel
                                    // layer itself (transparent
                                    // full-screen layer 2); the
                                    // square card is only what
                                    // gets stored on drop
                                    val bmp = RenderEngine
                                        .posterPageBitmap(
                                            libNow.cards[idx], idx,
                                            size.width, size.height,
                                            layer = 2)
                                    val storeBmp = RenderEngine
                                        .pixelCardBitmap(
                                            libNow.cards[idx], idx)
                                    if (bmp != null && storeBmp != null) {
                                        favDragging = true
                                        favDragBitmap = bmp
                                        favStoreBitmap = storeBmp
                                        favDragIndex = idx
                                        favDragOriginX = downPos.x
                                        favDragOriginY = downPos.y
                                        favDragX = downPos.x
                                        favDragY = downPos.y
                                        favDragNear = false
                                        favView2.performHapticFeedback(
                                            android.view
                                                .HapticFeedbackConstants
                                                .LONG_PRESS)
                                        Diagnostics.step(context,
                                            "fav_drag_start idx=$idx")
                                    }
                                }
                                continue
                            }
                            val change = event.changes
                                .firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dx = change.position.x - downPos.x
                            val dy = change.position.y - downPos.y
                            lastDx = dx; lastDy = dy
                            if (favDragging) {
                                favDragX = change.position.x
                                favDragY = change.position.y
                                val unitPx = (size.width / 360f)
                                    .coerceAtLeast(1f)
                                val gg = DynamicBar.geometry(bar)
                                val near = change.position.y / unitPx <
                                    gg.top + gg.h + 120f &&
                                    kotlin.math.abs(
                                        change.position.x / unitPx -
                                            gg.cx) < 155f
                                if (near && !favDragNear) {
                                    favDragNear = true
                                    favView2.performHapticFeedback(
                                        android.view
                                            .HapticFeedbackConstants
                                            .CLOCK_TICK)
                                    // island auto-expands into
                                    // the rectangular shelf
                                    setDetail(true, kind = 1)
                                } else if (!near && favDragNear) {
                                    favDragNear = false
                                    setDetail(false)
                                }
                                change.consume()
                                continue
                            }
                            if (!dragging && !pulling &&
                                kotlin.math.abs(dx) > slop &&
                                kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                                dragging = true
                                // grab the running spring mid-flight
                                homeAnimJob?.cancel()
                                posterAnimJob?.cancel()
                            }
                            if (!dragging && !pulling &&
                                kotlin.math.abs(dy) > slop &&
                                kotlin.math.abs(dy) >=
                                    kotlin.math.abs(dx) &&
                                pullAllowed()) {
                                pulling = true
                                homeAnimJob?.cancel()
                                posterAnimJob?.cancel()
                                beginPull()
                                lastDragAt =
                                    System.currentTimeMillis()
                            }
                            if (pulling) {
                                val unit = size.width / 360f
                                val dyUnits = dy / unit
                                val now = System.currentTimeMillis()
                                val dtMs = (now - lastDragAt)
                                    .coerceAtLeast(1L)
                                velY = (dyUnits - lastDyUnits) /
                                    dtMs * 1000f
                                lastDyUnits = dyUnits
                                lastDragAt = now
                                updatePull(dyUnits)
                                change.consume()
                            }
                            if (dragging) {
                                swipeX = dx
                                val unit = size.width / 360f
                                val raw = dx / unit
                                val now = System.currentTimeMillis()
                                val dtMs = (now - lastDragAt)
                                    .coerceAtLeast(1L)
                                dragVelocity = (raw - lastUnits) /
                                    dtMs * 1000f
                                lastUnits = raw; lastDragAt = now
                                val n = libState.value?.cards?.size ?: 0
                                when (controller.phase) {
                                    Phase.IDLE -> if (n > 1 && hasSelection) {
                                        // fractional page, rubber band
                                        // past +-1.15 pages from grab
                                        val pages = -raw /
                                            Params.HOME_PAGE_UNITS
                                        val damped = if (
                                            kotlin.math.abs(pages) <= 1.15f
                                        ) pages else kotlin.math.sign(pages) *
                                            (1.15f + (kotlin.math.abs(pages) -
                                                1.15f) * 0.30f)
                                        homePage = startPage + damped
                                    } else {
                                        // blank / single card rubber drag
                                        homeOffset = startOffset + if (
                                            kotlin.math.abs(raw) <= 92f
                                        ) raw else kotlin.math.sign(raw) *
                                            (92f + (kotlin.math.abs(raw) -
                                                92f) * 0.34f)
                                    }
                                    Phase.POSTER -> {
                                        // v4.1 fractional page follows
                                        // the finger anywhere on the
                                        // poster; first/last page
                                        // rubber-band past the ends
                                        val maxPage = (n - 1)
                                            .coerceAtLeast(0).toFloat()
                                        var page = startPoster -
                                            raw / 360f
                                        page = when {
                                            page < 0f -> page * 0.35f
                                            page > maxPage -> maxPage +
                                                (page - maxPage) * 0.35f
                                            else -> page
                                        }
                                        posterPage = page
                                        if (n > 0) posterIndex =
                                            kotlin.math.round(page)
                                                .toInt().coerceIn(0, n - 1)
                                    }
                                    else -> Unit
                                }
                                change.consume()
                            }
                        }
                        val n = libState.value?.cards?.size ?: 0
                        when {
                            favDragging -> {
                                val bmp = favStoreBitmap
                                val unitPx = (size.width / 360f)
                                    .coerceAtLeast(1f)
                                if (favDragNear && bmp != null) {
                                    // fly into the shelf, then store
                                    val gg = DynamicBar.geometry(bar)
                                    val tx = gg.cx * unitPx
                                    val ty = (gg.top + gg.h * 0.62f) *
                                        unitPx
                                    val sx = favDragX; val sy = favDragY
                                    scope.launch {
                                        animate(0f, 1f, 0f,
                                            spring(dampingRatio = 0.82f,
                                                stiffness = 300f)) { f, _ ->
                                            favDragX = sx + (tx - sx) * f
                                            favDragY = sy + (ty - sy) * f
                                        }
                                        val added = withContext(
                                            Dispatchers.IO) {
                                            com.muse.mochibar.render
                                                .FavoritesStore
                                                .add(context, bmp)
                                        }
                                        favDragBitmap = null
                                        favStoreBitmap = null
                                        favDragIndex = -1
                                        favDragNear = false
                                        refreshFavorites()
                                        // v6.4: the pixel art left
                                        // the poster whole; now
                                        // refill it with the tile
                                        // assembly animation
                                        posterPageTime = 0f
                                        saveMessage = if (added)
                                            "已收藏到收藏夹"
                                        else "已经在收藏夹里了"
                                        Diagnostics.step(context,
                                            "fav_drop added=$added refill")
                                    }
                                } else {
                                    // cancel: the whole pixel art
                                    // springs back to its exact
                                    // origin (no refill animation)
                                    val sx = favDragX; val sy = favDragY
                                    scope.launch {
                                        animate(0f, 1f, 0f,
                                            spring(dampingRatio = 0.62f,
                                                stiffness = 260f)) { f, _ ->
                                            favDragX = sx +
                                                (downPos.x - sx) * f
                                            favDragY = sy +
                                                (downPos.y - sy) * f
                                        }
                                        favDragBitmap = null
                                        favStoreBitmap = null
                                        favDragIndex = -1
                                        favDragNear = false
                                    }
                                    Diagnostics.step(context,
                                        "fav_drag_cancel")
                                }
                            }
                            pulling -> endPull(velY)
                            dragging -> when (controller.phase) {
                                Phase.IDLE -> if (n > 1 && hasSelection) {
                                    val base = kotlin.math.round(startPage)
                                    val moved = homePage - base
                                    val target = when {
                                        dragVelocity <
                                            -Params.HOME_FLIP_VELOCITY ->
                                            base + 1f
                                        dragVelocity >
                                            Params.HOME_FLIP_VELOCITY ->
                                            base - 1f
                                        moved > 0.32f -> base + 1f
                                        moved < -0.32f -> base - 1f
                                        else -> base
                                    }
                                    springHomePage(target,
                                        -dragVelocity /
                                            Params.HOME_PAGE_UNITS)
                                } else {
                                    springHomeOffset(dragVelocity)
                                }
                                Phase.POSTER -> {
                                    // settle on the nearest page,
                                    // fling velocity projected in
                                    val velPages = -dragVelocity / 360f
                                    val projected = posterPage +
                                        velPages * 0.22f
                                    springPosterPage(
                                        kotlin.math.round(projected)
                                            .toFloat(), velPages)
                                }
                                else -> springHomeOffset(0f)
                            }
                            // tap: quick + small displacement (dragging
                            // / pulling never reach here, and a long
                            // vertical drag in a no-pull state must
                            // not fire a tap either)
                            else -> if (kotlin.math.abs(lastDx) >
                                    slop * 3f ||
                                kotlin.math.abs(lastDy) > slop * 3f) {
                                Unit
                            } else if (detailOpen) {
                                // v5.0 outside-tap close: the Canvas
                                // only sees taps the gallery gesture
                                // layer and buttons did not consume,
                                // i.e. taps outside the expanded view
                                Diagnostics.step(context,
                                    "detail_tap outside_close " +
                                        "eff=${detailEff()}")
                                setDetail(false)
                            } else when (controller.phase) {
                                Phase.IDLE -> {
                                    val scale = size.width / 360f
                                    val cardTop = size.height *
                                        Params.CARD_TOP_FRAC
                                    // whole card + ghost cards tappable
                                    val inCard =
                                        downPos.x > size.width / 2f -
                                            132f * scale &&
                                        downPos.x < size.width / 2f +
                                            132f * scale &&
                                        downPos.y > cardTop - 20f * scale &&
                                        downPos.y < cardTop +
                                            (Params.CARD_H + 34f) * scale
                                    if (inCard) {
                                        Diagnostics.step(context, "card_tap")
                                        launchPicker()
                                    }
                                }
                                Phase.POSTER -> {
                                    if (n > 1) {
                                        tapPoster(
                                            if (downPos.x > size.width / 2f)
                                                1 else -1)
                                    } else if (n == 1) {
                                        posterPageTime = Params.POSTER_DUR
                                    }
                                }
                                else -> Unit
                            }
                        }
                        swipeX = 0f; dragVelocity = 0f
                    }
                }
            }
        ) {
            @Suppress("UNUSED_EXPRESSION") frame // redraw each frame
            val scale = size.width / 360f
            val cx = size.width / 2f
            val dt = frameDt.coerceIn(0.004f, 0.05f)



            // particle target = deformed mouth tip of the shared
            // anchored geometry (same center/top as button + morph)
            val geo = DynamicBar.geometry(bar)
            val mouthCx = geo.cx * scale
            // v5.3: light/beam/particles share the morph tip
            // exactly (was 0.6*depth + 6*intake below it, so the
            // glow hung separated under the protruding tip)
            val mouthY = geo.mouthTipY * scale
            val cardTop = size.height * Params.CARD_TOP_FRAC
            val beamBottomY = cardTop + RenderEngine.CARD_H * scale * 0.72f
            val bottomHalfW = size.width * Params.BEAM_BOTTOM_HALF_W

            // ---- spawn particles shedding ONLY from the dissolve
            // frontier (original route, restored in v3.1): each particle
            // is born on the jagged hot edge with its own photo pixel
            // color, then funnel-accelerates into the bar mouth.
            if (canvasW != size.width.toInt() ||
                canvasH != size.height.toInt()) {
                canvasW = size.width.toInt()
                canvasH = size.height.toInt()
            }
            val dragOff = homeOffset
            // v4.0: idle stack transforms interpolate from the
            // fractional page position (continuous swipe); the
            // absorption run keeps the fixed cover stack + stagger.
            val placements = if (lib != null && hasSelection) {
                if (phase == Phase.RUNNING || phase == Phase.SAVED) {
                    placements(lib, coverIndex)
                } else if (lib.cards.size > 1) {
                    placementsFrac(lib, homePage)
                } else {
                    placements(lib, coverIndex).map { pl ->
                        pl.copy(
                            dx = pl.dx + dragOff,
                            dy = pl.dy + kotlin.math.abs(dragOff) * 0.045f,
                            rot = pl.rot + dragOff * 0.028f)
                    }
                }
            } else emptyList()
            // late-dissolve stack response: slight rise + tilt <=5deg,
            // card itself never deforms/stretches (frame-table verified)
            val lift = dissolve * dissolve * 14f * scale
            val tilt = dissolve * 4f
            val shrink = 1f - response * 0.02f - dissolve * 0.03f
            try {
            // v6.2 multi-photo particle tuning (user: 优化一下
            // 首页如果 3 张或 3 张以上的图片的粒子效果).
            // 1-2 photos: every factor below is exactly 1 / the
            // v6.1 defaults, so their look cannot regress.
            val nCards = lib?.cards?.size ?: 0
            val multi = nCards >= 3
            particles.configureMulti(nCards)
            if (lib != null && phase == Phase.RUNNING && !controller.paused) {
                if (dissolve > 0.001f) {
                    val w = RenderEngine.CARD_W * scale
                    val h = RenderEngine.CARD_H * scale
                    // ghost sources: photos past the 4 placed
                    // cards shed particles from behind the stack
                    // (no fake card drawn), so all 12 selected
                    // colours reach the funnel and the ring
                    val ghostCount = if (multi)
                        (nCards - placements.size).coerceIn(0, 8) else 0
                    // budget normalisation: total spawn weight
                    // grows sub-linearly with photo count instead
                    // of linearly per card (2-photo total = 1.18)
                    val budgetScale = if (!multi) 1f else {
                        val target = when {
                            nCards >= 7 -> 1.74f
                            nCards >= 5 -> 1.66f
                            nCards == 4 -> 1.55f
                            else -> 1.42f
                        }
                        var sumW = ghostCount * Params.MULTI_GHOST_WEIGHT
                        for (pl in placements) sumW +=
                            if (pl.front) Params.SPAWN_PROB_FRONT
                            else Params.SPAWN_PROB_SIDE
                        if (sumW > 0.001f) target / sumW else 1f
                    }
                    val coreMul = if (multi) Params.MULTI_CORE_MUL else 1f
                    val dustMul = if (multi) Params.MULTI_DUST_MUL else 1f
                    placements.forEachIndexed { idx, pl ->
                        val dCard = RenderEngine.cardDissolve(dissolve, pl.delay)
                        val prev = prevDissolve[idx]
                        if (dCard > prev) {
                            val delta = dCard - prev
                            val prob = if (pl.front) Params.SPAWN_PROB_FRONT else Params.SPAWN_PROB_SIDE
                            // v5.6 particle column reined in
                            // (user: 太夸张了，适当收敛): spawn
                            // base halfway back toward v5.4;
                            // v6.2 shares it across cards (above)
                            val count = (delta * 3400f * prob / 0.42f *
                                budgetScale * particles.quality)
                                .toInt().coerceIn(0,
                                    ((if (multi) 420 else 560) *
                                        particles.quality + 60)
                                        .toInt())
                            val centerX = cx + pl.dx * scale
                            val centerY = cardTop + pl.dy * scale + h / 2f - lift
                            val rad = Math.toRadians((pl.rot + tilt).toDouble())
                            val cosR = cos(rad).toFloat(); val sinR = sin(rad).toFloat()
                            // per-card stream layer: front owns the
                            // centre lane + near depth band, side
                            // cards keep to their own side lane,
                            // dimmer/smaller/slower behind it
                            val laneBias = if (!multi || pl.front) 0f
                                else if (pl.dx < 0f) -Params.MULTI_LANE_BIAS
                                else Params.MULTI_LANE_BIAS
                            val laneSpread = if (multi)
                                Params.MULTI_LANE_SPREAD else 1f
                            val depthBase = when {
                                !multi -> 0f
                                pl.front -> 0.45f
                                else -> 0.15f
                            }
                            val depthSpan = when {
                                !multi -> 1f
                                pl.front -> 0.55f
                                else -> 0.60f
                            }
                            val dim = if (multi && !pl.front) 0.90f else 1f
                            val sizeScale = if (multi && !pl.front) 0.92f else 1f
                            val lifeScale = if (multi && !pl.front) 1.08f else 1f
                            repeat(count) {
                                val u = rnd.nextFloat()
                                // born on the frontier edge, tiny jitter into the card
                                val v = (RenderEngine.frontier(u, dCard, pl.dx)
                                    - rnd.nextFloat() * 0.065f).coerceIn(0f, 1f)
                                // born on the deformed frontier surface
                                val eff = deform * (0.35f + 0.65f * dCard)
                                val lx = (u - 0.5f) * w * shrink *
                                    RenderEngine.deformWidthFactor(v, eff) +
                                    RenderEngine.deformShift(pl.dx, v, eff, scale)
                                val ly = (v - 0.5f) * h * shrink -
                                    RenderEngine.deformPull(v, eff, scale)
                                particles.spawnCardPixel(
                                    centerX + lx * cosR - ly * sinR,
                                    centerY + lx * sinR + ly * cosR,
                                    pl.card.colorAt(u, v),
                                    (2.0f + rnd.nextFloat() * 1.85f) * scale,
                                    laneBias, laneSpread,
                                    depthBase, depthSpan,
                                    dim, sizeScale, lifeScale,
                                    coreMul, dustMul)
                            }
                        }
                        prevDissolve[idx] = dCard
                    }
                    // ghost waves: staggered delays so each extra
                    // photo's colour arrives as its own wave and
                    // the ring interweave keeps evolving; entry
                    // lanes alternate across the wave band, far
                    // depth band, dimmest — atmosphere behind the
                    // placed cards, never a muddy foreground
                    for (gi in 0 until ghostCount) {
                        val card = lib.cards[
                            ((coverIndex + placements.size + gi) % nCards +
                                nCards) % nCards]
                        val delay = (0.10f + 0.045f * gi).coerceAtMost(0.38f)
                        val dCard = RenderEngine.cardDissolve(dissolve, delay)
                        val pIdx = placements.size + gi
                        val prev = prevDissolve[pIdx]
                        if (dCard > prev) {
                            val delta = dCard - prev
                            val count = (delta * 3400f *
                                Params.MULTI_GHOST_WEIGHT / 0.42f *
                                budgetScale * particles.quality)
                                .toInt().coerceIn(0,
                                    (300 * particles.quality + 40)
                                        .toInt())
                            val sideSign = if (gi % 2 == 0) -1f else 1f
                            val gdx = sideSign * (24f + (gi / 2) * 7f)
                            val centerX = cx + gdx * scale
                            val centerY = cardTop + 12f * scale +
                                h / 2f - lift
                            val rad = Math.toRadians(
                                (sideSign * 9f + tilt).toDouble())
                            val cosR = cos(rad).toFloat()
                            val sinR = sin(rad).toFloat()
                            repeat(count) {
                                val u = rnd.nextFloat()
                                val v = (RenderEngine.frontier(u, dCard, gdx)
                                    - rnd.nextFloat() * 0.065f)
                                    .coerceIn(0f, 1f)
                                val eff = deform * (0.35f + 0.65f * dCard)
                                val lx = (u - 0.5f) * w * shrink * 0.92f *
                                    RenderEngine.deformWidthFactor(v, eff) +
                                    RenderEngine.deformShift(gdx, v, eff, scale)
                                val ly = (v - 0.5f) * h * shrink * 0.92f -
                                    RenderEngine.deformPull(v, eff, scale)
                                particles.spawnCardPixel(
                                    centerX + lx * cosR - ly * sinR,
                                    centerY + lx * sinR + ly * cosR,
                                    card.colorAt(u, v),
                                    (2.0f + rnd.nextFloat() * 1.85f) * scale,
                                    sideSign * Params.MULTI_GHOST_LANE,
                                    0.50f, 0f, 0.50f,
                                    0.80f, 0.82f, 1.15f,
                                    coreMul, dustMul)
                            }
                        }
                        prevDissolve[pIdx] = dCard
                    }
                }
                particles.spawnBeamMotes(dt, beamStrength, mouthCx, mouthY,
                    beamBottomY, bottomHalfW, scale,
                    rateScale = if (multi)
                        Params.MULTI_AMBIENT_SCALE else 1f)
            }
            // v5.6 ring charge accumulates through the whole
            // absorption (越来越浓, peak at flash) and only
            // fades once Saved is reached / on cancel-reset
            if (!controller.paused) particles.update(dt, mouthCx, mouthY,
                bar.time, ringFade = phase != Phase.RUNNING,
                // band intake as wide as the deformation swell:
                // particles land spread along the lower edge,
                // never converging into one point
                mouthHalfW = geo.mouthW * scale * 0.46f,
                waveAmpPx = geo.waveAmp * scale,
                wavePhase = geo.wavePhase)
            } catch (t: Throwable) {
                if (stepFlags.add("spawn_error")) CrashGuard.record(context, t)
            }

            // ---- draw order: beam -> speed lines -> cards -> particles
            //      -> light source -> flash -> bar (bar fuses over beam) ----
            // v3.3: every draw stage is fenced — a draw-phase exception
            // (like the countAt bounds crash) must degrade one frame,
            // never exit to the launcher. First failure is recorded.
            fun drawGuard(stage: String, block: () -> Unit) {
                try { block() } catch (t: Throwable) {
                    if (stepFlags.add("draw_error_$stage")) CrashGuard.record(context, t)
                }
            }
            // v4.5 home background first (under beam/cards): flowing
            // pixel gradient from the centred card's colours, 下深
            // 上浅; swiping interpolates palettes by fractional
            // page and drags the flow phase with the finger.
            // Absorption fades it into the black stage naturally.
            drawGuard("home_bg") {
                val bgAlpha = when (phase) {
                    Phase.IDLE -> 1f
                    Phase.RUNNING ->
                        (1f - controller.runTime / 1.15f)
                            .coerceIn(0f, 1f)
                    Phase.CANCELLING -> transF.coerceIn(0f, 1f)
                    Phase.RESETTING ->
                        ((transF - 0.25f) / 0.6f).coerceIn(0f, 1f)
                    else -> 0f // SAVED / WAVE / POSTER: black/paper
                }
                if (bgAlpha > 0.01f) {
                    val neutral =
                        com.muse.mochibar.render.HomeBackground.NEUTRAL
                    var from = neutral; var to = neutral; var frac = 0f
                    if (hasSelection && homePalettes.isNotEmpty()) {
                        val n = homePalettes.size
                        if (n > 1) {
                            val norm = ((homePage % n) + n) % n
                            val base = kotlin.math.floor(norm).toInt()
                            frac = norm - base
                            from = homePalettes[base]
                            to = homePalettes[(base + 1) % n]
                        } else {
                            from = homePalettes[0]; to = from
                        }
                    }
                    // v4.6 pixel surge: flow is seconds (slow
                    // ~5.6s breath inside), page position only
                    // nudges the crest so swiping stirs the wave
                    homeBg.draw(this, from, to, frac,
                        bar.time + homePage * 0.35f +
                            homeOffset * 0.004f, bgAlpha)
                }
            }
            // v5.4 absorption tremor (user: 屏幕轻微颤动，表达
            // 力量感): amplitude follows intake^1.5 and breathes
            // with the mouth rhythm; stops the instant absorption
            // ends or pauses. Background and island stay anchored.
            val shakeAmp = if (phase == Phase.RUNNING &&
                !controller.paused)
                Params.SHAKE_AMP * scale *
                    bar.intake.coerceIn(0f, 1f).let { it * kotlin.math.sqrt(it) } *
                    (0.72f + 0.28f * sin(bar.time * 9.5f))
            else 0f
            val shakeX = shakeAmp * (sin(bar.time * 43f) * 0.62f +
                sin(bar.time * 29f + 1.7f) * 0.38f)
            val shakeY = shakeAmp * (sin(bar.time * 37f + 0.6f) * 0.58f +
                sin(bar.time * 53f) * 0.42f) * 0.8f
            drawContext.canvas.save()
            if (shakeAmp > 0.01f)
                drawContext.canvas.translate(shakeX, shakeY)
            drawGuard("beam") {
                RenderEngine.drawBeam(this, mouthCx, mouthY, beamBottomY, bottomHalfW,
                    beamForm, beamStrength, bar.time, scale)
                DynamicBar.drawSpeedLines(this, mouthCx, mouthY, beamStrength, bar.time)
            }
            val posterCard = lib?.cards?.getOrNull(
                if (lib.cards.isEmpty()) 0
                else ((posterIndex % lib.cards.size) + lib.cards.size) %
                    lib.cards.size)
            if (phase == Phase.IDLE && !hasSelection)
                drawGuard("blank_card") {
                    RenderEngine.drawBlankCard(this, cx, cardTop, scale,
                        bar.time, picking, dragOff,
                        gravity.x * gravity.amount,
                        gravity.y * gravity.amount)
                }
            if (lib != null && hasSelection &&
                phase != Phase.WAVE && phase != Phase.POSTER)
                drawGuard("cards") {
                    for (pl in placements) {
                        val dCard = when (phase) {
                            Phase.RUNNING, Phase.SAVED ->
                                RenderEngine.cardDissolve(dissolve, pl.delay)
                            Phase.CANCELLING -> dissolve
                            else -> 0f
                        }
                        RenderEngine.drawCard(this, pl, cx, cardTop, scale,
                            dCard, cardAlpha, lift, tilt, shrink,
                            beamStrength * response, bar.time, deform,
                            gravity.x * gravity.amount,
                            gravity.y * gravity.amount)
                    }
                }
            // poster / wave reveal (island morph + mochi button draw
            // above afterwards, so the island is never bent by it)
            if (posterCard != null) when {
                phase == Phase.POSTER -> drawGuard("poster") {
                    // v4.0 poster pager: current page follows the
                    // finger, the neighbour slides in from the side,
                    // release springs to the target page. Settled
                    // pages draw from the pre-rendered bitmap cache.
                    val tileP = (posterPageTime / Params.POSTER_DUR)
                        .coerceIn(0f, 1f)
                    val nCards = lib?.cards?.size ?: 1
                    val frac = posterPage -
                        kotlin.math.floor(posterPage)
                    if (lib != null &&
                        kotlin.math.abs(posterPage -
                            kotlin.math.round(posterPage)) > 0.002f) {
                        // v4.1 fractional paging: floor page and its
                        // neighbour translate together; rubber-band
                        // overshoot past the ends shows paper/dark
                        val base = kotlin.math.floor(posterPage).toInt()
                        for (idx in intArrayOf(base, base + 1)) {
                            if (idx !in 0 until nCards) continue
                            translate(left = (idx - posterPage) *
                                size.width) {
                                // v6.4: while its pixel art is
                                // being carried to the shelf,
                                // the page keeps only paper +
                                // original + transition
                                val carried = favDragBitmap != null &&
                                    favDragIndex == idx
                                if (carried) {
                                    RenderEngine.drawPoster(this,
                                        lib.cards[idx], idx, 1f, 1f,
                                        scale, layer = 1)
                                } else {
                                    RenderEngine.drawPosterPage(this,
                                        lib.cards[idx], idx, scale, 1f,
                                        gravity.x * gravity.amount,
                                        gravity.y * gravity.amount)
                                    // pillars ride with their page
                                    // (v6.7: frozen under history)
                                    if (panelKind != 1)
                                    RenderEngine.drawPillars(this,
                                        lib.cards[idx], idx, scale,
                                        bar.time, 1f,
                                        gravity.x * gravity.amount,
                                        gravity.y * gravity.amount)
                                }
                            }
                        }
                    } else if (tileP >= 1f) {
                        val carried = favDragBitmap != null &&
                            favDragIndex == posterIndex
                        if (carried) {
                            RenderEngine.drawPoster(this, posterCard,
                                posterIndex, 1f, 1f, scale, layer = 1)
                        } else {
                            RenderEngine.drawPosterPage(this, posterCard,
                                posterIndex, scale, 1f,
                                gravity.x * gravity.amount,
                                gravity.y * gravity.amount)
                            if (panelKind != 1)
                            RenderEngine.drawPillars(this, posterCard,
                                posterIndex, scale, bar.time, 1f,
                                gravity.x * gravity.amount,
                                gravity.y * gravity.amount)
                        }
                    } else {
                        RenderEngine.drawPoster(this, posterCard,
                            posterIndex, tileP, 1f, scale,
                            gravity.x * gravity.amount,
                            gravity.y * gravity.amount)
                    }
                }
                phase == Phase.WAVE -> drawGuard("wave") {
                    // v4.2: ripples emanate from the top mochi
                    // button over the already-generated poster —
                    // complete poster (original + pixel mosaic)
                    // under the water from the first frame, no
                    // black base, no assembly/fade-in beneath.
                    RenderEngine.drawWaveReveal(this, geo.cx * scale,
                        geo.visualCenterY * scale, transF, scale,
                        bar.time, posterCard, 0) { sc, s ->
                        RenderEngine.drawPoster(sc, posterCard,
                            posterIndex, 1f, 1f, s)
                    }
                }
                phase == Phase.SAVED -> drawGuard("wave_prewarm") {
                    // render the wave's poster bitmap during the
                    // Saved hold (cover card = wave poster) so
                    // the droplet frame has no 760-tile hitch
                    val cover = lib?.cards?.getOrNull(
                        if (lib.cards.isEmpty()) 0
                        else ((coverIndex % lib.cards.size) +
                            lib.cards.size) % lib.cards.size)
                    if (cover != null) {
                        RenderEngine.prewarmWavePoster(
                            this, cover, scale) { sc, s ->
                            RenderEngine.drawPoster(sc, cover,
                                coverIndex, 1f, 1f, s)
                        }
                    }
                }
                phase == Phase.RESETTING && controller.posterFade ->
                    drawGuard("poster_fade") {
                        RenderEngine.drawPoster(this, posterCard,
                            posterIndex, 1f,
                            (1f - transF * 1.6f).coerceIn(0f, 1f), scale)
                    }
                else -> Unit
            }
            if (phase != Phase.POSTER) {
                drawGuard("particles") { particles.draw(this) }
                drawGuard("light") {
                    // gather is the lightPoint envelope (fades to 0
                    // after absorption); no floor keeping it alive
                    RenderEngine.drawLightSource(this, mouthCx, mouthY,
                        gather, beamForm,
                        beamStrength.coerceAtLeast(gather), bar.time, scale)
                }
            }
            if (running) try {
                RenderEngine.drawFlash(this, mouthCx, mouthY, Timeline.flashAlpha(t))
            } catch (t: Throwable) { /* completion flash must never kill the app */ }
            drawContext.canvas.restore()
            // v5.3 top-bar glass gradient under the island,
            // over the content: no hard edge below the top bar;
            // gentler over the poster photo
            // v6.7: no top-glass gradient pass under the
            // full-screen history page
            if (panelKind != 1) drawGuard("top_glass") {
                DynamicBar.drawTopGlassGradient(this, bar, scale,
                    if (phase == Phase.POSTER) 0.72f else 1f)
            }
            // v5.5: swallowed particles feed the island
            // button's light ring (flux level + photo colour)
            try { DynamicBar.drawMorph(this, bar, scale,
                particles.ringLevel, particles.ringColor,
                particles.ringPalette())
            } catch (t: Throwable) { /* bar stays */ }
        }


        // ---- top bar: mochi liquid-glass button (v5.1, back to mochi) ----
        // The button supplies glass material + press interaction; the
        // Canvas morph layer underneath supplies the liquid island
        // deformation (sagging bottom edge + gooey mouth) protruding
        // below the capsule, fused as one shape. Null mochi backdrop:
        // never self-sampling (photos-app crash lesson).
        @Suppress("UNUSED_EXPRESSION") frame // follow bar geometry per frame
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val unit = maxWidth / 360f
            val g = DynamicBar.geometry(bar)
            Box {
                LiquidGlassButton(
 backdrop = contentBackdrop,
                    onClick = {
                        scope.launch {
                            pressAnim.animateTo(0.94f, spring(stiffness = Spring.StiffnessHigh))
                            pressAnim.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium))
                        }
                        when (controller.phase) {
                            // v6.3 tap island opens 收藏夹 shelf
                            Phase.IDLE, Phase.POSTER ->
                                setDetail(true, kind = 1)
                            Phase.RUNNING -> controller.togglePause()
                            else -> Unit
                        }
                    },
                    
                    // v4.2: corner radius morphs with the geometry
                    // (capsule -> content-sized rounded rectangle
                    // for the detail panel, never an oval)
                    cornerRadius = (g.cornerR * unit.value).dp,
                    // v6.7 per-corner shape lands on the device
                    // screen corners; lite glass + deeper tint
                    // while the history spring travels/full
                    shape = RoundedCornerShape(
                        topStart = (g.cornerTL * unit.value).dp,
                        topEnd = (g.cornerTR * unit.value).dp,
                        bottomEnd = (g.cornerBR * unit.value).dp,
                        bottomStart = (g.cornerBL * unit.value).dp),
                    lite = panelKind == 1 && panelMoving(),
                    // favourites shelf: lighter tint so the
                    // Kyant refraction is the background itself
                    tintAlpha = if (detailKind == 1 &&
                        detailEff() > 0.02f) 0.14f
                    else 0.30f + 0.34f *
                        (if (panelKind == 1)
                            panelEased().coerceIn(0f, 1f) else 0f),
                    // v5.0: while the gallery is expanded the glass
                    // island is material only; clicks belong to the
                    // gesture layer / 历史/分享 buttons above it
                    enabled = !detailOpen,
                    // zero content padding + no follow/grow/press-scale
                    // of its own: the glass capsule must sit exactly on
                    // the Canvas island (same center, same top edge,
                    // same size) through expand/collapse/intake/recoil.
                    // Press feedback comes from geometry pressScale,
                    // which scales both layers together.
                    contentPadding = PaddingValues(0.dp),
                    pressScale = 1f,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(
                            x = ((g.cx - g.w / 2f) * unit.value).dp,
                            y = (g.top * unit.value).dp)
                        .requiredSize(width = (g.w * unit.value).dp,
                            height = (g.h * unit.value).dp),
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        // v5.2 root fix for 展开后没有动画: this
                        // Canvas's draw lambda captures only the
                        // (unchanging) bar object, and the mochi
                        // button above it is skippable with
                        // constant params once fully expanded —
                        // so nothing invalidated the draw and
                        // the gallery froze (pillars, focus
                        // switch) exactly when expansion
                        // finished, while the home page (whose
                        // canvas lambda captures changing
                        // values) kept animating. Reading the
                        // frame state in the draw phase
                        // subscribes this draw to every frame.
                        @Suppress("UNUSED_EXPRESSION") frame
                        try { DynamicBar.drawContent(this, bar) } catch (t: Throwable) { }
                    }
                }
            }
        }


        // ---- island gestures: tap vs long-press (v4.1) ----
        // Transparent layer exactly over the island geometry:
        // tap keeps the old behaviour (info / pause), long-press
        // morph-expands the island into the photo detail panel.
        // While the panel is open a full-screen catcher closes it
        // on outside tap or another long-press.
        // v5.1 click fix (user: 灵动岛展开无法点击，没有动效的
        // 还在): the full-screen catcher is GONE. Pull drags are
        // driven by the Canvas unified gesture (anywhere on the
        // main page) and by this island box; outside-tap close
        // is the Canvas tap, which only fires for taps no
        // overlay consumed. Expanded state keeps exactly three
        // click layers: this island box (gallery strips), the
        // 历史/分享 buttons, and the panel overlay when open.
        // Nothing alpha~0 stays composed over the gallery.
        // v5.1: gesture callbacks read CURRENT state through
        // holders. The old tap detector was keyed on
        // (phase, detailOpen) only, so it captured galleryItems
        // from the moment the island started expanding — usually
        // still empty, because the gallery builds async after
        // detailOpen flips — and every strip tap then hit the
        // isNotEmpty() check and died silently.
        val galleryItemsState = rememberUpdatedState(galleryItems)
        val galleryFocusState = rememberUpdatedState(galleryFocus)
        val detailOpenState = rememberUpdatedState(detailOpen)
        val detailKindState = rememberUpdatedState(detailKind)
        val panelKindState = rememberUpdatedState(panelKind)
        val favItemsState = rememberUpdatedState(favItems)
        val phaseState = rememberUpdatedState(controller.phase)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val unit = maxWidth / 360f
            val g = DynamicBar.geometry(bar)
            Box(
                Modifier.align(Alignment.TopStart)
                    .offset(x = ((g.cx - g.w / 2f) * unit.value).dp,
                        y = (g.top * unit.value).dp)
                    .requiredSize(width = (g.w * unit.value).dp,
                        height = (g.h * unit.value).dp)
                    .pointerInput(Unit) {
                        // v4.6 pull-down/up drives the island morph
                        var active = false
                        detectVerticalDragGestures(
                            onDragStart = {
                                active = pullAllowed()
                                if (active) pullDragStart()
                            },
                            onDragEnd = { if (active) pullDragEnd() },
                            onDragCancel = {
                                if (active) cancelPull()
                            },
                            onVerticalDrag = { change, dragAmount ->
                                if (active) {
                                    change.consume()
                                    val unitPx = (canvasW / 360f)
                                        .coerceAtLeast(1f)
                                    pullDragBy(dragAmount / unitPx)
                                }
                            })
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { tap ->
                                if (detailOpenState.value &&
                                    detailKindState.value == 1) {
                                    // v6.3 shelf: tap a card to view
                                    val gg = DynamicBar.geometry(bar)
                                    val unitPx = size.width / gg.w
                                    val tapX = tap.x / unitPx
                                    val tapY = tap.y / unitPx
                                    val imgTopY = gg.detailTopPad
                                    val imgBottomY = gg.h -
                                        gg.detailStripH
                                    val slots = DynamicBar.favSlots(
                                        favItemsState.value.size, gg.w)
                                    val slot = slots.filter {
                                        tapX >= it.x &&
                                            tapX < it.x + it.w &&
                                            tapY >= imgTopY &&
                                            tapY < imgBottomY
                                    }.minByOrNull { it.stack }
                                    Diagnostics.step(context,
                                        "fav_tap slot=${slot?.itemIndex}")
                                    if (slot != null) {
                                        favView = favItemsState.value
                                            .getOrNull(slot.itemIndex)
                                            ?.file
                                    } else if (tapY >= imgBottomY) {
                                        setDetail(false)
                                    }
                                } else if (detailOpenState.value) {
                                    // v4.4 gallery: tap a side strip
                                    // to trade places with the focus
                                    // card; tap the focus card does
                                    // nothing; tap the strip gaps
                                    // closes. Outside tap (catcher
                                    // below) also closes.
                                    val gg = DynamicBar.geometry(bar)
                                    val unitPx = size.width / gg.w
                                    val tapX = tap.x / unitPx
                                    val tapY = tap.y / unitPx
                                    // v4.7 gallery starts below the
                                    // empty top space inside the view
                                    val imgTopY = gg.detailTopPad
                                    val imgH = imgTopY + gg.h -
                                        gg.detailStripH - imgTopY
                                    Diagnostics.step(context,
                                        "detail_tap island x=$tapX " +
                                            "y=$tapY imgTop=$imgTopY " +
                                            "imgH=$imgH items=" +
                                            "${galleryItemsState.value.size}")
                                    if (tapY >= imgTopY &&
                                        tapY < imgH &&
                                        galleryItemsState.value
                                            .isNotEmpty()) {
                                        val slots = DynamicBar
                                            .gallerySlots(
                                                galleryItemsState
                                                    .value.size,
                                                galleryFocusState
                                                    .value, gg.w)
                                        val slot = slots.firstOrNull {
                                            tapX >= it.x &&
                                                tapX < it.x + it.w
                                        }
                                        if (slot != null &&
                                            slot.offset != 0) {
                                            Diagnostics.step(context,
                                                "detail_tap strip " +
                                                    "off=${slot.offset}")
                                            val target =
                                                kotlin.math.round(
                                                    galleryFocusState
                                                        .value)
                                                    .toFloat() +
                                                    slot.offset
                                            galleryAnimJob?.cancel()
                                            galleryAnimJob = scope.launch {
                                                animate(galleryFocus,
                                                    target, 0f,
                                                    spring(
                                                        dampingRatio =
                                                            Params
                                                            .GALLERY_SPRING_DAMPING,
                                                        stiffness =
                                                            Params
                                                            .GALLERY_SPRING_STIFFNESS)
                                                ) { v, _ ->
                                                    galleryFocus = v
                                                }
                                                // normalise wrap
                                                val n = galleryItemsState
                                                    .value.size
                                                galleryFocus =
                                                    ((target % n) + n) % n
                                            }
                                            val item = galleryItemsState
                                                .value
                                                .getOrNull(slot.itemIndex)
                                            if (item?.card != null) {
                                                if (phaseState.value ==
                                                    Phase.POSTER) {
                                                    posterIndex =
                                                        item.pageIndex
                                                    posterPage =
                                                        item.pageIndex
                                                            .toFloat()
                                                } else {
                                                    coverIndex =
                                                        item.pageIndex
                                                    homePage =
                                                        item.pageIndex
                                                            .toFloat()
                                                }
                                            }
                                        }
                                    } else if (tapY >= imgH) {
                                        Diagnostics.step(context,
                                            "detail_tap strip_close")
                                        // v6.5: in full-screen
                                        // history, reverse back to
                                        // the expanded island only
                                        if (panelKindState.value == 1)
                                            closePanel()
                                        else setDetail(false)
                                    }
                                } else {
                                    scope.launch {
                                        pressAnim.animateTo(0.94f,
                                            spring(stiffness =
                                                Spring.StiffnessHigh))
                                        pressAnim.animateTo(1f,
                                            spring(dampingRatio = 0.55f,
                                                stiffness =
                                                    Spring.StiffnessMedium))
                                    }
                                    when (phaseState.value) {
                                        // v6.3 single tap island =
                                        // 收藏夹 (same morph/spring
                                        // as pull-down gallery)
                                        Phase.IDLE, Phase.POSTER ->
                                            setDetail(true, kind = 1)
                                        Phase.RUNNING ->
                                            controller.togglePause()
                                        else -> Unit
                                    }
                                }
                            },
                            onLongPress = { tap ->
                                if (detailOpenState.value &&
                                    detailKindState.value == 1) {
                                    // long-press a shelf card removes it
                                    val gg = DynamicBar.geometry(bar)
                                    val unitPx = size.width / gg.w
                                    val tapX = tap.x / unitPx
                                    val tapY = tap.y / unitPx
                                    val slot = DynamicBar.favSlots(
                                        favItemsState.value.size, gg.w)
                                        .filter {
                                            tapX >= it.x &&
                                                tapX < it.x + it.w &&
                                                tapY >= gg.detailTopPad &&
                                                tapY < gg.h -
                                                    gg.detailStripH
                                        }.minByOrNull { it.stack }
                                    val item = slot?.let {
                                        favItemsState.value
                                            .getOrNull(it.itemIndex)
                                    }
                                    if (item != null) {
                                        favView2.performHapticFeedback(
                                            android.view
                                                .HapticFeedbackConstants
                                                .LONG_PRESS)
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                com.muse.mochibar.render
                                                    .FavoritesStore
                                                    .remove(context,
                                                        item.file)
                                            }
                                            refreshFavorites()
                                            saveMessage = "已移出收藏夹"
                                        }
                                    }
                                } else if (phaseState.value ==
                                    Phase.POSTER ||
                                    phaseState.value == Phase.IDLE) {
                                    // long-press island = gallery;
                                    // in full-screen history it
                                    // reverses to the expanded
                                    // island instead of closing all
                                    if (panelKindState.value == 1)
                                        closePanel()
                                    else if (detailOpenState.value)
                                        setDetail(false)
                                    else setDetail(true, kind = 0)
                                }
                            })
                    }
            )
        }

        // ---- v4.3 island card buttons: 历史 / 分享 ----
        // Below the pixel-art image, inside the expanded card's
        // glass strip; both liquid-glass, equal width. They
        // fade/rise in late like the reference caption, and sit
        // above the outside-tap catcher so taps reach them.
        // v6.7: once history expansion is under way the melted
        // buttons leave composition entirely — two full backdrop
        // passes at alpha~0 were pure frame cost
        if (detailEff() > 0.02f && detailKind == 0 &&
            !(panelKind == 1 &&
                panelEased().coerceIn(0f, 1f) > 0.35f)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val unit = maxWidth / 360f
                val g = DynamicBar.geometry(bar)
                val d = detailEff().coerceIn(0f, 1f)
                // v6.5: buttons melt away as the island grows
                // into the full-screen history (gallery stays)
                val hxFade = if (panelKind == 1)
                    (1f - panelEased().coerceIn(0f, 1f)) else 1f
                val btnA = ((d - 0.62f) / 0.38f).coerceIn(0f, 1f) * hxFade
                // v4.4: gentle staggered rise, barely-there
                // ease-out-back (user: 别那么夸张), 历史 first
                fun pop(delay: Float): Float {
                    val p = ((btnA - delay) / (1f - delay))
                        .coerceIn(0f, 1f)
                    val c = 0.7f; val q = p - 1f
                    return 1f + (c + 1f) * q * q * q + c * q * q
                }
                val popA = pop(0f); val popB = pop(0.22f)
                val stripTop = g.top + g.h - g.detailStripH
                Box {
                    Row(
                        Modifier.align(Alignment.TopStart)
                            .offset(
                                x = ((g.cx - g.w / 2f + 14f) *
                                    unit.value).dp,
                                y = ((stripTop + 11f +
                                    (1f - btnA) * 8f) * unit.value).dp)
                            .requiredSize(
                                width = ((g.w - 28f) * unit.value).dp,
                                height = (44f * unit.value).dp)
                            .graphicsLayer { alpha = btnA },
                        horizontalArrangement =
                            Arrangement.spacedBy(10.dp)
                    ) {
                        LiquidGlassButton(
 backdrop = contentBackdrop,
                            onClick = {
                                // v5.1: no alpha/eff gate — a button
                                // the user can see is a button that
                                // works (the old btnA guard stranded
                                // clicks whenever the morph settled
                                // a hair under 0.98)
                                Diagnostics.step(context,
                                    "detail_tap history eff=" +
                                        "${detailEff()}")
                                openPanel(1)
                                loadHistory()
                            },
                            
                            contentPadding = PaddingValues(0.dp),
                            pressScale = 0.97f,
                            modifier = Modifier.weight(1f).height(44.dp)
                                
                                .offset(y = ((1f - popA) * 5f).dp)
                                .graphicsLayer {
                                    val sc = 0.94f + 0.06f * popA
                                    scaleX = sc; scaleY = sc
                                }
                        ) {
                            BasicText("历史", style = TextStyle(
                                color = Color.White, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold))
                        }
                        LiquidGlassButton(
 backdrop = contentBackdrop,
                            onClick = {
                                Diagnostics.step(context,
                                    "detail_tap share eff=" +
                                        "${detailEff()}")
                                // v4.4: morph-expands into the mochi
                                // share panel (share / save options)
                                openPanel(2)
                            },
                            
                            contentPadding = PaddingValues(0.dp),
                            pressScale = 0.97f,
                            modifier = Modifier.weight(1f).height(44.dp)
                                
                                .offset(y = ((1f - popB) * 5f).dp)
                                .graphicsLayer {
                                    val sc = 0.94f + 0.06f * popB
                                    scaleX = sc; scaleY = sc
                                }
                        ) {
                            BasicText("分享",
                                style = TextStyle(
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold))
                        }
                    }
                }
            }
        }

        // ---- v6.3 shelf strip: 关闭 / 画廊 ----
        if (detailEff() > 0.02f && detailKind == 1) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val unit = maxWidth / 360f
                val g = DynamicBar.geometry(bar)
                val d = detailEff().coerceIn(0f, 1f)
                val btnA = ((d - 0.62f) / 0.38f).coerceIn(0f, 1f)
                val stripTop = g.top + g.h - g.detailStripH
                Row(
                    Modifier.align(Alignment.TopStart)
                        .offset(
                            x = ((g.cx - g.w / 2f + 14f) *
                                unit.value).dp,
                            y = ((stripTop + 11f +
                                (1f - btnA) * 8f) * unit.value).dp)
                        .requiredSize(
                            width = ((g.w - 28f) * unit.value).dp,
                            height = (44f * unit.value).dp)
                        .graphicsLayer { alpha = btnA },
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {
                    LiquidGlassButton(
 backdrop = contentBackdrop,
                        onClick = { setDetail(false) },
                        contentPadding = PaddingValues(0.dp),
                        pressScale = 0.97f,
                        modifier = Modifier.weight(1f).height(44.dp)
                    ) {
                        BasicText("关闭", style = TextStyle(
                            color = Color.White, fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold))
                    }
                    LiquidGlassButton(
 backdrop = contentBackdrop,
                        onClick = { setDetail(true, kind = 0) },
                        contentPadding = PaddingValues(0.dp),
                        pressScale = 0.97f,
                        modifier = Modifier.weight(1f).height(44.dp)
                    ) {
                        BasicText("画廊", style = TextStyle(
                            color = Color.White, fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }

        // ---- v6.4 carried pixel art (long-press lift) ----
        // The whole generated mosaic moves: favDragBitmap is the
        // full-screen transparent pixel layer, translated by the
        // finger delta from its exact origin (so cancel springs
        // it back pixel-perfect) and condensing toward the
        // subject centre as it nears the island shelf. The
        // poster underneath shows only paper + original +
        // transition while it is carried.
        favDragBitmap?.let { bmp ->
            if (!bmp.isRecycled) {
                val unitPx = (canvasW / 360f).coerceAtLeast(1f)
                val lift by animateFloatAsState(
                    if (favDragNear) 0.52f else 1.03f,
                    spring(dampingRatio = 0.72f, stiffness = 300f),
                    label = "favLift")
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val unit = maxWidth / 360f
                    // subject centre as a fraction of the screen,
                    // matching RenderEngine's poster geometry
                    val hUnits = if (canvasH > 0)
                        canvasH / unitPx else 800f
                    val subjCy = (hUnits / 2f +
                        (hUnits / 2f - Params.POSTER_SUBJECT_H) *
                        0.40f + Params.POSTER_SUBJECT_H / 2f) /
                        hUnits
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "拖动收藏像素画",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxSize()
                            .offset(
                                x = ((favDragX - favDragOriginX) /
                                    unitPx * unit.value).dp,
                                y = ((favDragY - favDragOriginY) /
                                    unitPx * unit.value).dp)
                            .graphicsLayer {
                                scaleX = lift
                                scaleY = lift
                                rotationZ = if (favDragNear) 0f else -2f
                                transformOrigin = TransformOrigin(
                                    0.52f, subjCy.coerceIn(0f, 1f))
                            })
                }
            }
        }

        // ---- save (poster state, top-right, clear of island) ----
        // v3.9: icon only, no「保存」text (user request). Download
        // arrow into a tray; while saving the arrow pulses down.
        if (controller.phase == Phase.POSTER && !detailOpen) Box(
            Modifier.align(Alignment.TopEnd)
                .padding(end = 18.dp, top = 62.dp)
        ) {
            Box {
                LiquidGlassButton(
 backdrop = contentBackdrop,
                    onClick = { if (!saving) showSaveChoice = true },
                    
                    contentPadding = PaddingValues(10.dp),
                    pressScale = 0.96f,
                    modifier = Modifier
                ) {
                    Canvas(Modifier.size(20.dp)) {
                        val w = size.width; val h = size.height
                        val stroke = 2.1.dp.toPx()
                        val col = Color.White.copy(
                            alpha = if (saving) 0.55f else 0.95f)
                        val cap = androidx.compose.ui.graphics.StrokeCap.Round
                        // arrow shaft + head
                        drawLine(col, Offset(w * 0.5f, h * 0.10f),
                            Offset(w * 0.5f, h * 0.58f), stroke, cap)
                        drawLine(col, Offset(w * 0.30f, h * 0.40f),
                            Offset(w * 0.5f, h * 0.62f), stroke, cap)
                        drawLine(col, Offset(w * 0.70f, h * 0.40f),
                            Offset(w * 0.5f, h * 0.62f), stroke, cap)
                        // tray
                        drawLine(col, Offset(w * 0.16f, h * 0.72f),
                            Offset(w * 0.16f, h * 0.88f), stroke, cap)
                        drawLine(col, Offset(w * 0.16f, h * 0.88f),
                            Offset(w * 0.84f, h * 0.88f), stroke, cap)
                        drawLine(col, Offset(w * 0.84f, h * 0.88f),
                            Offset(w * 0.84f, h * 0.72f), stroke, cap)
                    }
                }
            }
        }
        if (showSaveChoice) {
            val card = lib?.cards?.getOrNull(
                if (lib.cards.isEmpty()) 0
                else ((posterIndex % lib.cards.size) + lib.cards.size) %
                    lib.cards.size)
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable { showSaveChoice = false },
                contentAlignment = Alignment.Center
            ) {
                LiquidGlassPanel(
                    backdrop = contentBackdrop,
                    modifier = Modifier.fillMaxWidth(0.82f)
                        .clickable { },
                    cornerRadius = 20.dp,
                ) {
                Column(
                    Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    BasicText("保存到相册",
                        style = TextStyle(color = Color.White,
                            fontSize = 16.sp, fontWeight = FontWeight.Bold))
                    Spacer(Modifier.height(16.dp))
                    fun saveOption(label: String, wholePage: Boolean) {
                        showSaveChoice = false
                        if (card == null) {
                            saveMessage = "没有可保存的海报"
                            return
                        }
                        saving = true; saveMessage = null
                        scope.launch {
                            val ok = try {
                                withContext(Dispatchers.IO) {
                                    com.muse.mochibar.render.PosterSaver
                                        .save(context, card, posterIndex,
                                            wholePage)
                                }
                            } catch (t: Throwable) {
                                CrashGuard.record(context, t); false
                            }
                            saving = false
                            saveMessage = if (ok)
                                if (wholePage) "整页已保存到相册"
                                else "像素画已保存到相册"
                            else "保存失败，再试一次"
                            Diagnostics.step(context,
                                "poster_save whole=$wholePage ok=$ok")
                        }
                    }
                    @Composable
                    fun OptionBtn(label: String, whole: Boolean) {
                        LiquidGlassButton(
 backdrop = contentBackdrop,
                            onClick = { saveOption(label, whole) },
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            BasicText(label, style = TextStyle(
                                color = Color.White, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold))
                        }
                    }
                    OptionBtn("保存像素画", false)
                    Spacer(Modifier.height(10.dp))
                    OptionBtn("保存整页（原画＋像素画）", true)
                    Spacer(Modifier.height(12.dp))
                    LiquidGlassButton(
                        backdrop = contentBackdrop,
                        onClick = { showSaveChoice = false },
                        contentPadding = PaddingValues(
                            horizontal = 22.dp, vertical = 9.dp),
                        pressScale = 0.97f,
                    ) {
                        BasicText("取消",
                            style = TextStyle(
                                color = Color(0xFFDDDDDD),
                                fontSize = 13.sp))
                    }
                }
                }
            }
        }

        // ---- v4.4 morph panels (v4.9 liquid glass) （历史 / 分享 buttons) ----
        // The button liquid-glass morph-expands into its page:
        // scale/alpha/corner-radius spring from the button's own
        // position (transform origin over 历史 left / 分享 right),
        // restrained elasticity matching the toned-down Q弹.
        // Pages are mochi glass, original material, hairline
        // rim, poster showing through, text readable. Closing
        // morphs back into the button. Real functions throughout.
        // v6.5 history one-take: no separate panel morphs in.
        // The expanded island itself (geometry driven by
        // bar.historyExpand) grows to full screen with the
        // gallery as the unchanged subject; only the title and
        // the history grid fade in — title in the grown top pad,
        // grid in the grown strip below the gallery, on a Kyant
        // liquid-glass surface sampling the content canvas.
        // Closing reverses panelProgress and the island shrinks back
        // into the expanded gallery exactly as it came.
        if (panelProgress > 0.002f && panelKind == 1) {
            val hx = panelEased().coerceIn(0f, 1f)
            // v6.6: grid composes late (its backdrop surface is
            // the expensive part) so the expansion itself is
            // never stalled by it; it fades in as it lands
            val gridA = ((hx - 0.62f) / 0.38f).coerceIn(0f, 1f)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val unit = maxWidth / 360f
                val g = DynamicBar.geometry(bar)
                val stripTop = g.top + g.h - g.detailStripH
                // v6.6 shared-element title (user: 把历史两个字
                // 平移到位，历史两个字稍微放大一点): 「历史」
                // translates from the 历史 button's centre to the
                // title spot while growing 14 -> 24sp, riding the
                // same eased progress as the island expansion;
                // closing carries it back into the button.
                val titleCx = histTitleStartX +
                    (18f + 26f - histTitleStartX) * hx
                val titleCy = histTitleStartY +
                    (44f + 20f - histTitleStartY) * hx
                BasicText("历史", style = TextStyle(
                    color = Color.White,
                    fontSize = (14f + 10f * hx).sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center),
                    modifier = Modifier.align(Alignment.TopStart)
                        .offset(
                            x = ((titleCx - 45f) * unit.value).dp,
                            y = ((titleCy - 20f) * unit.value).dp)
                        .requiredSize(
                            width = (90f * unit.value).dp,
                            height = (40f * unit.value).dp))
                // 关闭 as a liquid-glass capsule (user: 关闭两个
                // 字加上液态玻璃), fading in as expansion lands
                val closeA = ((hx - 0.35f) / 0.65f)
                    .coerceIn(0f, 1f)
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .padding(end = 18.dp, top = 48.dp)
                        .graphicsLayer { alpha = closeA }
                ) {
                    LiquidGlassButton(
                        backdrop = contentBackdrop,
                        onClick = { closePanel() },
                        lite = panelMoving(),
                        enabled = hx > 0.5f,
                        contentPadding = PaddingValues(
                            horizontal = 20.dp, vertical = 9.dp),
                        pressScale = 0.97f,
                    ) {
                        BasicText("关闭", style = TextStyle(
                            color = Color.White, fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold))
                    }
                }
                // v6.6 gradient-blur band above the preview box
                // (user: 下方的预览框上方也加上渐变模糊): layered
                // vertical gradient dissolving the gallery bottom
                // into the history surface, no hard edge
                if (hx > 0.62f) Box(
                    Modifier.align(Alignment.TopStart)
                        .offset(x = 0.dp,
                            y = ((stripTop - 46f) * unit.value).dp)
                        .requiredSize(
                            width = (360f * unit.value).dp,
                            height = (64f * unit.value).dp)
                        .background(Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                Color(0xFF0A0A0E).copy(
                                    alpha = 0.38f * gridA),
                                Color(0xFF0A0A0E).copy(
                                    alpha = 0.72f * gridA),
                                Color.Transparent))))
                // history grid on liquid glass, in the strip
                // region the gallery handed over as it grew;
                // composed only once expansion is under way
                // v6.7: grid reserves a bottom lane for the
                // 再来一次 capsule + safe area, so the button
                // never presses over the grid or clips at the
                // edge (user screenshot); lite glass in motion
                if (hx > 0.62f) LiquidGlassPanel(
                    backdrop = contentBackdrop,
                    cornerRadius = 28.dp,
                    lite = panelMoving(),
                    modifier = Modifier.align(Alignment.TopStart)
                        .offset(x = (14f * unit.value).dp,
                            y = ((stripTop + 10f) * unit.value).dp)
                        .requiredSize(
                            width = ((g.w - 28f) * unit.value).dp,
                            height = ((g.detailStripH - 10f -
                                (96f + safeBottomUnits))
                                .coerceAtLeast(120f)
                                * unit.value).dp)
                        .graphicsLayer { alpha = gridA }
                        .clickable { },
                ) {
                    if (historyEntries.isEmpty()) {
                        BasicText(
                            "还没有生成记录\n先选照片生成一张像素海报吧",
                            style = TextStyle(
                                color = Color(0xFFC9C9D1),
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center),
                            modifier = Modifier.fillMaxWidth()
                                .align(Alignment.Center)
                                .padding(vertical = 34.dp))
                    } else {
                        Column(
                            Modifier.fillMaxSize()
                                .padding(start = 16.dp, end = 16.dp,
                                    top = 16.dp, bottom = 24.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            historyEntries.chunked(3).forEach { row ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement =
                                        Arrangement.spacedBy(10.dp)
                                ) {
                                    row.forEach { entry ->
                                        Column(
                                            Modifier.weight(1f)
                                                .clickable {
                                                    historyView = entry
                                                },
                                            horizontalAlignment =
                                                Alignment.CenterHorizontally
                                        ) {
                                            val thumb = historyThumbs[entry.file.absolutePath]
                                            if (thumb != null) {
                                                Image(
                                                    bitmap = thumb
                                                        .asImageBitmap(),
                                                    contentDescription =
                                                        "历史像素海报",
                                                    contentScale =
                                                        ContentScale.Crop,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(104.dp)
                                                        .clip(
                                                            RoundedCornerShape(
                                                                14.dp)))
                                            } else {
                                                Box(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .height(104.dp)
                                                        .clip(
                                                            RoundedCornerShape(
                                                                14.dp))
                                                        .background(
                                                            Color(0xFF2A2A30)))
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            BasicText(
                                                java.text
                                                    .SimpleDateFormat(
                                                        "MM-dd HH:mm",
                                                        java.util.Locale
                                                            .CHINA)
                                                    .format(
                                                        java.util.Date(
                                                            entry.timeMs)),
                                                style = TextStyle(
                                                    color = Color(
                                                        0xFFC9C9D1),
                                                    fontSize = 10.sp))
                                        }
                                    }
                                    repeat(3 - row.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
            }
        }
        if (panelProgress > 0.002f && panelKind == 2) {
            val a = panelEased().coerceIn(0f, 1f)
            val kind = panelKind
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f * a))
                    .clickable(enabled = a > 0.5f) { closePanel() }
                    .padding(horizontal = 18.dp)
                    // v4.5: follows the gallery down; v4.6 borrows
                    // bottom slack like the gallery (bottom button
                    // block compressed), clear of the button itself
                    .padding(top = 128.dp, bottom = 72.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                LiquidGlassPanel(
                    backdrop = contentBackdrop,
                    modifier = Modifier.fillMaxWidth()
                        .graphicsLayer {
                            alpha = a
                            scaleX = 0.55f + 0.45f * a
                            scaleY = 0.30f + 0.70f * a
                            transformOrigin = TransformOrigin(0.74f, 0f)
                        }
                        .clickable { },
                    cornerRadius = (46f - 18f * a).dp,
                ) {
                Column(Modifier.padding(18.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicText(if (kind == 1) "历史" else "分享",
                            style = TextStyle(color = Color.White,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold))
                        LiquidGlassButton(
                            backdrop = contentBackdrop,
                            onClick = { closePanel() },
                            contentPadding = PaddingValues(
                                horizontal = 18.dp, vertical = 8.dp),
                            pressScale = 0.97f,
                        ) {
                            BasicText("关闭",
                                style = TextStyle(
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight =
                                        FontWeight.SemiBold))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (kind == 1) {
                        if (historyEntries.isEmpty()) {
                            BasicText(
                                "还没有生成记录\n先选照片生成一张像素海报吧",
                                style = TextStyle(
                                    color = Color(0xFFC9C9D1),
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center),
                                modifier = Modifier.fillMaxWidth()
                                    .padding(vertical = 34.dp))
                        } else {
                            Column(
                                Modifier.height(460.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                historyEntries.chunked(3)
                                    .forEach { row ->
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement =
                                            Arrangement.spacedBy(10.dp)
                                    ) {
                                        row.forEach { entry ->
                                            Column(
                                                Modifier.weight(1f)
                                                    .clickable {
                                                        historyView = entry
                                                    },
                                                horizontalAlignment =
                                                    Alignment
                                                        .CenterHorizontally
                                            ) {
                                                val thumb =
                                                    historyThumbs[entry.file.absolutePath]
                                                if (thumb != null) {
                                                    Image(
                                                        bitmap = thumb
                                                            .asImageBitmap(),
                                                        contentDescription =
                                                            "历史像素海报",
                                                        contentScale =
                                                            ContentScale.Crop,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(104.dp)
                                                            .clip(
                                                                RoundedCornerShape(
                                                                    14.dp)))
                                                } else {
                                                    Box(
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .height(104.dp)
                                                            .clip(
                                                                RoundedCornerShape(
                                                                    14.dp))
                                                            .background(
                                                                Color(
                                                                    0xFF2A2A30)))
                                                }
                                                Spacer(Modifier.height(4.dp))
                                                BasicText(
                                                    java.text
                                                        .SimpleDateFormat(
                                                            "MM-dd HH:mm",
                                                            java.util.Locale
                                                                .CHINA)
                                                        .format(
                                                            java.util.Date(
                                                                entry.timeMs)),
                                                    style = TextStyle(
                                                        color = Color(
                                                            0xFFC9C9D1),
                                                        fontSize = 10.sp))
                                            }
                                        }
                                        repeat(3 - row.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                    Spacer(Modifier.height(12.dp))
                                }
                            }
                        }
                    } else {
                        // share page: preview + real options
                        val item = focusedGalleryItem()
                        val preview = item?.bitmap
                        if (preview != null && !preview.isRecycled) {
                            Image(
                                bitmap = preview.asImageBitmap(),
                                contentDescription = "当前像素画",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth()
                                    .height(190.dp)
                                    .clip(RoundedCornerShape(18.dp)))
                            Spacer(Modifier.height(14.dp))
                        }
                        fun feedback(msg: String) {
                            saveMessage = msg
                            if (controller.phase != Phase.POSTER) {
                                pickMessage = msg
                            }
                        }
                        Box {
                            Column(
                                verticalArrangement =
                                    Arrangement.spacedBy(10.dp)) {
                                LiquidGlassButton(
 backdrop = contentBackdrop,
                                    onClick = {
                                        Diagnostics.step(context,
                                    "detail_tap panel_share")
                                if (sharing) return@LiquidGlassButton
                                        if (item == null || item.blank) {
                                            feedback("先添加照片再分享")
                                            return@LiquidGlassButton
                                        }
                                        sharing = true
                                        scope.launch {
                                            val ok = try {
                                                val file = when {
                                                    item.card != null ->
                                                        withContext(
                                                            Dispatchers.IO) {
                                                            com.muse.mochibar
                                                                .render
                                                                .PosterSaver
                                                                .shareFile(
                                                                    context,
                                                                    item.card,
                                                                    item.pageIndex)
                                                        }
                                                    item.historyFile !=
                                                        null ->
                                                        item.historyFile
                                                    else -> null
                                                }
                                                file != null && com.muse
                                                    .mochibar.render
                                                    .PosterSaver
                                                    .launchShare(
                                                        context, file)
                                            } catch (t: Throwable) {
                                                CrashGuard.record(
                                                    context, t)
                                                false
                                            }
                                            sharing = false
                                            if (ok) closePanel()
                                            else feedback(
                                                "分享没能打开，再试一次")
                                            Diagnostics.step(context,
                                                "poster_share ok=$ok")
                                        }
                                    },
                                    
                                    contentPadding = PaddingValues(0.dp),
                                    pressScale = 0.97f,
                                    modifier = Modifier.fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    BasicText(
                                        if (sharing) "准备中…"
                                        else "分享像素画",
                                        style = TextStyle(
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight =
                                                FontWeight.SemiBold))
                                }
                                LiquidGlassButton(
 backdrop = contentBackdrop,
                                    onClick = {
                                        if (item == null || item.blank) {
                                            feedback("没有可保存的像素画")
                                            return@LiquidGlassButton
                                        }
                                        scope.launch {
                                            val ok = try {
                                                withContext(
                                                    Dispatchers.IO) {
                                                    when {
                                                        item.card != null ->
                                                            com.muse.mochibar
                                                                .render
                                                                .PosterSaver
                                                                .save(context,
                                                                    item.card,
                                                                    item.pageIndex,
                                                                    false)
                                                        item.bitmap !=
                                                            null ->
                                                            com.muse.mochibar
                                                                .render
                                                                .PosterSaver
                                                                .saveBitmap(
                                                                    context,
                                                                    item.bitmap)
                                                        else -> false
                                                    }
                                                }
                                            } catch (t: Throwable) {
                                                CrashGuard.record(
                                                    context, t)
                                                false
                                            }
                                            feedback(if (ok)
                                                "像素画已保存到相册"
                                                else "保存失败，再试一次")
                                            if (ok) closePanel()
                                        }
                                    },
                                    
                                    contentPadding = PaddingValues(0.dp),
                                    pressScale = 0.97f,
                                    modifier = Modifier.fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    BasicText("保存像素画",
                                        style = TextStyle(
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight =
                                                FontWeight.SemiBold))
                                }
                                if (item?.card != null) {
                                    LiquidGlassButton(
 backdrop = contentBackdrop,
                                        onClick = {
                                            scope.launch {
                                                val ok = try {
                                                    withContext(
                                                        Dispatchers.IO) {
                                                        com.muse.mochibar
                                                            .render
                                                            .PosterSaver
                                                            .save(context,
                                                                item.card,
                                                                item.pageIndex,
                                                                true)
                                                    }
                                                } catch (t: Throwable) {
                                                    CrashGuard.record(
                                                        context, t)
                                                    false
                                                }
                                                feedback(if (ok)
                                                    "整页已保存到相册"
                                                    else
                                                    "保存失败，再试一次")
                                                if (ok) closePanel()
                                            }
                                        },
                                        
                                        contentPadding =
                                            PaddingValues(0.dp),
                                        pressScale = 0.97f,
                                        modifier = Modifier.fillMaxWidth()
                                            .height(48.dp)
                                    ) {
                                        BasicText("保存整页（原画＋像素画）",
                                            style = TextStyle(
                                                color = Color.White,
                                                fontSize = 14.sp,
                                                fontWeight =
                                                    FontWeight.SemiBold))
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }
        // history poster viewer: back to that generated poster
        historyView?.let { entry ->
            val bmp = remember(entry.file) {
                try {
                    android.graphics.BitmapFactory
                        .decodeFile(entry.file.absolutePath)
                } catch (t: Throwable) { null }
            }
            Box(
                Modifier.fillMaxSize()
                    .background(Color(0xFFF7F2E9))
                    .clickable { historyView = null },
                contentAlignment = Alignment.Center
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "历史像素海报",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                            .padding(vertical = 54.dp))
                }
                Box(Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 26.dp)) {
                    LiquidGlassButton(
                        backdrop = contentBackdrop,
                        onClick = { historyView = null },
                        contentPadding = PaddingValues(
                            horizontal = 20.dp, vertical = 9.dp),
                        pressScale = 0.97f,
                    ) {
                        BasicText(
                            java.text.SimpleDateFormat(
                                "yyyy-MM-dd HH:mm",
                                java.util.Locale.CHINA)
                                .format(java.util.Date(
                                    entry.timeMs)) +
                                " · 点任意处返回",
                            style = TextStyle(
                                color = Color.White,
                                fontSize = 12.sp))
                    }
                }
            }
        }

        // v6.3 favourite viewer: tap a shelf card to look closer
        favView?.let { file ->
            val bmp = remember(file) {
                try {
                    android.graphics.BitmapFactory
                        .decodeFile(file.absolutePath)
                } catch (t: Throwable) { null }
            }
            Box(
                Modifier.fillMaxSize()
                    .background(Color(0xFFF7F2E9))
                    .clickable { favView = null },
                contentAlignment = Alignment.Center
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "收藏像素画",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                            .padding(vertical = 54.dp))
                }
                Box(Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 26.dp)) {
                    LiquidGlassButton(
                        backdrop = contentBackdrop,
                        onClick = { favView = null },
                        contentPadding = PaddingValues(
                            horizontal = 20.dp, vertical = 9.dp),
                        pressScale = 0.97f,
                    ) {
                        BasicText("收藏夹 · 点任意处返回",
                            style = TextStyle(
                                color = Color.White,
                                fontSize = 12.sp))
                    }
                }
            }
        }

        // ---- bottom UI: phase is snapshot state, so this recomposes ----
        Column(
            // v5.1: no drag detector on the bottom column — it
            // made the whole column hit-testable above the Canvas
            // and competed with the button/canvas gestures. Pull
            // drags starting here fall through to the Canvas
            // unified gesture; the button keeps its own tap.
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                // v4.6: bottom block compresses toward the screen
                // bottom, lending its slack to the gallery above.
                // v6.7: in full-screen history the 再来一次
                // capsule sits in its reserved lane above the
                // navigation safe area, fully visible (user
                // screenshot: pressed over the grid, clipped).
                .padding(horizontal = 22.dp)
                .padding(bottom = if (panelKind == 1) 30.dp
                    else 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BasicText(
                when {
                    saveMessage != null &&
                        controller.phase == Phase.POSTER -> saveMessage!!
                    picking -> "正在载入你选的照片…"
                    pickMessage != null -> pickMessage!!
                    controller.phase == Phase.WAVE -> "" // v3.9: button already says it; no duplicate line fighting the poster
                    controller.phase == Phase.POSTER -> ""
                    hasSelection ->
                        "已选 ${bar.total} 张 · 左右滑查看 · 下拉展开画廊"
                    else -> "点击卡片添加照片（可多选，最多 12 张）"
                },
                style = TextStyle(
                    color = if (controller.phase == Phase.POSTER)
                        Color(0xFF8A7F6E) else Color(0xFFC4C4C4),
                    fontSize = 11.sp))
            Spacer(Modifier.height(6.dp))
            if (controller.phase != Phase.POSTER &&
                controller.phase != Phase.WAVE) {
                BasicText(
                    if (hasSelection) lib?.title ?: "${bar.total} new photos"
                    else "添加你的照片",
                    style = TextStyle(color = Color.White, fontSize = 22.sp,
                        fontWeight = FontWeight.Bold))
                Spacer(Modifier.height(10.dp))
            } else {
                Spacer(Modifier.height(12.dp))
            }

            val phase = controller.phase
            val flipped = controller.buttonFlipped
            // Three states exactly like the original; flips at flash (60/64),
            // before Saved. During run the button stays tappable to cancel.
            val btnText = when {
                phase == Phase.WAVE -> "水波纹扩散中…"
                phase == Phase.POSTER -> "再来一次"
                phase == Phase.IDLE && hasSelection -> "开始吸入 · 像素重现"
                phase == Phase.IDLE -> "先添加照片"
                phase == Phase.SAVED -> "Saved · 波浪转场即将开始"
                phase == Phase.RESETTING -> "Backed up. Play again"
                flipped -> "Backed up. Play again"
                controller.paused -> "Paused · tap bar to resume"
                else -> "Backing up"
            }
            val isGrey = (phase == Phase.RUNNING && !flipped) ||
                phase == Phase.WAVE
            // bottom action: mochi liquid-glass button, same
            // glass language as the island (v5.1 back to mochi)
            Box {
                LiquidGlassButton(
 backdrop = contentBackdrop,
                    onClick = {
                        when (controller.phase) {
                            Phase.IDLE -> if (!hasSelection) {
                                launchPicker()
                            } else if (run {
                                    // settle the stack on the nearest
                                    // card before absorption begins
                                    homeAnimJob?.cancel()
                                    val n = lib?.cards?.size ?: 0
                                    if (n > 0) {
                                        coverIndex = ((kotlin.math.round(
                                            homePage).toInt() % n) + n) % n
                                        homePage = coverIndex.toFloat()
                                    }
                                    controller.start()
                                }) {
                                // chain: absorb -> Saved -> water -> mosaic
                                particles.clear(); prevDissolve.fill(0f)
                                scope.launch { expandAnim.snapTo(0f) }
                            }
                            Phase.POSTER -> if (controller.resetFromPoster()) {
                                particles.clear(); prevDissolve.fill(0f)
                                scope.launch { expandAnim.snapTo(0f) }
                            }
                            Phase.WAVE -> Unit // ripples play out
                            Phase.RUNNING -> if (controller.cancel()) {
                                particles.fadeAll() // smooth exit
                            }
                            Phase.SAVED -> controller.skipToWave()
                            else -> Unit // RESETTING/CANCELLING: ignore
                        }
                    },
                    
                    contentPadding = PaddingValues(0.dp),
                    pressScale = 0.97f,
                    lite = panelKind == 1 && panelMoving(),
                    // v6.7: 再来一次 is a centred capsule of
                    // reasonable width, not edge-to-edge
                    modifier = Modifier
                        .fillMaxWidth(
                            if (phase == Phase.POSTER) 0.76f
                            else 0.94f)
                        .height(52.dp)
                ) {
                    BasicText(btnText, style = TextStyle(
                        color = if (isGrey) Color.White.copy(alpha = 0.55f)
                            else Color.White,
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center))
                }
            }
            if (controller.phase != Phase.POSTER) {
                Spacer(Modifier.height(6.dp))
                BasicText("动效演示 · 不会上传或修改你的照片",
                    style = TextStyle(color = Color(0xFF9A9A9A),
                        fontSize = 10.sp))
            }
        }
    }
}

/**
 * v4.0 fractional-page stack: every card's transform interpolates
 * between stack slots by its relative page distance d (0 = front,
 * +1 = next peeking left-front, -1 = previous right-back, matching
 * the settled stack look). A swipe therefore moves the whole stack
 * continuously — front exits, next grows/brightens into place —
 * instead of the v3.6 index flip that read as no animation.
 */
private fun placementsFrac(lib: CardEngine.Library,
                           page: Float): List<CardPlacement> {
    val n = lib.cards.size
    if (n == 0) return emptyList()
    // slot table by integer d: dx, dy, rot, scale, dim
    fun slot(d: Int): FloatArray = when (d) {
        0 -> floatArrayOf(2f, 0f, 0.8f, 1.00f, 0.00f)
        1 -> floatArrayOf(-15f, 3f, -4.5f, 0.97f, 0.12f)
        2 -> floatArrayOf(-38f, 14f, -11f, 0.92f, 0.30f)
        -1 -> floatArrayOf(37f, 9f, 10.5f, 0.94f, 0.22f)
        else -> floatArrayOf(54f, 17f, 14f, 0.88f, 0.45f) // d <= -2
    }
    fun smooth(f: Float): Float {
        val c = f.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }
    // v6.0 two-photo stack: relative distance sits exactly at
    // n/2, where the cyclic wrap flips the other card between
    // the +1 and -1 slots — it teleported from the right edge
    // to the left mid-swipe and read as a sliced, misaligned
    // card (user recording). Two cards instead swap places on
    // one continuous interpolation: front -> back-right,
    // back -> front, draw order swapping at the midpoint.
    // Settled look matches placements() exactly.
    if (n == 2) {
        val base = kotlin.math.floor(page).toInt()
        val f = smooth(page - base)
        val frontIdx = ((base % 2) + 2) % 2
        fun mix(a: Float, b: Float) = a + (b - a) * f
        // front slot / back slot (dx, dy, rot, scale, dim)
        val fr = floatArrayOf(-14f, 0f, -3.5f, 1.00f, 0.00f)
        val bk = floatArrayOf(30f, 8f, 7f, 0.94f, 0.18f)
        val leaving = CardPlacement(
            card = lib.cards[frontIdx],
            dx = mix(fr[0], bk[0]), dy = mix(fr[1], bk[1]),
            rot = mix(fr[2], bk[2]), front = f < 0.5f,
            delay = 0f, scale = mix(fr[3], bk[3]),
            alpha = 1f, dim = mix(fr[4], bk[4]))
        val arriving = CardPlacement(
            card = lib.cards[1 - frontIdx],
            dx = mix(bk[0], fr[0]), dy = mix(bk[1], fr[1]),
            rot = mix(bk[2], fr[2]), front = f >= 0.5f,
            delay = 0.018f, scale = mix(bk[3], fr[3]),
            alpha = 1f, dim = mix(bk[4], fr[4]))
        return if (f < 0.5f) listOf(arriving, leaving)
            else listOf(leaving, arriving)
    }
    val out = ArrayList<CardPlacement>(n)
    for (i in 0 until n) {
        var d = i - page
        // wrap to (-n/2, n/2] so the stack is cyclic
        d -= n * kotlin.math.floor(d / n + 0.5f)
        if (kotlin.math.abs(d) > 2.6f) continue
        val d0 = kotlin.math.floor(d).toInt()
        val f = smooth(d - d0)
        val a = slot(d0.coerceIn(-2, 2))
        val b = slot((d0 + 1).coerceIn(-2, 2))
        fun lerp(k: Int) = a[k] + (b[k] - a[k]) * f
        val ad = kotlin.math.abs(d)
        out += CardPlacement(
            card = lib.cards[i],
            dx = lerp(0), dy = lerp(1), rot = lerp(2),
            front = ad < 0.5f,
            delay = (ad * 0.012f).coerceAtMost(0.030f),
            scale = lerp(3),
            alpha = (1.15f - ad * 0.35f).coerceIn(0.35f, 1f),
            dim = lerp(4))
    }
    // draw back-to-front: farthest first, next above previous
    return out.sortedBy {
        val d = lib.cards.indexOf(it.card) - page
        var dd = d - n * kotlin.math.floor(d / n + 0.5f)
        -kotlin.math.abs(dd) - if (dd < 0f) 0.5f else 0f
    }
}

/** Asymmetric natural stack; slight per-card dissolve stagger.
 *  A 1/2/3-photo selection shows exactly that many cards — never
 *  the same photo duplicated to fake a stack. */
private fun placements(lib: CardEngine.Library, cover: Int): List<CardPlacement> {
    val n = lib.cards.size
    if (n == 0) return emptyList()
    fun cardAt(i: Int) = lib.cards[((cover + i) % n + n) % n]
    if (lib.selected && n < 4) {
        return when (n) {
            1 -> listOf(
                CardPlacement(cardAt(0), 0f, 0f, 0f, true, delay = 0f))
            2 -> listOf(
                CardPlacement(cardAt(1), 30f, 8f, 7f, false, delay = 0.018f),
                CardPlacement(cardAt(0), -14f, 0f, -3.5f, true, delay = 0f))
            else -> listOf(
                // v6.2: wider dissolve stagger for 3+ photos —
                // front sheds first, sides follow in waves, all
                // still finish together (cardDissolve normalises)
                CardPlacement(cardAt(2), -36f, 12f, -10f, false, delay = 0.070f),
                CardPlacement(cardAt(1), 35f, 8f, 9.5f, false, delay = 0.035f),
                CardPlacement(cardAt(0), 0f, 0f, 0.5f, true, delay = 0f))
        }
    }
    return listOf(
        CardPlacement(cardAt(2), -38f, 14f, -11f, false, delay = 0.090f),
        CardPlacement(cardAt(3), 37f, 9f, 10.5f, false, delay = 0.055f),
        CardPlacement(cardAt(1), -15f, 3f, -4.5f, false, delay = 0.025f),
        CardPlacement(cardAt(0), 2f, 0f, 0.8f, true, delay = 0f)
    )
}

/**
 * Persists the last uncaught stack trace so a return-to-launcher can be
 * diagnosed on next launch instead of guessed. Chains to the previous
 * handler; never swallows the crash silently in release diagnostics.
 */
object CrashGuard {
    @Volatile private var installed = false
    fun install(context: android.content.Context) {
        // Install once per process: onCreate re-entry would otherwise
        // chain our own handler onto itself.
        if (installed) return
        installed = true
        val appCtx = context.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { record(appCtx, error) } catch (t: Throwable) { /* ignore */ }
            // Always chain to the original handler so the system still
            // records the exit (ApplicationExitInfo) as before.
            prev?.uncaughtException(thread, error)
        }
    }
    fun record(context: android.content.Context, error: Throwable) {
        val trace = android.util.Log.getStackTraceString(error).take(4000)
        // commit(), not apply(): v3.2's flash crash left no stack
        // because apply() writes asynchronously and the process died
        // before the flush. Synchronous write survives the crash.
        context.getSharedPreferences("crash", android.content.Context.MODE_PRIVATE)
            .edit().putString("last", trace)
            .putLong("at", System.currentTimeMillis()).commit()
    }
    fun last(context: android.content.Context): String? =
        context.getSharedPreferences("crash", android.content.Context.MODE_PRIVATE)
            .getString("last", null)
}
