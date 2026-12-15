package com.atothei.roadhouse.overlay

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Pure drag math for the floating bubble: tap-vs-drag threshold,
 * remove-target hit test, and snap-to-edge. Kept Android-free so it
 * unit-tests on the JVM (same pattern as VoiceFallback/VoiceEndpoint).
 */
object BubbleDragLogic {
    /** Movement (px) before a touch counts as a drag, not a tap. */
    const val DRAG_THRESHOLD_PX = 24

    fun isDrag(dx: Int, dy: Int): Boolean =
        abs(dx) > DRAG_THRESHOLD_PX || abs(dy) > DRAG_THRESHOLD_PX

    /**
     * True when the bubble center is close enough to the remove-target
     * center to dismiss: within the target radius plus half the bubble,
     * so overlapping the X by about half the bubble counts.
     */
    fun isOverRemoveTarget(
        bubbleCenterX: Float, bubbleCenterY: Float, bubbleSize: Int,
        targetCenterX: Float, targetCenterY: Float, targetSize: Int
    ): Boolean {
        val reach = targetSize / 2f + bubbleSize / 2f
        return hypot(bubbleCenterX - targetCenterX, bubbleCenterY - targetCenterY) <= reach
    }

    /** Snap x to the nearest screen edge; y clamped on screen. */
    fun snap(x: Int, y: Int, bubbleSize: Int, screenW: Int, screenH: Int): Pair<Int, Int> {
        val snappedX = if (x + bubbleSize / 2 < screenW / 2) 0 else screenW - bubbleSize
        val clampedY = y.coerceIn(0, maxOf(0, screenH - bubbleSize))
        return snappedX to clampedY
    }
}
