package com.muse.mochibar.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.muse.mochibar.animation.Params
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * v3.5 original synthesized sound line for the whole chain:
 * absorption whoosh -> Saved confirmation -> iridescent wave shimmer.
 *
 * No audio assets, no permission. The stereo PCM is synthesized once
 * in the background and played from one static AudioTrack, so pause /
 * resume / skip-to-wave stay sample-aligned with the animation clock
 * and replays can never stack. Every failure is silent: sound must
 * never take the animation down with it.
 */
class SoundEngine(context: Context) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val readyCallbacks = mutableListOf<() -> Unit>()

    @Volatile private var pcm: ShortArray? = null
    @Volatile private var preparing = false
    @Volatile var enabled: Boolean = true
        private set

    private var track: AudioTrack? = null
    private var generation = 0
    // v3.6 first-play reliability: a start requested before the PCM
    // finished synthesizing is remembered with its wall-clock time,
    // so when synthesis completes we join at the *current* animation
    // moment instead of replaying stale seconds (or never playing
    // because a periodic resync bumped the generation guard).
    @Volatile private var pendingSeconds: Float? = null
    @Volatile private var pendingSinceNanos: Long = 0L
    // AudioTrack created + written as soon as PCM is ready (prewarm),
    // so the first tap only has to seek + play.
    private var preparedTrack: AudioTrack? = null

    init {
        prepareAsync(null)
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        if (!value) fadeStop()
    }

    /** Media-volume stream, but never force sound in silent/vibrate. */
    fun canPlay(): Boolean {
        if (!enabled) return false
        return try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE)
                as? AudioManager
            am == null || am.ringerMode == AudioManager.RINGER_MODE_NORMAL
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * v6.4: never land inside the green-check chime. A join/seek
     * whose target falls in the guard window backs up to just
     * before the pickup note, so the motif is always heard
     * from its front instead of missing its first segment.
     */
    private fun guardChime(seconds: Float): Float =
        if (seconds > Params.SOUND_CHIME_GUARD_START &&
            seconds < Params.SOUND_CHIME_GUARD_END)
            Params.SOUND_CHIME_GUARD_START else seconds

    /** Start (or restart) the chain at [seconds] on the sound timeline. */
    fun startAt(rawSeconds: Float) {
        val seconds = guardChime(rawSeconds)
        if (!canPlay()) return
        val gen: Int
        val buffer: ShortArray?
        synchronized(lock) {
            generation++
            gen = generation
            stopLocked()
            buffer = pcm
            if (buffer == null) {
                pendingSeconds = seconds
                pendingSinceNanos = System.nanoTime()
            } else {
                pendingSeconds = null
            }
        }
        if (buffer == null) {
            // PCM still synthesizing: remember the request; the
            // ready callback joins at seconds + elapsed wall time.
            prepareAsync { playPending() }
            return
        }
        playBuffer(buffer, seconds, gen)
    }

    private fun playPending() {
        val secs: Float
        val since: Long
        synchronized(lock) {
            secs = pendingSeconds ?: return
            since = pendingSinceNanos
            pendingSeconds = null
        }
        if (!canPlay()) return
        val elapsed = (System.nanoTime() - since) / 1_000_000_000f
        // join the animation where it is now, never from stale 0
        startAt(secs + elapsed.coerceIn(0f, 8f))
    }

    private fun playBuffer(buffer: ShortArray, seconds: Float, gen: Int) {
        try {
            // reuse the prewarmed track when possible (first tap)
            val reused = synchronized(lock) {
                val pt = preparedTrack
                preparedTrack = null
                pt
            }
            val newTrack = reused ?: AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Params.SOUND_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build())
                .setBufferSizeInBytes(buffer.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            if (reused == null) {
                val written = newTrack.write(buffer, 0, buffer.size)
                if (written < buffer.size) {
                    try { newTrack.release() } catch (t: Throwable) { }
                    return
                }
            }
            val frame = (seconds.coerceAtLeast(0f) *
                Params.SOUND_SAMPLE_RATE).toInt()
                .coerceIn(0, buffer.size / 2 - 1)
            try { newTrack.pause() } catch (t: Throwable) { }
            newTrack.setPlaybackHeadPosition(frame)
            newTrack.setVolume(1f)
            synchronized(lock) {
                if (gen != generation) {
                    try { newTrack.release() } catch (t: Throwable) { }
                    return
                }
                track = newTrack
            }
            newTrack.play()
        } catch (t: Throwable) {
            synchronized(lock) { if (gen == generation) track = null }
        }
    }

    /** Create + write the static track ahead of the first tap. */
    private fun prewarm(buffer: ShortArray) {
        try {
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Params.SOUND_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build())
                .setBufferSizeInBytes(buffer.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            if (t.write(buffer, 0, buffer.size) < buffer.size) {
                try { t.release() } catch (e: Throwable) { }
                return
            }
            synchronized(lock) {
                if (preparedTrack == null && track == null) {
                    preparedTrack = t
                } else {
                    try { t.release() } catch (e: Throwable) { }
                }
            }
        } catch (t: Throwable) { /* first tap creates it instead */ }
    }

    fun pause() {
        synchronized(lock) {
            try {
                if (track?.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track?.pause()
                }
            } catch (t: Throwable) { }
        }
    }

    fun resume() {
        if (!canPlay()) return
        synchronized(lock) {
            try {
                if (track?.playState == AudioTrack.PLAYSTATE_PAUSED) {
                    track?.setVolume(1f)
                    track?.play()
                }
            } catch (t: Throwable) { }
        }
    }

    /** Skip (Saved tap) / lifecycle resync: jump on the same track. */
    fun seekAndPlay(rawSeconds: Float) {
        val seconds = guardChime(rawSeconds)
        if (!canPlay()) return
        val current = synchronized(lock) { track }
        if (current == null) {
            startAt(seconds)
            return
        }
        try {
            val frame = (seconds.coerceAtLeast(0f) *
                Params.SOUND_SAMPLE_RATE).toInt()
            current.pause()
            current.setPlaybackHeadPosition(frame)
            current.setVolume(1f)
            current.play()
        } catch (t: Throwable) {
            startAt(seconds)
        }
    }

    /**
     * Wave entry: if the chain track is already playing through the
     * Saved hold into the wave, leave it untouched (no click/gap);
     * only seek when the user skipped ahead or sound started late.
     */
    fun syncWave(seconds: Float) {
        if (!canPlay()) return
        val current = synchronized(lock) { track }
        if (current != null) {
            try {
                if (current.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    val pos = current.playbackHeadPosition.toFloat() /
                        Params.SOUND_SAMPLE_RATE
                    // v6.3: audio is the real-time master. If it
                    // is AHEAD of the (load-lagged) animation,
                    // never seek back — that truncated the Saved
                    // chime mid-ring. Only seek when genuinely
                    // behind (user skipped the Saved hold).
                    if (pos >= seconds - 0.30f) return
                }
            } catch (t: Throwable) { }
        }
        seekAndPlay(seconds)
    }

    /** Lifecycle / ringer-mode recovery without stacking tracks. */
    fun resumeOrStart(seconds: Float) {
        if (!canPlay()) return
        // a start is already queued for when synthesis finishes;
        // periodic resync must not bump it away (v3.5 first-play bug)
        if (pcm == null && pendingSeconds != null) return
        val current = synchronized(lock) { track }
        when {
            current == null -> startAt(seconds)
            current.playState == AudioTrack.PLAYSTATE_PAUSED ->
                seekAndPlay(seconds)
            current.playState == AudioTrack.PLAYSTATE_PLAYING -> {
                try {
                    val pos = current.playbackHeadPosition.toFloat() /
                        Params.SOUND_SAMPLE_RATE
                    // v6.3: playing track is left alone unless
                    // it is far BEHIND (late start); seeking a
                    // playing track to a lagging animation clock
                    // cut the green-check chime short.
                    // v6.4: inside the chime guard window the
                    // track is never touched at all, and a
                    // catch-up seek backs up before the pickup
                    // (guardChime in seekAndPlay).
                    val inChime = pos >=
                        Params.SOUND_CHIME_GUARD_START &&
                        pos < Params.SOUND_CHIME_GUARD_END
                    if (!inChime && pos < seconds - 0.60f) {
                        seekAndPlay(seconds)
                    }
                } catch (t: Throwable) { }
            }
            else -> startAt(seconds)
        }
    }

    /** Cancel / toggle-off / replay-from-poster: short fade, then stop. */
    fun fadeStop() {
        val old: AudioTrack?
        synchronized(lock) {
            generation++
            pendingSeconds = null
            old = track
            track = null
        }
        if (old == null) return
        thread(name = "mochi-sound-fade", isDaemon = true) {
            try {
                if (old.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    val steps = 12
                    for (i in steps downTo 0) {
                        old.setVolume(i.toFloat() / steps)
                        Thread.sleep(
                            (Params.SOUND_FADE_MS / steps).toLong()
                                .coerceAtLeast(1L))
                    }
                }
            } catch (t: Throwable) {
            } finally {
                try { old.pause() } catch (t: Throwable) { }
                try { old.stop() } catch (t: Throwable) { }
                try { old.release() } catch (t: Throwable) { }
            }
        }
    }

    fun release() {
        synchronized(lock) {
            generation++
            stopLocked()
        }
    }

    private fun stopLocked() {
        val old = track
        track = null
        if (old == null) return
        try { old.pause() } catch (t: Throwable) { }
        try { old.stop() } catch (t: Throwable) { }
        try { old.release() } catch (t: Throwable) { }
    }

    private fun prepareAsync(onReady: (() -> Unit)?) {
        var startThread = false
        var alreadyReady = false
        synchronized(lock) {
            when {
                pcm != null -> alreadyReady = true
                preparing -> if (onReady != null) readyCallbacks.add(onReady)
                else -> {
                    preparing = true
                    if (onReady != null) readyCallbacks.add(onReady)
                    startThread = true
                }
            }
        }
        if (alreadyReady) {
            onReady?.invoke()
            return
        }
        if (!startThread) return
        thread(name = "mochi-sound-synth", isDaemon = true) {
            val buffer = try {
                synthesize()
            } catch (t: Throwable) {
                null
            }
            val callbacks: List<() -> Unit>
            synchronized(lock) {
                pcm = buffer
                preparing = false
                callbacks = readyCallbacks.toList()
                readyCallbacks.clear()
            }
            if (buffer != null) {
                prewarm(buffer)
                callbacks.forEach { cb ->
                    try { cb() } catch (t: Throwable) { }
                }
            }
        }
    }

    // ---- synthesis -------------------------------------------------
    // Timeline mirrors Params: absorb 0..SAVED_AT, Saved hold, wave at
    // SOUND_WAVE_START, shimmer tail past the poster reveal.

    private fun smooth(f: Float): Float {
        val x = f.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    private fun seg(t: Float, a: Float, b: Float) =
        ((t - a) / (b - a)).coerceIn(0f, 1f)

    private fun synthesize(): ShortArray {
        val sr = Params.SOUND_SAMPLE_RATE
        val waveStart = Params.SOUND_WAVE_START
        val duration = waveStart + Params.WAVE_DUR + Params.SOUND_TAIL
        val frames = (duration * sr).toInt()
        val out = ShortArray(frames * 2)
        val rnd = Random(20261218)

        // glass arpeggio riding the expanding wavefront
        val noteStarts = floatArrayOf(0f, 0.11f, 0.22f, 0.34f, 0.47f,
            0.61f, 0.77f, 0.95f)
        val noteFreqs = floatArrayOf(1567.98f, 2093.0f, 2637.02f,
            3135.96f, 3951.07f, 5274.04f, 6271.93f, 7902.13f)
        val notePans = floatArrayOf(-0.35f, 0.30f, -0.18f, 0.38f,
            -0.30f, 0.22f, -0.10f, 0.15f)

        var lpFast = 0f      // whoosh band-pass (fast pole)
        var lpSlow = 0f      // whoosh band-pass (slow pole)
        var lpSparkle = 0f   // wave high-frequency air
        var glidePhase = 0.0 // absorption sine glide
        var dropPhase = 0.0  // v4.1 droplet plink pitch drop
        var lpWater = 0f     // v4.1 low-passed water wash

        for (i in 0 until frames) {
            val t = i.toFloat() / sr
            var left = 0f
            var right = 0f

            // -- absorption whoosh: filtered noise sweeping low->high,
            //    volume following the dissolve/intake intensity --
            if (t < Params.SAVED_AT + 0.20f) {
                val p = seg(t, 0.38f, 3.85f)
                val cutoff = 320f * 14f.pow(p)
                val aFast = 1f - exp(-2f * PI.toFloat() * cutoff / sr)
                val aSlow = 1f - exp(-2f * PI.toFloat() *
                    (cutoff / 6f) / sr)
                val noise = rnd.nextFloat() * 2f - 1f
                lpFast += aFast * (noise - lpFast)
                lpSlow += aSlow * (noise - lpSlow)
                val band = lpFast - lpSlow * 0.72f
                val rise = smooth(seg(t, 0.38f, 1.05f))
                val shape = 0.38f + 0.62f *
                    sin(PI.toFloat() * p).pow(0.75f)
                // v6.4: whoosh fully out of the way before the
                // chime pickup (was still falling through
                // FLASH_AT..SAVED_AT, masking the chime front)
                val fall = 1f - smooth(seg(t, 3.42f, 3.90f))
                val preAir = 0.10f * smooth(seg(t, 0f, 0.38f))
                val env = (preAir + rise * shape) * fall
                val whoosh = band * env * Params.SOUND_ABSORB_GAIN
                val glideFreq = 165f + 360f * p.pow(1.4f)
                glidePhase += 2.0 * PI * glideFreq / sr
                val glide = sin(glidePhase).toFloat() *
                    0.018f * rise * fall
                val width = 0.12f * p
                left += (whoosh * (1f - width) + glide)
                right += (whoosh * (1f + width) + glide)
            }

            // -- green-check chime: one complete two-note motif.
            //    Pickup note lands with the flash (just before
            //    the check appears), main note exactly with the
            //    green check at SAVED_AT. v6.4 (user: 绿勾音
            //    前面缺了一小段): pickup raised to full audibility
            //    and the whoosh now ends before it, so the front
            //    of the motif is never masked or swallowed.
            left += confirm(t, Params.FLASH_AT, 659.25f, 987.77f, 0.85f)
            right += confirm(t, Params.FLASH_AT, 659.25f, 987.77f, 0.85f)
            left += confirm(t, Params.SAVED_AT, 880f, 1318.51f, 1f)
            right += confirm(t, Params.SAVED_AT, 880f, 1318.51f, 1f)

            // -- v4.1 water: droplet plink + wash + faint glass notes,
            //    starting a breath early so Saved flows into the wave --
            val wt = t - waveStart
            if (wt > -0.08f && wt < Params.WAVE_DUR + Params.SOUND_TAIL) {
                val wp = seg(wt, 0f, Params.WAVE_DUR)
                val attack = smooth(seg(wt, -0.08f, 0.10f))
                val decay = 1f - smooth(seg(wt,
                    Params.WAVE_DUR * 0.72f,
                    Params.WAVE_DUR + Params.SOUND_TAIL))
                val env = attack * decay
                // v4.1 droplet: pitch falls 1000 -> 320 Hz as the
                // drop lands, then a soft low-passed water wash
                // follows the ripples out and settles with them
                val dropT = wt.coerceAtLeast(0f)
                val dropFreq = 320f + 680f * exp(-dropT * 14f)
                dropPhase += 2.0 * PI * dropFreq / sr
                val drop = if (wt < -0.02f) 0f else
                    sin(dropPhase).toFloat() * exp(-dropT * 6.5f) *
                    Params.SOUND_WAVE_GAIN * 0.85f
                val noise = rnd.nextFloat() * 2f - 1f
                val aWater = 1f - exp(-2f * PI.toFloat() * 420f / sr)
                lpWater += aWater * (noise - lpWater)
                val wash = lpWater * Params.SOUND_WAVE_GAIN * 0.55f *
                    env * (0.65f + 0.35f * sin(t * 9f))
                val sweep = drop + wash
                val aSparkle = 1f - exp(-2f * PI.toFloat() * 6500f / sr)
                lpSparkle += aSparkle * (noise - lpSparkle)
                val sparkle = (noise - lpSparkle) *
                    Params.SOUND_WAVE_GAIN * 0.07f * env *
                    (0.72f + 0.28f * sin(t * 47f))
                val pan = -0.25f + 0.5f * wp
                val lGain = sqrt((1f - pan) / 2f) * 1.414f
                val rGain = sqrt((1f + pan) / 2f) * 1.414f
                left += (sweep + sparkle) * lGain
                right += (sweep + sparkle) * rGain

                for (n in noteStarts.indices) {
                    val dt = wt - noteStarts[n]
                    if (dt < 0f || dt > 0.85f) continue
                    val noteEnv = smooth(seg(dt, 0f, 0.012f)) *
                        exp(-dt * 4.2f)
                    val f = noteFreqs[n]
                    val tone = (sin(2.0 * PI * f * dt) +
                        0.28 * sin(4.0 * PI * f * dt)).toFloat() *
                        Params.SOUND_WAVE_GAIN * 0.20f * noteEnv
                    val np = notePans[n]
                    left += tone * sqrt((1f - np) / 2f) * 1.414f
                    right += tone * sqrt((1f + np) / 2f) * 1.414f
                }
            }

            val master = Params.SOUND_MASTER_GAIN
            out[i * 2] = (tanh(left * master) * 32767f)
                .toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (tanh(right * master) * 32767f)
                .toInt().coerceIn(-32768, 32767).toShort()
        }
        // peak-normalise to a clearly audible level (v3.5 was ~-28dB)
        var peak = 0
        for (v in out) {
            val a = kotlin.math.abs(v.toInt())
            if (a > peak) peak = a
        }
        if (peak in 1 until 28000) {
            val gain = 28800f / peak
            for (i in out.indices) {
                out[i] = (out[i] * gain).toInt()
                    .coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }

    private fun confirm(t: Float, at: Float, f1: Float, f2: Float,
                        level: Float): Float {
        val dt = t - at
        if (dt < 0f || dt > 0.90f) return 0f
        // v6.4: crisper 7ms attack (was 14ms smooth, which
        // softened the note front into inaudibility) plus a
        // faint third partial for a defined onset; decay a
        // touch longer so the ring completes naturally
        val env = smooth(seg(dt, 0f, 0.007f)) * exp(-dt * 4.6f)
        return (sin(2.0 * PI * f1 * dt) +
            0.42 * sin(2.0 * PI * f2 * dt) +
            0.16 * sin(4.0 * PI * f1 * dt)).toFloat() *
            Params.SOUND_CONFIRM_GAIN * level * env
    }
}
