package com.muse.mochibar.animation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.max
import kotlin.math.min

/**
 * Unified timeline + state machine (AnimationTimeline / AnimationStateController).
 *
 * One shared clock drives bar, light source, beam, particles and cards, so
 * position / velocity / alpha / lighting stay continuous across stages:
 *  0 idle stack · 1 light gathers · 2 beam forms · 3 particles spawn ·
 *  4 density grows · 5 cards respond/deform · 6 card->particle transition ·
 *  7 diffusion/drain · 8 beam decays · 9 dark beat · 10 cards reappear ·
 *  11 stack settles · 12 wait for interaction.
 *
 * [phase] is snapshot state: v1 kept it a plain var, so the bottom button
 * never recomposed and stayed white "Back up to cloud" for the whole run
 * (confirmed in the device recording). That is fixed here.
 */
enum class Phase { IDLE, RUNNING, SAVED, WAVE, POSTER, RESETTING, CANCELLING }

object Timeline {
    // count keyframes: time -> count (nonlinear, bound to absorption)
    private val countKeys = floatArrayOf(
        0.60f, 0f, 1.20f, 1f, 1.70f, 11f, 2.20f, 24f,
        2.70f, 38f, 3.20f, 51f, 3.70f, 57f, 4.00f, 60f
    )

    /** Interpolated count keyframe value on the 64 scale (0..60). */
    private fun countRaw(t: Float): Float {
        if (!t.isFinite()) return 0f
        // v3.3 crash fix (diagnosed from device exit log: CRASH right
        // after "flash t=4.0", before saved_shown): the loop bound was
        // size-2, so for t > 4.00 (last keyframe time) i advanced onto
        // the last pair (i=14 of 16) and countKeys[i+2]=countKeys[16]
        // threw ArrayIndexOutOfBoundsException inside Canvas draw.
        // i must stop at the second-last pair so i+3 stays in bounds;
        // past the last keyframe the count simply holds at 60.
        if (t >= countKeys[countKeys.size - 2]) {
            return countKeys[countKeys.size - 1]
        }
        var i = 0
        while (i < countKeys.size - 4 && t > countKeys[i + 2]) i += 2
        val t0 = countKeys[i]; val c0 = countKeys[i + 1]
        val t1 = countKeys[i + 2]; val c1 = countKeys[i + 3]
        val f = if (t1 > t0) ((t - t0) / (t1 - t0)).coerceIn(0f, 1f) else 1f
        val e = f * f * (3f - 2f * f)
        return c0 + (c1 - c0) * e
    }

    fun countAt(t: Float, total: Int): Int {
        if (total <= 0) return 0
        val raw = countRaw(t)
        // Never shows the full count before Saved (60/64 -> Saved);
        // small selections scale proportionally (3 picks -> 2/3).
        val scaled = if (total >= 16) (raw * total / 64f).toInt()
                     else (raw / 64f * total + 0.5f).toInt()
        return min(total - 1, max(0, scaled)).coerceAtLeast(0)
    }

    /** Ring progress 0..1 (count itself caps below total). */
    fun progressAt(t: Float): Float = (countRaw(t) / 60f).coerceIn(0f, 1f)

    private fun seg(t: Float, a: Float, b: Float) =
        ((t - a) / (b - a)).coerceIn(0f, 1f)

    private fun smooth(f: Float) = f * f * (3f - 2f * f)
    private fun easeOut(f: Float) = 1f - (1f - f) * (1f - f) * (1f - f)

    /** Bar expansion, high damping feel, no overshoot. */
    fun expandProgress(t: Float) = easeOut(seg(t, Params.EXPAND_START, Params.EXPAND_END))

    /** Stage 1: energy gathering at bar center, 0..1. */
    fun gather(t: Float) = smooth(seg(t, Params.GATHER_START, Params.GATHER_END))

    /**
     * v3.4: mouth light point envelope. Gathers like [gather], then
     * fades smoothly to zero across drain-end/flash so no residual
     * bright dot hangs under the island during the Saved hold
     * (previously gather stayed 1 forever and the call site floored
     * the strength at 0.6, so the point never died).
     */
    fun lightPoint(t: Float) =
        gather(t) * (1f - smooth(seg(t, Params.LIGHT_FADE_START, Params.LIGHT_FADE_END)))

    /** Mouth blob/neck fade sharing the light-point envelope tail. */
    fun mouthFade(t: Float) =
        1f - smooth(seg(t, Params.LIGHT_FADE_START, Params.LIGHT_FADE_END))

    /**
     * v3.4: subtle card deformation envelope 0..1, synced to the
     * particle flow: starts with the light response, grows with the
     * dissolve. Cards are gone before the drain tail, so no decay
     * term is needed.
     */
    fun cardDeform(t: Float) =
        (0.25f * cardResponse(t) + 0.75f * dissolveProgress(t)).coerceIn(0f, 1f)

    /** Stage 2-3: beam length/width formation, 0..1. */
    fun beamForm(t: Float) = smooth(seg(t, Params.BEAM_START, Params.BEAM_FULL))

    /** Overall beam/light strength incl. drain decay and flash tail. */
    fun beamStrength(t: Float): Float = when {
        t < Params.BEAM_START -> gather(t) * 0.35f
        t < Params.DISSOLVE_END -> 0.35f + 0.65f * beamForm(t)
        t < Params.DRAIN_END -> 1f - 0.55f * seg(t, Params.DISSOLVE_END, Params.DRAIN_END)
        t < Params.SAVED_AT + 0.5f -> 0.45f * (1f - seg(t, Params.DRAIN_END, Params.SAVED_AT + 0.5f))
        else -> 0f
    }

    /**
     * Original dissolve 0..1: all cards simultaneously, top-down jagged
     * frontier, card itself never deforms (frame-table verified).
     * v3.1 reverted the v3 whole-card mesh-warp suction, which drifted
     * away from the original; only the return-to-launcher fix is kept.
     */
    fun dissolveProgress(t: Float) =
        smooth(seg(t, Params.PARTICLE_START, Params.DISSOLVE_END))

    /**
     * Island intake intensity 0..1, synced to particle flow: rises as
     * shedding starts, peaks through the dissolve, decays over the
     * drain tail, zero at Saved (mouth retracts into the capsule).
     * Drives the island's own liquid deformation (v3.1 supplement):
     * mouth bulge/breathing, slight downward probe, gooey neck.
     */
    fun intake(t: Float): Float {
        val up = smooth(seg(t, Params.PARTICLE_START, 1.05f))
        val down = 1f - smooth(seg(t, Params.DISSOLVE_END, Params.DRAIN_END))
        return (0.25f * gather(t) + 0.75f * up) * down
    }

    /** Elastic recoil after the completion flash: damped oscillation. */
    fun recoil(t: Float): Float {
        val dt = t - Params.FLASH_AT
        if (dt < 0f || dt > 0.9f) return 0f
        return kotlin.math.exp(-3.2f * dt) * kotlin.math.sin(dt * 17f)
    }

    /** Card response: subtle float/tilt/shrink once light is on. */
    fun cardResponse(t: Float) = smooth(seg(t, Params.GATHER_END, Params.PARTICLE_START + 0.5f))

    fun flashAlpha(t: Float): Float {
        val dt = t - Params.FLASH_AT
        if (dt < 0f || dt > Params.FLASH_DUR) return 0f
        val f = dt / Params.FLASH_DUR
        // fast attack, soft decay (original: burst then ~0.6s afterglow)
        return if (f < 0.12f) f / 0.12f else (1f - (f - 0.12f) / 0.88f).let { it * it }
    }

    /** Stage index 0..12 for diagnostics / parameter tuning. */
    fun stage(t: Float, phase: Phase): Int = when (phase) {
        Phase.IDLE -> 0
        Phase.WAVE -> 9
        Phase.POSTER -> 10
        Phase.SAVED -> 12
        Phase.RESETTING -> if (t < Params.RESET_DUR * 0.35f) 9 else if (t < Params.RESET_DUR * 0.8f) 10 else 11
        Phase.CANCELLING -> 8
        Phase.RUNNING -> when {
            t < Params.GATHER_END -> 1
            t < Params.BEAM_FULL -> 2
            t < Params.PARTICLE_START + 0.35f -> 3
            t < 1.4f -> 4
            t < 2.2f -> 5
            t < Params.DISSOLVE_END -> 6
            t < Params.DRAIN_END -> 7
            t < Params.SAVED_AT -> 8
            else -> 12
        }
    }
}

class AnimationController {
    var phase: Phase by mutableStateOf(Phase.IDLE)
        private set
    var paused: Boolean by mutableStateOf(false)
        private set
    /** True once flash hits: button flips before Saved (original detail). */
    var buttonFlipped: Boolean by mutableStateOf(false)
        private set

    var time: Float = 0f            // seconds in current phase
    var infoMode: Boolean = false
    /** Resetting out of the poster: poster fades, stack returns. */
    var posterFade: Boolean = false
        private set
    private var lastActionAt: Long = 0L

    /** Debounce guard so rapid taps cannot stack transitions. */
    private fun accept(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastActionAt < 220L) return false
        lastActionAt = now
        return true
    }

    fun start(): Boolean {
        if (phase != Phase.IDLE || !accept()) return false
        phase = Phase.RUNNING; time = 0f; paused = false
        buttonFlipped = false; infoMode = false
        return true
    }

    /** Play again from Saved: dark beat, cards reappear, bar settles. */
    fun reset(): Boolean {
        if (phase != Phase.SAVED || !accept()) return false
        phase = Phase.RESETTING; time = 0f; paused = false
        posterFade = false
        return true
    }

    /** Poster -> back home: poster fades out, stack fades back in. */
    fun resetFromPoster(): Boolean {
        if (phase != Phase.POSTER || !accept()) return false
        phase = Phase.RESETTING; time = 0f; paused = false
        posterFade = true
        return true
    }

    /** Tap during Saved hold: skip straight into the wave. */
    fun skipToWave(): Boolean {
        if (phase != Phase.SAVED || !accept()) return false
        phase = Phase.WAVE; time = 0f
        return true
    }

    /** Interrupt mid-run: smooth fade-out to idle, never a hard reset. */
    fun cancel(): Boolean {
        if (phase != Phase.RUNNING || !accept()) return false
        phase = Phase.CANCELLING; time = 0f; paused = false
        return true
    }

    /** Bar tap during run pauses/resumes on the same clock (no restart). */
    fun togglePause(): Boolean {
        if (phase != Phase.RUNNING) return false
        paused = !paused
        return true
    }

    fun update(rawDt: Float) {
        // Defensive: a NaN/Infinity dt must never poison the state machine
        // (completion chain runs unattended; see v3 crash audit).
        // v6.3: step in <=1/60 substeps up to the real elapsed
        // time (cap 0.25s) instead of clamping dt to 0.05 — a
        // clamped clock fell behind the real-time sound track
        // under particle load, then the resync seek truncated
        // the Saved chime (user: 绿色勾勾的音效都没有播放完).
        // Phase overflow carries over below, so no completion
        // segment is swallowed by a dropped frame either.
        if (paused) return
        var remain = if (rawDt.isFinite())
            rawDt.coerceIn(0f, 0.25f) else 0f
        while (remain > 0f) {
            val dt = minOf(remain, 1f / 60f)
            remain -= dt
            step(dt)
            if (paused) return
        }
    }

    private fun step(dt: Float) {
        when (phase) {
            Phase.RUNNING -> {
                time += dt
                if (!buttonFlipped && time >= Params.FLASH_AT) buttonFlipped = true
                if (time >= Params.SAVED_AT) { phase = Phase.SAVED; time -= Params.SAVED_AT }
            }
            Phase.SAVED -> {
                time += dt
                // v3.5 chain: absorption -> Saved hold -> island wave
                // -> pixel-mosaic reveal -> idle (replayable)
                if (time >= Params.WAVE_AFTER_SAVED) {
                    phase = Phase.WAVE; time -= Params.WAVE_AFTER_SAVED
                }
            }
            Phase.WAVE -> {
                time += dt
                if (time >= Params.WAVE_DUR) {
                    phase = Phase.POSTER; time -= Params.WAVE_DUR
                }
            }
            Phase.POSTER -> {
                // poster holds until the user taps back / replays;
                // assembly progress is tracked by the UI per page
                time = min(time + dt, Params.POSTER_DUR)
            }
            Phase.RESETTING -> {
                time += dt
                if (time >= Params.RESET_DUR) {
                    buttonFlipped = false; time -= Params.RESET_DUR
                    phase = Phase.IDLE
                    posterFade = false
                }
            }
            Phase.CANCELLING -> {
                time += dt
                if (time >= Params.FADE_OUT_DUR) {
                    phase = Phase.IDLE; time -= Params.FADE_OUT_DUR; buttonFlipped = false
                }
            }
            Phase.IDLE -> Unit
        }
    }

    /** Continuous run clock; Saved keeps counting so flash/beam decay finish. */
    val runTime: Float get() = when (phase) {
        Phase.RUNNING -> time
        Phase.SAVED -> Params.SAVED_AT + time
        else -> 0f
    }

    /** 0..1 progress of reset/cancel/reveal transitions. */
    val transitionF: Float get() = when (phase) {
        Phase.WAVE -> (time / Params.WAVE_DUR).coerceIn(0f, 1f)
        Phase.POSTER -> (time / Params.POSTER_DUR).coerceIn(0f, 1f)
        Phase.RESETTING -> (time / Params.RESET_DUR).coerceIn(0f, 1f)
        Phase.CANCELLING -> (time / Params.FADE_OUT_DUR).coerceIn(0f, 1f)
        else -> 0f
    }
}
