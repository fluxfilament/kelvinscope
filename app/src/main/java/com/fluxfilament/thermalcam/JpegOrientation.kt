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

/**
 * Tells picture viewers which way up the camera's visible photo goes.
 *
 * The sensor sits sideways in the dongle, so its JPEG lies on its side next to the
 * card. Turning the pixels would mean compressing them again; an EXIF orientation
 * says the same in 36 bytes, and every byte the camera sent stays as it was.
 */
object JpegOrientation {

    /**
     * [jpeg] marked to be shown as the live view shows it: turned clockwise by
     * [rotation], then flipped left to right when [mirrored]. Returned as it is when
     * it needs no turning, or is not a JPEG.
     */
    fun mark(jpeg: ByteArray, rotation: Int, mirrored: Boolean): ByteArray {
        val orientation = exifValue(rotation, mirrored)
        val start = jpeg.size > 2 && jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()
        if (orientation == 1 || !start) return jpeg
        // Straight after the start marker, where the EXIF specification wants it.
        return jpeg.copyOfRange(0, 2) + segment(orientation) + jpeg.copyOfRange(2, jpeg.size)
    }

    /** EXIF counts the ways to turn and flip a picture from 1 to 8. */
    internal fun exifValue(rotation: Int, mirrored: Boolean): Int =
        when (((rotation % 360) + 360) % 360) {
            90 -> if (mirrored) 5 else 6
            180 -> if (mirrored) 4 else 3
            270 -> if (mirrored) 7 else 8
            else -> if (mirrored) 2 else 1
        }

    /** An APP1 segment holding a TIFF header and one directory with one entry. */
    private fun segment(orientation: Int): ByteArray {
        val body = "Exif".toByteArray(Charsets.US_ASCII) + bytes(
            0, 0,
            // Big-endian TIFF, the first directory right after this header.
            'M'.code, 'M'.code, 0, 42, 0, 0, 0, 8,
            // One entry: tag 0x0112, type SHORT, one value.
            0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation, 0, 0,
            // No further directory.
            0, 0, 0, 0,
        )
        val length = body.size + 2
        return bytes(0xFF, 0xE1, length shr 8, length and 0xFF) + body
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
