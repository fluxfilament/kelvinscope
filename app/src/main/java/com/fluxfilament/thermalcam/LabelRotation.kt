/*
 * Copyright (C) 2026 Damirusnik
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package com.fluxfilament.thermalcam

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Which way up the spot labels are drawn, from the gravity vector.
 *
 * Android's OrientationEventListener reports an angle down to about 27 degrees
 * above horizontal. Aimed at a floor or a ceiling, the phone's top edge drops below
 * its bottom one, gravity's shadow on the screen jumps to the opposite side, and the
 * angle with it - a half turn that no hysteresis can tell from a real one, so the
 * labels flipped over a scene that never moved. A new turn is only taken here while
 * the phone is within 45 degrees of upright, where turning it in the hand is what
 * the user actually did; anything steeper keeps the labels as they were.
 */
object LabelRotation {

    /**
     * How much of gravity has to lie in the screen's plane before a turn counts:
     * sin 45 degrees, rounded the way the owner decided it (2026-12-20).
     */
    const val MIN_ON_SCREEN = 0.7f

    /**
     * How far past halfway the phone has to be turned before the labels follow.
     *
     * Rounding at exactly 45 degrees makes them flip back and forth while the
     * phone is held on a diagonal, which is far more distracting than being a
     * little late to turn.
     */
    const val HYSTERESIS = 60

    /** Where the readings come from, best first. */
    enum class Source {
        /** TYPE_GRAVITY: the accelerometer with the hand's shaking filtered out. */
        GRAVITY,

        /** TYPE_ACCELEROMETER, on phones without a gravity sensor. */
        ACCELEROMETER,

        /** Neither sensor: the old OrientationEventListener and no tilt check. */
        ORIENTATION_LISTENER,
    }

    fun source(hasGravity: Boolean, hasAccelerometer: Boolean): Source = when {
        hasGravity -> Source.GRAVITY
        hasAccelerometer -> Source.ACCELEROMETER
        else -> Source.ORIENTATION_LISTENER
    }

    /**
     * The new label rotation (0, 90, 180 or 270) for a sensor reading in the
     * phone's axes, or [current] when the phone is tilted too far from upright to
     * say which way is up.
     */
    fun choose(x: Float, y: Float, z: Float, current: Int): Int {
        val onScreen = sqrt(x * x + y * y)
        val total = sqrt(onScreen * onScreen + z * z)
        // A zero or broken reading says nothing; NaN fails the comparison too.
        if (!(total > 0f) || !(onScreen >= MIN_ON_SCREEN * total)) return current
        return snap(degrees(x, y), current)
    }

    /**
     * The phone's turn in clockwise degrees, 0 upright, as OrientationEventListener
     * computes it from the same axes.
     */
    fun degrees(x: Float, y: Float): Int {
        val d = 90 - Math.toDegrees(atan2(y.toDouble(), -x.toDouble())).roundToInt()
        return ((d % 360) + 360) % 360
    }

    /**
     * Rounds the phone's angle to a right angle, holding on to the current one until
     * it is [HYSTERESIS] degrees away rather than switching at the halfway mark.
     */
    fun snap(degrees: Int, current: Int): Int {
        val fromCurrent = abs(((degrees - current + 540) % 360) - 180)
        if (fromCurrent < HYSTERESIS) return current
        return ((degrees + 45) / 90 % 4) * 90
    }
}
