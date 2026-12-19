package com.muse.mochibar.animation

/**
 * Central tunable parameters for Mochi Dynamic Bar v3.1
 * (v2 original-dissolve route restored; v3 suction warp abandoned).
 * Units: seconds for time, dp-at-360dp-screen-width for geometry.
 * Values calibrated against the original video frame table
 * (analysis/original-sheet.png) vs the v1 device recording
 * (analysis/current-sheet.png). See ANALYSIS.md for the对照表.
 */
object Params {
    // ---- unified timeline (press = 0s, Saved ≈ 4.1s, original frame table) ----
    const val EXPAND_START = 0.06f
    const val EXPAND_END = 0.30f        // high-damping, no overshoot
    const val GATHER_START = 0.10f      // stage1: tiny bright point gathers
    const val GATHER_END = 0.50f
    const val BEAM_START = 0.30f        // stage2: vertical light line widens
    const val BEAM_FULL = 0.70f         // stage3: beam formed
    const val PARTICLE_START = 0.55f  // particles start shedding from frontier
    const val DISSOLVE_END = 2.80f    // cards fully dissolved
    const val DRAIN_END = 3.85f       // ~1s particle drain / light-cone tail
    const val FLASH_AT = 4.00f          // flash + button flips (count 60/64)
    const val SAVED_AT = 4.10f          // green check + Saved, never 64/64
    const val RESET_DUR = 0.55f         // dark beat -> cards reappear -> stack
    const val FADE_OUT_DUR = 0.45f      // interrupt/cancel smooth exit

    // ---- top bar geometry (original: expanded ≈61% of phone width;
    // v1 rim read too wide/long on device, tightened slightly) ----
    const val BAR_COLLAPSED_W = 118f
    const val BAR_EXPANDED_W = 212f
    const val BAR_COLLAPSED_H = 30f
    const val BAR_EXPANDED_H = 35f
    const val BAR_TOP = 13f
    // v3.4 system-island alignment: island center anchors to the real
    // display cutout center at runtime (Xiaomi 15 centered punch hole,
    // HyperOS super island wraps it). Fallback when cutout data is
    // unavailable: center Y from the device recording (system island
    // top ~4-6px in 480px-wide capture => top ~5dp, center ~19 units
    // on the 360 base). Old fixed BAR_TOP=13 sat visibly too low.
    const val FALLBACK_CENTER_Y = 19f
    const val CENTER_Y_MIN = 14f
    const val CENTER_Y_MAX = 30f
    const val MOUTH_W = 52f             // intake band width base
    // v5.9 (user: 把灵动岛的吸入形变变成水波形，大小就是粒子
    // 特效的汇入的大小，水波形的幅度不用太大，有一点点就好):
    // the v5.6 dome swell becomes a gentle water wave along the
    // island's bottom edge. The wave span is exactly the
    // particle entry band (mouthW * 0.92, matching the
    // mouthHalfW handed to ParticleEngine), amplitude is small
    // — a hint of ripple, never a bulge. It is still ONE
    // continuous barPath in the island's own colour; body
    // probe/pinch and elastic recoil at the flash are kept.
    const val WAVE_AMP = 2.4f           // peak wave amplitude, full intake
    const val WAVE_CYCLES = 2.25f       // crests across the entry band
    const val WAVE_SPEED = 7.0f         // phase travel, rad/s
    const val MOUTH_SAG = 1.8f          // bottom-edge liquid sag at peak

    // ---- card stack (original front card ≈44% phone width, lower) ----
    const val CARD_W = 166f
    const val CARD_H = 208f
    const val CARD_TOP_FRAC = 0.275f    // of screen height
    const val CARD_BORDER = 2.2f  // v3.6 slim refined frame
    const val CARD_RADIUS = 14f

    // ---- particles ----
    const val PARTICLE_CAP = 16000
    // v5.6 (user: 粒子效果太夸张了，适当收敛一点): halfway
    // back from v5.5's step-up toward v5.4 — funnel stays full
    // and readable but restrained, not a fireworks column
    const val SPAWN_PROB_FRONT = 0.68f  // per sampled pixel on frontier rows
    const val SPAWN_PROB_SIDE = 0.50f
    const val CORE_FRACTION = 0.09f     // A: core bright, short trail
    const val DUST_FRACTION = 0.26f     // B: light dust in beam
    // remainder of card pixels = D energy particles; C ambient spawned in beam halo
    const val AMBIENT_PER_SEC = 260f
    const val SATURATION_BOOST = 1.67f  // v5.6 deep and vivid, reined in
    const val WHITEN_MAX = 0.12f        // v5.4 barely whitens; colour survives into the mouth
    const val WHITEN_START = 0.85f      // life fraction where whitening begins

    // ---- v6.2 multi-photo particles (user: 优化一下首页如果
    // 3 张或 3 张以上的图片的粒子效果) ----
    // Before: every placed card spawned at full budget, so the
    // column volume grew linearly with card count into the same
    // mouth band and merged into one muddy additive blob; photos
    // past the 4 placed cards never entered the stream at all,
    // so their colours never reached the ring. Now (n>=3 only;
    // 1-2 photos keep the exact v6.1 parameters):
    //  * total spawn budget is normalised to a sub-linear target
    //    weight (2-photo total = 0.68+0.50 = 1.18) shared across
    //    front / side / ghost sources — fuller than 2 photos,
    //    never linear blow-up, peak alive count bounded;
    //  * each card owns an entry lane across the wave band
    //    (front centre, left card left, right card right, ghost
    //    sources alternating) plus its own depth band, so the
    //    streams stay layered and each photo's colour readable;
    //  * photos 5..12 join as ghost sources behind the stack
    //    (particles only, no fake card drawn) in staggered
    //    waves, feeding their colours into the ring interweave;
    //  * warm dust/ambient share drops so photo colour, not
    //    warm-white motes, fills the column.
    const val MULTI_GHOST_WEIGHT = 0.30f // per ghost source, pre-normalisation
    const val MULTI_LANE_BIAS = 0.38f    // side-card entry-lane offset (-1..1)
    const val MULTI_LANE_SPREAD = 0.62f  // lane width vs full band
    const val MULTI_GHOST_LANE = 0.52f
    const val MULTI_AMBIENT_SCALE = 0.65f
    const val MULTI_CORE_MUL = 0.80f
    const val MULTI_DUST_MUL = 0.55f

    // ---- beam / light ----
    const val BEAM_BOTTOM_HALF_W = 0.40f // fraction of screen width at cards
    const val BEAM_ALPHA = 0.16f
    // v5.4 screen tremor while absorbing (user: 轻微颤动，力量感):
    // peak amplitude in 360-base units, scaled by intake^1.5 and
    // the mouth breathing rhythm; content shakes, island stays
    // anchored so the mochi button never misaligns
    const val SHAKE_AMP = 1.15f
    const val FLASH_DUR = 0.65f

    // ---- v3.4: light point dies after absorption completes ----
    // Gather point + halo fade out across drain-end/flash so the Saved
    // hold is clean under the island (user: 吸入完成后小光点消掉).
    const val LIGHT_FADE_START = 3.80f  // just before drain ends (3.85)
    const val LIGHT_FADE_END = 4.30f    // shortly after Saved (4.10)

    // ---- v3.4: subtle card deformation while being absorbed ----
    // Restrained (能看出来就好): top edge pulled toward the island,
    // width narrows toward the top, stack converges slightly. NOT the
    // abandoned v3 whole-card mesh warp. Units: dp-at-360 / fractions.
    const val DEFORM_PULL = 12f         // max upward pull at card top
    const val DEFORM_NARROW = 0.07f     // width loss at card top
    const val DEFORM_CONVERGE = 0.20f   // fraction of stack offset closed
    const val DEFORM_STRIPS = 24        // horizontal strips per card

    // ---- v3.5 photo picker + pixel-mosaic poster ----
    // Reference is a STATIC AI-poster prompt note (10 stills, no
    // animation): top half clear photo full-bleed, bottom half the
    // same photo recollected as <=200 square mineral tiles on warm
    // paper, big negative space, edges dissolving. Motion below is
    // our translation of that still, not a frame-by-frame replica.
    const val MOSAIC_MAX_PICK = 12      // photo-picker cap, UI states it
    const val POSTER_DUR = 1.6f         // tile assembly seconds
    // v3.6: user could not recognise the photo at 150 tiles. Grid is
    // much denser and the subject box now matches the portrait poster
    // crop aspect (v3.5 used a landscape box for a portrait photo,
    // squashing the subject). Tiles draw real source crops, so local
    // texture survives; edge dissolve is gentler.
    const val POSTER_COLS = 30          // candidate grid across subject
    const val POSTER_ROWS = 34
    const val POSTER_TILE_COUNT = 760   // kept tiles (of 1020 candidates)
    const val POSTER_SUBJECT_W = 232f   // subject bbox, dp-at-360
    const val POSTER_SUBJECT_H = 258f   // ~0.90 aspect = poster crop
    const val POSTER_TILE = 6.7f        // tile edge, pitch ~7.7
    const val POSTER_TILE_DUR = 0.34f   // per-tile flight, fraction of DUR
    const val POSTER_ORDER_SPREAD = 0.58f // core->edge start window
    const val POSTER_SCATTER = 10f      // max start offset, dp-at-360
    const val POSTER_START_SCALE = 0.78f
    const val POSTER_PAPER = 0xFFF7F2E9.toInt() // warm white paper
    // v4.1 pixel pillars: clusters of tiles rise/sink on the poster
    const val PILLAR_CLUSTERS = 5       // slots alive at once (3-6)
    const val PILLAR_PERIOD = 3.6f      // seconds per cluster cycle

    // ---- v4.1 real water ripple transition (Saved -> poster) ----
    // User: 改成"真实"的水波纹效果，反射、波动都需要. A droplet
    // falls at the top mochi button; analytic ripple trains expand
    // over the poster with distance/age decay, dispersion,
    // interference and edge reflections. AGSL per-pixel normal
    // refraction + specular/fresnel reflection (API 33+), CPU mesh
    // fallback below that. No colour bands, no backdrop sampling;
    // island button stays sharp above the water.
    const val WAVE_AFTER_SAVED = 0.90f  // Saved hold before the drop
    const val WAVE_DUR = 1.75f          // ripple expand + settle calm
    const val WAVE_BURST_END = 0.55f    // island pulse timing only
    const val WAVE_ISLAND_PULSE = 0.075f // island elastic pulse amount
    // water model (dp-at-360 units; shader scales by px-per-dp)
    const val WATER_SPEED = 560f        // ripple front speed, dp/s
    const val WATER_WAVELENGTH = 48f    // main train wavelength, dp
    const val WATER_REFRACT = 150f      // slope -> sample offset, dp
    const val WATER_NORMAL = 2.6f       // slope -> normal tilt gain
    // poster pre-render for the water to refract (v4.0 perf notes:
    // bucket re-renders of 760 tiles on the UI thread hitch)
    const val WAVE_MESH_W = 26          // CPU fallback mesh
    const val WAVE_MESH_H = 44
    const val WAVE_BMP_FRAC = 0.45f     // poster pre-render scale
    const val WAVE_BUCKETS = 4          // assembly re-renders per wave

    // ---- v4.0 page-switch motion (home stack + poster pager) ----
    // Fractional page position drives every card transform, so a
    // swipe is one continuous interpolation, never an index jump.
    const val HOME_PAGE_UNITS = 150f    // drag units per home page
    const val HOME_FLIP_VELOCITY = 420f // units/s fling threshold
    const val POSTER_FLIP_UNITS = 64f   // drag units to commit a page
    const val POSTER_FLIP_VELOCITY = 420f

    // ---- v4.3 island expanded card (responsive-card reference) ----
    // Imitating the reference's spirit, not its assets: fixed-size
    // card, cover-crop window pulls open (image never stretches),
    // absolute corner radius stays constant through the morph,
    // ~0.62s ease-in-out with no rebound, caption text fades in
    // only as expansion nears completion, small icon + two white
    // lines at the image's bottom-left. Image area shows the pixel
    // art only (never the original); below it a strip carries the
    // 历史 / 分享 mochi glass buttons.
    const val DETAIL_CARD_W = 324f      // expanded card width
    const val DETAIL_IMAGE_H = 318f     // pixel-art image area
    // v4.7 user: 展开后的视图里面，画廊的上面留一点空位 — empty
    // breathing space INSIDE the expanded view, above the gallery,
    // between the island it morphs out of and the gallery cards
    const val DETAIL_GALLERY_TOP_PAD = 38f
    const val DETAIL_STRIP_H = 66f      // button strip below image
    const val DETAIL_CORNER_R = 26f     // constant absolute radius
    // v4.3 user: 弹出动画变得更 q 弹一点 (jelly spring);
    // v4.4 user: 太 q 弹了，别那么夸张 — damping raised so only
    // a whisper of overshoot remains, close to the reference's
    // smooth ease with a slight elastic settle. Squash amounts
    // in DynamicBar.geometry shrank with it.
    const val DETAIL_SPRING_DAMPING = 0.82f
    const val DETAIL_SPRING_STIFFNESS = 200f
    const val HISTORY_MAX = 60          // stored generated posters
    // v6.3 收藏夹: long-press pixel art, drag to the island, it
    // morphs into a rectangular shelf; tap island reopens it.
    const val FAV_MAX = 30              // favourite pixel posters
    const val FAV_TOP_PAD = 46f         // title zone in the shelf
    const val FAV_IMAGE_H = 238f        // shelf row area height
    const val FAV_CARD_W = 92f          // one favourite card
    const val FAV_CARD_H = 196f
    const val FAV_GAP = 12f

    // ---- v4.4 expanded gallery (whole gallery on show) ----
    // User: 整个画廊都展示出来，左右两边可以少展示一点，但不能
    // 不展示. The island expands into the full expanding gallery:
    // the focused pixel card wide in the middle, neighbours as
    // narrow strips on BOTH sides (always visible, tappable,
    // 此消彼长联动 like the reference). Up to 7 slots are laid
    // out around the focus; farther cards wait off-window.
    const val GALLERY_MAX_SLOTS = 7
    const val GALLERY_GAP = 8f          // between gallery cards
    const val GALLERY_SIDE_W = 34f      // immediate neighbour strip
    const val GALLERY_FAR_W = 22f       // second neighbour strip
    const val GALLERY_EDGE_W = 14f      // third neighbour sliver
    // gallery focus switch: smooth, barely-there elasticity
    const val GALLERY_SPRING_DAMPING = 0.86f
    const val GALLERY_SPRING_STIFFNESS = 190f
    // glass gradient handover between gallery and button strip
    const val DETAIL_GLASS_BAND = 76f   // gradient band height
    // v4.8 user: 直接在原灵动岛展开，而不是整个展开页面向下 —
    // the expanded view grows in place from the island's own
    // top edge (DynamicBar.geometry pins mTop to the island
    // top); the old DETAIL_PANEL_TOP settle-lower landing is
    // gone. Space above the gallery is the internal
    // DETAIL_GALLERY_TOP_PAD breathing zone.
    // v4.6 pull-down expand: drag distance (360-base units) for a
    // full 0->1 morph under the finger, and the release velocity
    // (units/s) that commits open/close regardless of position.
    const val DETAIL_PULL_UNITS = 280f
    const val DETAIL_PULL_VELOCITY = 620f

    // ---- v3.5 synthesized sound (original PCM, no assets) ----
    // One sound line on the animation timeline: absorption whoosh ->
    // Saved confirmation -> wave shimmer from the top mochi button.
    // Gains are deliberately restrained; media volume still applies.
    const val SOUND_SAMPLE_RATE = 44100
    const val SOUND_WAVE_START = SAVED_AT + WAVE_AFTER_SAVED
    const val SOUND_TAIL = 0.55f        // shimmer decay past reveal
    // v3.6: v3.5 gains were near-inaudible on first play (user:
    // "声音没有…刚刚又有了"); raised + PCM peak-normalised.
    const val SOUND_MASTER_GAIN = 1.0f
    const val SOUND_ABSORB_GAIN = 0.42f // filtered-noise whoosh peak
    const val SOUND_CONFIRM_GAIN = 0.13f
    // v6.4 green-check chime guard: the two-note motif
    // (pickup at FLASH_AT + main at SAVED_AT) must always be
    // heard whole. Any seek/join landing inside the guard
    // window backs up to its start instead of swallowing the
    // front of the chime (user: 前面缺了一小段).
    const val SOUND_CHIME_GUARD_START = FLASH_AT - 0.14f
    const val SOUND_CHIME_GUARD_END = SAVED_AT + 0.80f
    const val SOUND_WAVE_GAIN = 0.22f   // glass sweep + arpeggio
    const val SOUND_FADE_MS = 180       // cancel / toggle-off fade
}
