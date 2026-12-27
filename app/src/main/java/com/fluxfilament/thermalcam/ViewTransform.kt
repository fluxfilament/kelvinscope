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

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How the sensor image is turned before anyone looks at it.
 *
 * USB-C plugs in either way up, and the dongle can therefore face towards its owner
 * or away. Tested both ways on the hardware: the rotation is the same either way -
 * up stays up - and only the mirroring changes, because facing the other way is what
 * turns the camera into a front camera. So the mirror switch is the one that matters in
 * daily use, and it wants to be on in the facing-you position.
 *
 * The rotation is a setting too, but for a duller reason: nothing in the code can
 * know how the sensor is oriented in some future dongle or adapter, and one tap is
 * cheaper than a rebuild. [DEFAULT_ROTATION] is right for this camera in both
 * positions.
 *
 * There is deliberately no compensation for how the phone is being *held*. The
 * camera is bolted to the phone and the window is locked to portrait, so turning the
 * phone turns the camera and the screen together and their relationship never
 * changes - an accelerometer term here turns the picture away from correct, not
 * towards it. It was tried both ways round before the reasoning caught up: neither
 * sign worked, because the term should not exist at all.
 *
 * Mirroring is applied after the rotation, in what the viewer sees, so the toggle
 * flips left and right on screen whichever way the picture has been turned.
 *
 * Nothing here compensates for a saved photo coming out sideways when the phone was
 * tilted to aim: the connector is on the bottom edge, so pointing the camera often
 * means turning the phone, and the picture turns with it. That is the camera being a
 * camera, and it is deliberately not corrected - see the note on gravity below.
 */
object ViewTransform {

    /**
     * Verified upright on this camera with the dongle in either way round. Kept
     * adjustable for hardware this was not tested against, not because this unit
     * needs it.
     */
    const val DEFAULT_ROTATION = 90

    val ROTATIONS = listOf(0, 90, 180, 270)

    /**
     * Matrix mapping a [srcW] x [srcH] image into a [viewW] x [viewH] view: turned,
     * optionally mirrored, scaled to fit without cropping, and centred.
     */
    fun matrixFor(
        srcW: Float,
        srcH: Float,
        viewW: Float,
        viewH: Float,
        rotation: Int,
        mirrored: Boolean,
        into: Matrix,
    ): Matrix {
        into.reset()
        into.postTranslate(-srcW / 2f, -srcH / 2f)
        into.postRotate(rotation.toFloat())
        if (mirrored) into.postScale(-1f, 1f)
        // Turning by a quarter swaps which side has to fit which.
        val turnedW = if (rotation % 180 == 0) srcW else srcH
        val turnedH = if (rotation % 180 == 0) srcH else srcW
        val scale = min(viewW / turnedW, viewH / turnedH)
        into.postScale(scale, scale)
        into.postTranslate(viewW / 2f, viewH / 2f)
        return into
    }

    /**
     * The part of the sensor's frame, in fractions of it, that the viewer sees right of
     * [from], itself a fraction of the picture's width on screen.
     */
    fun rightOf(from: Float, rotation: Int, mirrored: Boolean): RectF {
        val toSensor = Matrix()
        matrixFor(1f, 1f, 1f, 1f, rotation, mirrored, Matrix()).invert(toSensor)
        return RectF(from, 0f, 1f, 1f).also { toSensor.mapRect(it) }
    }

    /** A step of ([right], [down]) as the viewer sees it, as columns and rows of the sensor. */
    fun toSensor(right: Int, down: Int, rotation: Int, mirrored: Boolean): Pair<Int, Int> {
        val toSensor = Matrix()
        matrixFor(1f, 1f, 1f, 1f, rotation, mirrored, Matrix()).invert(toSensor)
        val step = floatArrayOf(right.toFloat(), down.toFloat())
        toSensor.mapVectors(step)
        return step[0].roundToInt() to step[1].roundToInt()
    }

    /**
     * The same rotation and mirroring baked into a new bitmap, for saving a file that
     * matches what was on screen.
     */
    fun orient(source: Bitmap, rotation: Int, mirrored: Boolean): Bitmap {
        if (rotation == 0 && !mirrored) return source
        val m = Matrix()
        m.postRotate(rotation.toFloat())
        if (mirrored) m.postScale(-1f, 1f)
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    }
}
