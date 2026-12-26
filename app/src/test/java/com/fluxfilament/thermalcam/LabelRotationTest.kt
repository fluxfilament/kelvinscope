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

import com.fluxfilament.thermalcam.LabelRotation.Source
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * The gravity vector here is what the sensor reports at rest: it points away from
 * the ground along the phone's axes (x to the right of the screen, y to its top, z
 * out of it), 9.81 m/s^2 long.
 */
class LabelRotationTest {

    private val g = 9.81f

    /**
     * Gravity for a phone whose top edge points [screenAngle] degrees away from up
     * (0 upright, 90 turned right, 180 upside down, 270 turned left), leaning back
     * [tilt] degrees from vertical.
     */
    private fun gravity(screenAngle: Double, tilt: Double): FloatArray {
        val a = Math.toRadians(screenAngle)
        val t = Math.toRadians(tilt)
        val onScreen = g * sin(Math.PI / 2 - t)
        return floatArrayOf(
            (-onScreen * sin(a)).toFloat(),
            (onScreen * cos(a)).toFloat(),
            (g * sin(t)).toFloat(),
        )
    }

    private fun choose(v: FloatArray, current: Int) = LabelRotation.choose(v[0], v[1], v[2], current)

    @Test
    fun anglesMatchOrientationEventListener() {
        // The same convention the old listener reported: degrees clockwise.
        assertEquals(0, LabelRotation.degrees(0f, g))
        assertEquals(90, LabelRotation.degrees(-g, 0f))
        assertEquals(180, LabelRotation.degrees(0f, -g))
        assertEquals(270, LabelRotation.degrees(g, 0f))
    }

    @Test
    fun uprightTurnsWithHysteresis() {
        // Upright, turned past halfway but not by the hysteresis: holds.
        assertEquals(0, choose(gravity(50.0, 0.0), 0))
        // Turned 70 degrees: follows to the nearest right angle.
        assertEquals(90, choose(gravity(70.0, 0.0), 0))
        assertEquals(180, choose(gravity(180.0, 10.0), 0))
        assertEquals(270, choose(gravity(290.0, 20.0), 0))
        // And back again.
        assertEquals(0, choose(gravity(10.0, 0.0), 270))
    }

    @Test
    fun steepTiltWithFlippedGravityHolds() {
        // Aimed at the floor 60 degrees past vertical: gravity on the screen has
        // jumped to the opposite side, which read as a half turn before.
        assertEquals(0, choose(gravity(180.0, 60.0), 0))
        assertEquals(90, choose(gravity(270.0, 60.0), 90))
    }

    @Test
    fun flatHolds() {
        assertEquals(0, choose(floatArrayOf(0f, 0f, g), 0))
        assertEquals(180, choose(floatArrayOf(0f, 0f, -g), 180))
        assertEquals(90, choose(gravity(0.0, 85.0), 90))
    }

    @Test
    fun thresholdIsFortyFiveDegrees() {
        assertEquals(180, choose(gravity(180.0, 44.0), 0))
        assertEquals(0, choose(gravity(180.0, 46.0), 0))
    }

    @Test
    fun backToVerticalInTheNewPositionTurns() {
        var rotation = 0
        // Down at the floor, flipped: held.
        rotation = choose(gravity(180.0, 70.0), rotation)
        assertEquals(0, rotation)
        // Lifted upright, really upside down now: follows.
        rotation = choose(gravity(180.0, 20.0), rotation)
        assertEquals(180, rotation)
    }

    @Test
    fun noReadingHolds() {
        assertEquals(270, LabelRotation.choose(0f, 0f, 0f, 270))
        assertEquals(270, LabelRotation.choose(Float.NaN, 1f, 1f, 270))
    }

    @Test
    fun accelerometerMagnitudeDoesNotMatter() {
        // A shake that doubles the reading changes nothing about the decision.
        val v = gravity(180.0, 30.0).map { it * 2 }.toFloatArray()
        assertEquals(180, choose(v, 0))
    }

    @Test
    fun sourcePrefersGravityThenAccelerometerThenTheOldListener() {
        assertEquals(Source.GRAVITY, LabelRotation.source(hasGravity = true, hasAccelerometer = true))
        assertEquals(Source.GRAVITY, LabelRotation.source(hasGravity = true, hasAccelerometer = false))
        assertEquals(Source.ACCELEROMETER, LabelRotation.source(hasGravity = false, hasAccelerometer = true))
        assertEquals(Source.ORIENTATION_LISTENER, LabelRotation.source(hasGravity = false, hasAccelerometer = false))
    }

    @Test
    fun snapIsTheOldRule() {
        assertEquals(0, LabelRotation.snap(59, 0))
        assertEquals(90, LabelRotation.snap(60, 0))
        assertEquals(0, LabelRotation.snap(301, 0))
        assertEquals(270, LabelRotation.snap(300, 0))
        assertEquals(0, LabelRotation.snap(359, 270))
    }
}
