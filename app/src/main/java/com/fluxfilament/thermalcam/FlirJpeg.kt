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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.roundToInt

/**
 * A saved snapshot as a FLIR-style radiometric JPEG, for programs other than ours.
 *
 * The snapshot itself stays PGM + JSON + visible JPEG; this file is made from them
 * when the user shares it and is never written to the snapshot folder. Any gallery
 * shows the picture - the card - while exiftool, flyr, Thermimage and the like find
 * the counts and the conversion in an FFF blob split across APP1 "FLIR" segments.
 *
 * The format has no published specification. This follows exiftool's reading of it
 * (lib/Image/ExifTool/FLIR.pm) and the JPEGs the FLIR ONE app 2.20.1 saves; it is
 * the Kotlin side of `tools/fff_write_check.py`, which writes the same layout and
 * reads it back with exiftool and flyr. The pitfalls found there are kept: an index
 * of at least 14 slots (flyr 5.1 misreads a full one), the number of the *last*
 * APP1 part in the segment header, PNG words low byte first.
 *
 * What other programs cannot see is the user's calibration correction: there is no
 * FLIR field for it, so they show temperatures without it. TextInfo says so, and the
 * Kelvinscope record (type 0x4B53) keeps the PGM header, correction included.
 */
object FlirJpeg {

    const val RAW_DATA = 0x01
    const val EMBEDDED_IMAGE = 0x0E
    const val CAMERA_INFO = 0x20
    const val TEXT_INFO = 0x23

    /** "KS"; no reader knows this type, and both exiftool and flyr skip it. */
    const val KELVINSCOPE_RECORD = 0x4B53

    /** The FLIR ONE app's index has 14 slots, the unused ones zero; see the class note. */
    const val INDEX_SLOTS = 14

    /** FLIR ONE app: APP1 length 65534 = 2 + 8 header + 65524. */
    const val CHUNK = 65524

    const val CAMERA_INFO_SIZE = 2476
    const val CREATOR = "Kelvinscope"
    const val MIME = "image/jpeg"

    /** Header keys that put the snapshot on a map; left out unless the user says. */
    val PLACE_KEYS = setOf("latitude", "longitude")

    /**
     * What FLIR writes into CameraInfo for the air and what Kelvinscope assumes: 1 m,
     * 50 % humidity, FLIR's transmission coefficients. At 20 C they give the 0.9957
     * [Planck] uses.
     */
    private const val DISTANCE_M = 1.0f
    private const val HUMIDITY = 0.5f
    private val AIR = floatArrayOf(0.006569f, 0.01262f, -0.002276f, -0.006677f, 1.9f)

    /** The USB stream carries a quarter of the scale the Planck coefficients are for. */
    private const val USB_SCALE = 4

    /** File name for the shared copy of snapshot [base]. */
    fun fileName(base: String) = "$base-thermal.jpg"

    /**
     * The JPEG FLIR of [counts]. [picture] is the card already encoded as a JPEG (the
     * caller has the platform's encoder); [visible] the snapshot's visible photo, or
     * null. [keepPlace] false leaves the coordinates out of the Kelvinscope record.
     */
    fun build(counts: RawCounts.Decoded, picture: ByteArray, visible: ByteArray?, keepPlace: Boolean): ByteArray {
        val planck = RawCounts.planckOf(counts.meta) ?: throw IllegalArgumentException("no conversion in the file")
        val meta = counts.meta
        val o = RawCounts.orient(
            counts.raw, counts.width, counts.height,
            meta["rotation"]?.toIntOrNull() ?: 0,
            meta["mirrored"]?.toBooleanStrictOrNull() ?: false,
        )
        val full = IntArray(o.raw.size) { (o.raw[it] * USB_SCALE).coerceIn(0, 65535) }
        val takenAt = meta["taken_at"]?.let {
            try {
                OffsetDateTime.parse(it)
            } catch (_: Exception) {
                null
            }
        }
        val records = mutableListOf(
            Record(RAW_DATA, 3, 101, rawData(o.width, o.height, full)),
            Record(CAMERA_INFO, 1, 116, cameraInfo(o.width, o.height, planck, full, takenAt)),
        )
        if (visible != null) {
            embeddedImage(visible)?.let { records += Record(EMBEDDED_IMAGE, 1, 100, it) }
        }
        records += Record(TEXT_INFO, 1, 100, textInfo(planck.correction, meta["note"]))
        val kept = if (keepPlace) meta else meta.filterKeys { it !in PLACE_KEYS }
        val header = kept.entries.joinToString("") { "${it.key}=${it.value.replace('\n', ' ')}\n" }
        records += Record(KELVINSCOPE_RECORD, 1, 100, header.toByteArray(Charsets.UTF_8))
        val segments = segments(fff(records))
        return insertSegments(picture, exif(takenAt), segments)
    }

    class Record(val type: Int, val subtype: Int, val version: Int, val data: ByteArray)

    // ------------------------------------------------------------------ records

    /**
     * RawData: 16 little-endian words of header - 2 marks the byte order, then width,
     * height, and width-1 and height-1 in words 6 and 8 - followed by the counts as a
     * 16-bit PNG.
     */
    internal fun rawData(width: Int, height: Int, values: IntArray): ByteArray {
        val head = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        head.putShort(0, 2)
        head.putShort(2, width.toShort())
        head.putShort(4, height.toShort())
        head.putShort(12, (width - 1).toShort())
        head.putShort(16, (height - 1).toShort())
        return head.array() + png16(width, height, values)
    }

    /**
     * A 16-bit greyscale PNG with the words low byte first, as FLIR cameras store
     * them (exiftool: "the wrong byte order"): an ordinary decoder reads them swapped,
     * FLIR readers swap them back. Each row takes the filter (none, sub, up) whose
     * bytes sum smallest, like the Python tool. flyr reads no more than
     * width x height x 2 bytes of it; at 80 x 60 a frame compresses well below that.
     */
    internal fun png16(width: Int, height: Int, values: IntArray): ByteArray {
        val rowBytes = 2 * width
        val filtered = ByteArrayOutputStream(height * (rowBytes + 1))
        var prev = ByteArray(rowBytes)
        for (y in 0 until height) {
            val row = ByteArray(rowBytes)
            for (x in 0 until width) {
                val v = values[y * width + x]
                row[2 * x] = (v and 0xFF).toByte()
                row[2 * x + 1] = (v shr 8).toByte()
            }
            val sub = ByteArray(rowBytes) { (row[it] - (if (it >= 2) row[it - 2] else 0)).toByte() }
            val up = ByteArray(rowBytes) { (row[it] - prev[it]).toByte() }
            fun cost(b: ByteArray) = b.sumOf { val u = it.toInt() and 0xFF; if (u < 128) u else 256 - u }
            val (kind, best) = listOf(0 to row, 1 to sub, 2 to up).minBy { cost(it.second) }
            filtered.write(kind)
            filtered.write(best)
            prev = row
        }
        val deflater = Deflater(9)
        deflater.setInput(filtered.toByteArray())
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!deflater.finished()) compressed.write(buf, 0, deflater.deflate(buf))
        deflater.end()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        val ihdr = ByteBuffer.allocate(13).putInt(width).putInt(height)
            .put(16).put(0).put(0).put(0).put(0).array()
        pngChunk(out, "IHDR", ihdr)
        pngChunk(out, "IDAT", compressed.toByteArray())
        pngChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun pngChunk(out: ByteArrayOutputStream, tag: String, body: ByteArray) {
        val tagBytes = tag.toByteArray(Charsets.US_ASCII)
        out.write(ByteBuffer.allocate(4).putInt(body.size).array())
        out.write(tagBytes)
        out.write(body)
        val crc = CRC32().apply { update(tagBytes); update(body) }
        out.write(ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
    }

    /** CameraInfo at exiftool's offsets, little-endian, as long as the FLIR ONE app's. */
    internal fun cameraInfo(width: Int, height: Int, planck: Planck, values: IntArray, takenAt: OffsetDateTime?): ByteArray {
        val b = ByteBuffer.allocate(CAMERA_INFO_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(0x00, 2) // byte-order mark
        b.putShort(0x02, width.toShort())
        b.putShort(0x04, height.toShort())
        b.putInt(0x0C, width - 1)
        b.putInt(0x10, height - 1)
        b.putFloat(0x20, planck.emissivity.toFloat())
        b.putFloat(0x24, DISTANCE_M)
        b.putFloat(0x28, planck.reflectedTemperature.toFloat())
        b.putFloat(0x2C, planck.atmosphericTemperature.toFloat())
        b.putFloat(0x30, planck.irWindowTemperature.toFloat())
        b.putFloat(0x34, planck.irWindowTransmission.toFloat())
        b.putFloat(0x3C, HUMIDITY)
        b.putFloat(0x58, planck.r1.toFloat())
        b.putFloat(0x5C, planck.b.toFloat())
        b.putFloat(0x60, planck.f.toFloat())
        for ((i, v) in AIR.withIndex()) b.putFloat(0x70 + 4 * i, v)
        // Camera range, clip, warn and saturation limits as the FLIR ONE app states them.
        val limits = floatArrayOf(393.15f, 233.15f, 423.15f, 213.15f, 393.15f, 233.15f, 423.15f, 213.15f)
        for ((i, v) in limits.withIndex()) b.putFloat(0x90 + 4 * i, v)
        b.putInt(0x308, planck.o.roundToInt())
        b.putFloat(0x30C, planck.r2.toFloat())
        val sorted = values.sortedArray()
        b.putShort(0x310, sorted.first().toShort())
        b.putShort(0x312, sorted.last().toShort())
        b.putInt(0x338, sorted[sorted.size / 2])
        b.putInt(0x33C, sorted.last() - sorted.first())
        if (takenAt != null) {
            // Unix time, milliseconds, then minutes *west* of UTC (exiftool's reading).
            b.putInt(0x384, takenAt.toEpochSecond().toInt())
            b.putInt(0x388, 0)
            b.putShort(0x38C, (-takenAt.offset.totalSeconds / 60).toShort())
        }
        return b.array()
    }

    /**
     * EmbeddedImage: 16 words of header (3 marks the byte order, then the photo's
     * width and height), then the visible JPEG as it is. Null when [jpeg] has no
     * frame header to take the size from: better no photo than a wrong record.
     */
    internal fun embeddedImage(jpeg: ByteArray): ByteArray? {
        val (w, h) = jpegSize(jpeg) ?: return null
        val head = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        head.putShort(0, 3)
        head.putShort(2, w.toShort())
        head.putShort(4, h.toShort())
        return head.array() + jpeg
    }

    /** Width and height from a JPEG's start-of-frame, or null. */
    internal fun jpegSize(jpeg: ByteArray): Pair<Int, Int>? {
        if (jpeg.size < 4 || u8(jpeg, 0) != 0xFF || u8(jpeg, 1) != 0xD8) return null
        var i = 2
        while (i + 9 < jpeg.size) {
            if (u8(jpeg, i) != 0xFF) return null
            val marker = u8(jpeg, i + 1)
            if (marker == 0xFF) {
                i++
                continue
            }
            val length = (u8(jpeg, i + 2) shl 8) or u8(jpeg, i + 3)
            val sof = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (sof) {
                val h = (u8(jpeg, i + 5) shl 8) or u8(jpeg, i + 6)
                val w = (u8(jpeg, i + 7) shl 8) or u8(jpeg, i + 8)
                return if (w > 0 && h > 0) w to h else null
            }
            if (marker == 0xDA) return null
            i += 2 + length
        }
        return null
    }

    /**
     * TextInfo, which exiftool shows as Label0/Value0 and so on: 12 bytes of header,
     * then lines `#0.label text "..."`. Anything outside ASCII goes as `unicode` with
     * backslash and four hex digits, the way exiftool unescapes it.
     */
    internal fun textInfo(correction: Correction, note: String?): ByteArray {
        val corrected = correction.gain != 1.0 || correction.offset != 0.0
        val pairs = mutableListOf(
            "Software" to CREATOR,
            "Correction" to if (corrected) {
                String.format(
                    Locale.US,
                    "x%.4f %+.2f C, applied by Kelvinscope only: other programs show the temperatures without it",
                    correction.gain, correction.offset,
                )
            } else {
                "none"
            },
        )
        if (!note.isNullOrBlank()) pairs += "Note" to note.replace('\n', ' ')
        val text = StringBuilder()
        for ((n, pair) in pairs.withIndex()) {
            text.append(textLine(n, "label", pair.first)).append(textLine(n, "value", pair.second))
        }
        val head = ByteArray(12).also { it[0] = 2 }
        return head + text.toString().toByteArray(Charsets.US_ASCII)
    }

    private fun textLine(n: Int, kind: String, value: String): String {
        val ascii = value.all { it.code in 0x20..0x7E }
        val escaped = StringBuilder()
        for (c in value) {
            when {
                c == '"' || c == '\\' -> escaped.append('\\').append(c)
                c.code in 0x20..0x7E -> escaped.append(c)
                else -> escaped.append(String.format(Locale.US, "\\%04x", c.code))
            }
        }
        // exiftool unescapes only `unicode` values; plain text has no backslashes then.
        val body = if (ascii) value.replace("\"", "'") else escaped.toString()
        return "#$n.$kind ${if (ascii) "text" else "unicode"} \"$body\"\n"
    }

    // ------------------------------------------------------------------ container

    /**
     * FFF blob: 64-byte header, the record index, then the records. Header and index
     * big-endian like the FLIR ONE app's; version 100 is what exiftool reads the byte
     * order by.
     */
    internal fun fff(records: List<Record>): ByteArray {
        val slots = maxOf(INDEX_SLOTS, records.size + 2)
        val indexAt = 0x40
        val dataAt = indexAt + 32 * slots
        val head = ByteBuffer.allocate(0x40)
        head.position(0)
        head.put("FFF\u0000".toByteArray(Charsets.US_ASCII))
        head.put(CREATOR.toByteArray(Charsets.US_ASCII))
        head.putInt(0x14, 100)
        head.putInt(0x18, indexAt)
        head.putInt(0x1C, slots)
        head.putInt(0x20, 2) // next free index id
        val index = ByteBuffer.allocate(32 * slots)
        val body = ByteArrayOutputStream()
        for ((n, r) in records.withIndex()) {
            val at = 32 * n
            // type, subtype, version, index id, offset, length, parent, object, checksum (0 = none)
            index.putShort(at, r.type.toShort())
            index.putShort(at + 2, r.subtype.toShort())
            index.putInt(at + 4, r.version)
            index.putInt(at + 8, 1)
            index.putInt(at + 12, dataAt + body.size())
            index.putInt(at + 16, r.data.size)
            body.write(r.data)
        }
        return head.array() + index.array() + body.toByteArray()
    }

    /** APP1 segments: `FLIR\0`, 1, part number, number of the last part, data. */
    internal fun segments(fff: ByteArray): List<ByteArray> {
        val parts = (fff.indices step CHUNK).map { fff.copyOfRange(it, minOf(fff.size, it + CHUNK)) }
        require(parts.size <= 256) { "FFF blob too large for 256 APP1 parts" }
        return parts.mapIndexed { n, part ->
            val length = 2 + 8 + part.size
            byteArrayOf(
                0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte(),
                'F'.code.toByte(), 'L'.code.toByte(), 'I'.code.toByte(), 'R'.code.toByte(), 0,
                1, n.toByte(), (parts.size - 1).toByte(),
            ) + part
        }
    }

    /**
     * A small EXIF segment: Software, and the time taken in local time with its UTC
     * offset, so a gallery files the copy under the day it was taken rather than the
     * day it was shared.
     */
    internal fun exif(takenAt: OffsetDateTime?): ByteArray {
        val software = (CREATOR + "\u0000").toByteArray(Charsets.US_ASCII)
        val date = takenAt?.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US))
            ?.plus("\u0000")?.toByteArray(Charsets.US_ASCII)
        val offset = takenAt?.offset?.id?.let { if (it == "Z") "+00:00" else it }
            ?.plus("\u0000")?.toByteArray(Charsets.US_ASCII)

        // TIFF, little-endian. IFD0 at 8: Software, ExifIFD pointer (when dated).
        val ifd0Count = if (date != null) 2 else 1
        val ifd0Size = 2 + 12 * ifd0Count + 4
        val softwareAt = 8 + ifd0Size
        val exifAt = softwareAt + software.size
        val exifCount = if (offset != null) 2 else 1
        val exifSize = 2 + 12 * exifCount + 4
        val dateAt = exifAt + exifSize
        val offsetAt = dateAt + (date?.size ?: 0)
        val total = if (date != null) offsetAt + (offset?.size ?: 0) else exifAt
        val t = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        t.put(byteArrayOf('I'.code.toByte(), 'I'.code.toByte())).putShort(42).putInt(8)
        t.putShort(ifd0Count.toShort())
        t.putShort(0x0131).putShort(2).putInt(software.size).putInt(softwareAt)
        if (date != null) t.putShort(0x8769.toShort()).putShort(4).putInt(1).putInt(exifAt)
        t.putInt(0)
        t.put(software)
        if (date != null) {
            t.putShort(exifCount.toShort())
            t.putShort(0x9003.toShort()).putShort(2).putInt(date.size).putInt(dateAt)
            if (offset != null) t.putShort(0x9011.toShort()).putShort(2).putInt(offset.size).putInt(offsetAt)
            t.putInt(0)
            t.put(date)
            if (offset != null) t.put(offset)
        }
        val body = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII) + t.array()
        val length = body.size + 2
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + body
    }

    /**
     * [exif] put right after the JFIF segment, and [flir] after all the APPn segments
     * already there, as FLIR does. An EXIF segment of the encoder's own is dropped:
     * ours replaces it.
     *
     * EXIF must not come after the colour profile Android's encoder writes. exiftool
     * remembers a directory by its address, in the file for EXIF but in the FFF for a
     * record, and passes over one it takes for seen. Behind that profile the EXIF
     * directory sat at 512, which is where RawData always starts: no counts came out.
     * In front of it the address stays far below the first record's.
     */
    internal fun insertSegments(jpeg: ByteArray, exif: ByteArray, flir: List<ByteArray>): ByteArray {
        require(jpeg.size > 4 && u8(jpeg, 0) == 0xFF && u8(jpeg, 1) == 0xD8) { "not a JPEG" }
        val out = ByteArrayOutputStream(jpeg.size + exif.size + flir.sumOf { it.size })
        out.write(jpeg, 0, 2)
        var i = 2
        var exifOut = false
        while (i + 4 <= jpeg.size && u8(jpeg, i) == 0xFF && u8(jpeg, i + 1) in 0xE0..0xEF) {
            val end = i + 2 + ((u8(jpeg, i + 2) shl 8) or u8(jpeg, i + 3))
            val isExif = u8(jpeg, i + 1) == 0xE1 && end - i > 10 &&
                String(jpeg, i + 4, 4, Charsets.US_ASCII) == "Exif"
            if (!exifOut && u8(jpeg, i + 1) != 0xE0) {
                out.write(exif)
                exifOut = true
            }
            if (!isExif) out.write(jpeg, i, end - i)
            i = end
        }
        if (!exifOut) out.write(exif)
        for (s in flir) out.write(s)
        out.write(jpeg, i, jpeg.size - i)
        return out.toByteArray()
    }

    private fun u8(b: ByteArray, at: Int) = b[at].toInt() and 0xFF
}
