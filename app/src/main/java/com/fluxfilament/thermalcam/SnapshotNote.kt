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

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/**
 * A line of the user's own words on a snapshot: "Dacha, north wall".
 *
 * The card's data line says how the picture was measured, never what it is of, and
 * the file name is only a time. A note is what lets a folder of cards be read a month
 * later. It is kept to one short line so it fits under the picture beside the
 * settings and never pushes the card into a page of text.
 */
object SnapshotNote {

    /** In characters as a person counts them, not UTF-16 units. */
    const val MAX_LENGTH = 80

    private const val ELLIPSIS = "…"

    /**
     * The note as it goes on the card and into the files, or null for none: one line,
     * no control characters, runs of spaces made one, at most [MAX_LENGTH] characters.
     * A longer one is cut with an ellipsis, so a cut note never passes for a whole one.
     */
    fun clean(text: String?): String? {
        if (text == null) return null
        val flat = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            when {
                Character.isWhitespace(c) || Character.isSpaceChar(c) -> flat.append(' ')
                Character.isISOControl(c) -> Unit
                else -> flat.appendCodePoint(c)
            }
            i += Character.charCount(c)
        }
        val tidy = flat.toString().replace(SPACES, " ").trim()
        if (tidy.isEmpty()) return null
        if (tidy.codePointCount(0, tidy.length) <= MAX_LENGTH) return tidy
        val keep = tidy.offsetByCodePoints(0, MAX_LENGTH - 1)
        return tidy.substring(0, keep).trimEnd() + ELLIPSIS
    }

    private val SPACES = Regex(" {2,}")
}

/**
 * Text riding inside a PNG, where image viewers, `exiftool` and `identify -verbose`
 * show it, and where it travels with the file when the card is sent on.
 *
 * [android.graphics.Bitmap.compress] has no way to add any, so the chunk is spliced
 * into the encoded bytes right after the header, the place the PNG specification
 * recommends for text a reader should see before the pixels.
 */
object PngText {

    /** The registered keyword for "miscellaneous comment". */
    const val COMMENT = "Comment"

    private val SIGNATURE = byteArrayOf(
        0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
        0x0D, 0x0A, 0x1A, 0x0A,
    )
    private const val IHDR_END = 8 + 8 + 13 + 4

    /**
     * [png] with [text] under [keyword]. Text that Latin-1 can hold goes in a plain
     * `tEXt` chunk, which every reader knows; anything else - Cyrillic, to begin with -
     * in an uncompressed `iTXt`, the chunk the specification defines for UTF-8. A
     * `tEXt` would turn it into question marks.
     */
    fun withText(png: ByteArray, keyword: String, text: String): ByteArray {
        require(isPng(png)) { "not a PNG" }
        require(keyword.length in 1..79 && keyword.all { it.code in 0x20..0x7E } && keyword.trim() == keyword) {
            "keyword must be 1-79 printable Latin-1 characters without edge spaces"
        }
        val latin = text.all { it.code in 0x20..0x7E || it.code in 0xA1..0xFF }
        val body = ByteArrayOutputStream()
        body.write(keyword.toByteArray(Charsets.ISO_8859_1))
        body.write(0)
        val type = if (latin) {
            body.write(text.toByteArray(Charsets.ISO_8859_1))
            "tEXt"
        } else {
            body.write(0) // not compressed
            body.write(0) // compression method, unused
            body.write(0) // no language tag
            body.write(0) // no translated keyword
            body.write(text.toByteArray(Charsets.UTF_8))
            "iTXt"
        }
        val out = ByteArrayOutputStream(png.size + body.size() + 12)
        out.write(png, 0, IHDR_END)
        writeChunk(out, type, body.toByteArray())
        out.write(png, IHDR_END, png.size - IHDR_END)
        return out.toByteArray()
    }

    /** Every `tEXt` and uncompressed `iTXt` in [png], keyword to text. */
    fun read(png: ByteArray): Map<String, String> {
        require(isPng(png)) { "not a PNG" }
        val found = linkedMapOf<String, String>()
        var at = 8
        while (at + 12 <= png.size) {
            val length = int(png, at)
            val type = String(png, at + 4, 4, Charsets.US_ASCII)
            val start = at + 8
            if (length < 0 || start + length > png.size) break
            val data = png.copyOfRange(start, start + length)
            val zero = data.indexOf(0)
            if (zero > 0) {
                val keyword = String(data, 0, zero, Charsets.ISO_8859_1)
                when (type) {
                    "tEXt" -> found[keyword] = String(data, zero + 1, data.size - zero - 1, Charsets.ISO_8859_1)
                    "iTXt" -> if (zero + 2 < data.size && data[zero + 1].toInt() == 0) {
                        var p = zero + 3
                        repeat(2) { // language tag, translated keyword
                            while (p < data.size && data[p].toInt() != 0) p++
                            p++
                        }
                        if (p <= data.size) found[keyword] = String(data, p, data.size - p, Charsets.UTF_8)
                    }
                }
            }
            if (type == "IEND") break
            at = start + length + 4
        }
        return found
    }

    private fun isPng(png: ByteArray): Boolean =
        png.size >= IHDR_END && png.copyOfRange(0, 8).contentEquals(SIGNATURE) &&
            String(png, 12, 4, Charsets.US_ASCII) == "IHDR" && int(png, 8) == 13

    private fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        writeInt(out, data.size)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        writeInt(out, crc.value.toInt())
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Int) {
        out.write(v ushr 24 and 0xFF)
        out.write(v ushr 16 and 0xFF)
        out.write(v ushr 8 and 0xFF)
        out.write(v and 0xFF)
    }

    private fun int(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
}
