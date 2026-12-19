package com.muse.mochibar.interaction

/** Touch zones for the bar and card stack, resolved in screen px. */
object InteractionManager {
    fun hitBar(x: Float, y: Float, screenW: Float, scale: Float): Boolean {
        val cx = screenW / 2f
        return y in 0f..(70f * scale) && x in (cx - 130f * scale)..(cx + 130f * scale)
    }
}
