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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class JpegOrientationTest {

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)

    /** Where each EXIF value puts the picture's (x, y), x right and y down from the centre. */
    private fun exif(value: Int, x: Int, y: Int) = when (value) {
        1 -> x to y
        2 -> -x to y
        3 -> -x to -y
        4 -> x to -y
        5 -> y to x
        6 -> -y to x
        7 -> -y to -x
        8 -> y to -x
        else -> error("no such value")
    }

    @Test
    fun theMarkMeansWhatTheLiveViewDoes() {
        for (rotation in listOf(0, 90, 180, 270)) for (mirrored in listOf(false, true)) {
            var p = 3 to 1
            repeat(rotation / 90) { p = -p.second to p.first } // clockwise, y down
            if (mirrored) p = -p.first to p.second
            assertEquals("$rotation $mirrored", p, exif(JpegOrientation.exifValue(rotation, mirrored), 3, 1))
        }
    }

    @Test
    fun theCamerasBytesStayAsTheyWere() {
        val out = JpegOrientation.mark(jpeg, 90, false)
        assertEquals("a 36-byte segment", jpeg.size + 36, out.size)
        assertEquals("its own length", 34, out[4] * 256 + out[5])
        assertArrayEquals(jpeg, out.copyOfRange(0, 2) + out.copyOfRange(38, out.size))
    }

    @Test
    fun nothingIsAddedWhenThereIsNothingToSay() {
        assertSame(jpeg, JpegOrientation.mark(jpeg, 0, false))
        val other = byteArrayOf(1, 2, 3)
        assertSame(other, JpegOrientation.mark(other, 90, true))
    }
}
