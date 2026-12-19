package com.muse.mochibar.interaction

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.math.abs

/**
 * v5.3 home-card gravity parallax (user: 把首页的图片加上重力
 * 感应效果). Reads TYPE_GRAVITY (accelerometer fallback), maps
 * device tilt to a normalised -1..1 target with a small dead
 * zone, and spring-integrates toward it on the shared frame
 * clock so the card follows with weight and settles naturally.
 * No sensor -> targets stay 0 and the home screen is unchanged.
 * Registration follows the lifecycle (resume/pause), never
 * leaks, and never touches the swipe/tap gesture path.
 */
class GravityTilt {
    @Volatile private var targetX = 0f
    @Volatile private var targetY = 0f

    /** Smoothed tilt, -1..1. Read on the UI thread in draw. */
    var x = 0f; private set
    var y = 0f; private set
    private var vx = 0f
    private var vy = 0f

    /** 0..1 blend so the effect fades out outside the home
     *  phase instead of snapping when absorption starts. */
    var amount = 0f; private set

    fun onGravity(gx: Float, gy: Float, gz: Float) {
        // Roll: right edge down -> gx > 0 -> scene shifts left
        // (looking through a window), so the target is negated.
        // Pitch: top tilted away (screen up) -> gz > 0.
        // ~25 degrees of tilt reaches full deflection.
        targetX = shape(-gx / FULL_TILT)
        targetY = shape(gz / FULL_TILT)
    }

    private fun shape(v: Float): Float {
        val c = v.coerceIn(-1f, 1f)
        val a = abs(c)
        if (a < DEAD_ZONE) return 0f
        val t = (a - DEAD_ZONE) / (1f - DEAD_ZONE)
        // gentle ease so small tilts stay subtle, never twitchy
        return (if (c < 0f) -1f else 1f) * t * t * (3f - 2f * t)
    }

    /** Spring step on the shared frame clock. [active] is the
     *  home phase; elsewhere the blend eases to zero. */
    fun step(dt: Float, active: Boolean) {
        val d = dt.coerceIn(0f, 0.05f)
        if (d <= 0f) return
        // critically-damped-ish spring: stiffness 90, zeta 0.85
        val k = 90f
        val c = 2f * 0.85f * 9.487f // 2*zeta*sqrt(k)
        vx += (k * (targetX - x) - c * vx) * d
        vy += (k * (targetY - y) - c * vy) * d
        x = (x + vx * d).coerceIn(-1.15f, 1.15f)
        y = (y + vy * d).coerceIn(-1.15f, 1.15f)
        val goal = if (active) 1f else 0f
        amount += (goal - amount) * (1f - kotlin.math.exp(-3.2f * d))
        if (abs(goal - amount) < 0.001f) amount = goal
    }

    companion object {
        private const val FULL_TILT = 4.2f // m/s^2 ~= 25 deg
        private const val DEAD_ZONE = 0.05f
    }
}

@Composable
fun rememberGravityTilt(): GravityTilt {
    val context = LocalContext.current
    val tilt = remember { GravityTilt() }
    // host Activity is the LifecycleOwner (no extra compose
    // lifecycle dependency needed)
    val lifecycleOwner = context as? LifecycleOwner
    DisposableEffect(context, lifecycleOwner) {
        if (lifecycleOwner == null) return@DisposableEffect onDispose { }
        val manager = context.getSystemService(Context.SENSOR_SERVICE)
            as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (manager == null || sensor == null) {
            // no sensor: degrade silently, home stays as before
            return@DisposableEffect onDispose { }
        }
        // low-pass the raw vector so hand tremor never reaches
        // the card; gravity sensor is already fused/smooth
        var fx = 0f; var fy = 9.81f; var fz = 0f; var primed = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val a = if (primed) 0.18f else 1f
                primed = true
                fx += (event.values[0] - fx) * a
                fy += (event.values[1] - fy) * a
                fz += (event.values[2] - fz) * a
                tilt.onGravity(fx, fy, fz)
            }
            override fun onAccuracyChanged(s: Sensor?, acc: Int) = Unit
        }
        var registered = false
        fun register() {
            if (!registered) {
                registered = manager.registerListener(
                    listener, sensor, SensorManager.SENSOR_DELAY_GAME)
            }
        }
        fun unregister() {
            if (registered) {
                manager.unregisterListener(listener)
                registered = false
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> register()
                Lifecycle.Event.ON_PAUSE -> unregister()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState
                .isAtLeast(Lifecycle.State.RESUMED)) register()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregister()
        }
    }
    return tilt
}
