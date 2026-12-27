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

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The thermal JPEG a snapshot is shared as: the container byte for byte, and the counts
 * coming back out of it bit for bit.
 *
 * The snapshots are made up here (a real PGM carries a place and a real JPEG the
 * camera's serial): an 80 x 60 scene from -20 to 100 C, turned a quarter, with a
 * correction - the cases where a writer can go wrong without noticing. The files
 * also go to `app/build/flir-jpeg/`, with their PGMs, for `tools/fff_write_check.py
 * --check`, which reads them with exiftool and flyr.
 */
class FlirJpegTest {

    private val planck = Planck.DEVELOPMENT_UNIT.copy(
        emissivity = 0.9,
        reflectedTemperature = 295.15,
        correction = Correction(1.03, 0.03),
    )

    private fun snapshot(rotation: Int = 90, mirrored: Boolean = false, place: Boolean = true): RawCounts.Decoded {
        val w = 80
        val h = 60
        val raw = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val hot = if ((x - 60) * (x - 60) + (y - 15) * (y - 15) < 40) 80.0 else 0.0
            planck.celsiusToRaw(-20.0 + 40.0 * x / w + y * 0.2 + hot).roundToInt()
        }
        val extra = linkedMapOf(
            "taken_at" to "2026-12-20T18:30:05+01:00",
            "rotation" to rotation.toString(),
            "mirrored" to mirrored.toString(),
            "lepton" to "3.3.26",
            "note" to "Kessel, Vorlauf 60 °C",
        )
        if (place) extra += SnapshotPlace.countsMeta(Fix(52.52, 13.405, 0L))
        return RawCounts.decode(RawCounts.encode(w, h, raw, planck, extra))
    }

    private fun picture(w: Int = 120, h: Int = 160): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, (x * 2 shl 16) or (y shl 8) or 0x40)
        return ByteArrayOutputStream().also { ImageIO.write(img, "jpeg", it) }.toByteArray()
    }

    /** APPn segments up to the first other marker: (marker, payload). */
    private fun appSegments(jpeg: ByteArray): List<Pair<Int, ByteArray>> {
        val out = mutableListOf<Pair<Int, ByteArray>>()
        var i = 2
        while ((jpeg[i].toInt() and 0xFF) == 0xFF && (jpeg[i + 1].toInt() and 0xFF) in 0xE0..0xEF) {
            val len = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF)
            out += (jpeg[i + 1].toInt() and 0xFF) to jpeg.copyOfRange(i + 4, i + 2 + len)
            i += 2 + len
        }
        return out
    }

    private fun flirParts(jpeg: ByteArray) = appSegments(jpeg)
        .filter { it.first == 0xE1 && String(it.second, 0, 5, Charsets.ISO_8859_1) == "FLIR\u0000" }
        .map { it.second }

    private fun fffOf(jpeg: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        flirParts(jpeg).forEach { out.write(it, 8, it.size - 8) }
        return out.toByteArray()
    }

    private class Entry(val type: Int, val offset: Int, val length: Int)

    private fun index(fff: ByteArray): List<Entry> {
        val b = ByteBuffer.wrap(fff)
        val at = b.getInt(0x18)
        return (0 until b.getInt(0x1C)).map {
            Entry(b.getShort(at + 32 * it).toInt() and 0xFFFF, b.getInt(at + 32 * it + 12), b.getInt(at + 32 * it + 16))
        }
    }

    private fun record(jpeg: ByteArray, type: Int): ByteArray {
        val fff = fffOf(jpeg)
        val e = index(fff).first { it.type == type }
        return fff.copyOfRange(e.offset, e.offset + e.length)
    }

    @Test
    fun theFlirSegmentsFollowJfifAndExifWithFlirOnesHeader() {
        val jpeg = FlirJpeg.build(snapshot(), picture(), null, keepPlace = false)
        val apps = appSegments(jpeg)
        assertEquals(0xE0, apps[0].first) // JFIF, the encoder's, kept first
        assertEquals("Exif", String(apps[1].second, 0, 4, Charsets.US_ASCII))
        val parts = flirParts(jpeg)
        assertEquals(1, parts.size)
        val p = parts[0]
        assertEquals(1, p[5].toInt())
        assertEquals(0, p[6].toInt()) // part number
        assertEquals(0, p[7].toInt()) // number of the last part, not the count
        assertTrue(apps.size == 3)
    }

    /** [picture] with a colour profile as long as the one Android's encoder writes. */
    private fun androidPicture(): ByteArray {
        val plain = picture()
        val jfifEnd = 4 + (((plain[4].toInt() and 0xFF) shl 8) or (plain[5].toInt() and 0xFF))
        // As little as exiftool takes for a profile: length, "acsp", and one tag, a "cprt" text.
        val profile = ByteBuffer.allocate(456).putInt(0, 456).putInt(36, 0x61637370)
            .putInt(128, 1).putInt(132, 0x63707274).putInt(136, 144).putInt(140, 16).putInt(144, 0x74657874).array()
        val body = "ICC_PROFILE\u0000\u0001\u0001".toByteArray(Charsets.ISO_8859_1) + profile
        return plain.copyOf(jfifEnd) + byteArrayOf(0xFF.toByte(), 0xE2.toByte(), 1, 0xD8.toByte()) + body +
            plain.copyOfRange(jfifEnd, plain.size)
    }

    /** See [FlirJpeg.insertSegments]: exiftool skips a record at the EXIF directory's address. */
    @Test
    fun theExifDirectoryIsNeverWhereARecordStarts() {
        val jpeg = FlirJpeg.build(snapshot(), androidPicture(), picture(), keepPlace = false)
        assertEquals(listOf(0xE0, 0xE1, 0xE2, 0xE1), appSegments(jpeg).map { it.first })
        val exif = String(jpeg, Charsets.ISO_8859_1).indexOf("Exif\u0000\u0000")
        val end = exif + appSegments(jpeg)[1].second.size
        val first = index(fffOf(jpeg)).filter { it.type != 0 }.minOf { it.offset }
        assertTrue("EXIF up to $end, first record at $first", end < first)
    }

    @Test
    fun aBlobOverOneSegmentIsNumberedToTheLastPart() {
        val big = picture(1200, 1600) // a visible photo well over 64 KB
        assertTrue(big.size > FlirJpeg.CHUNK)
        val jpeg = FlirJpeg.build(snapshot(), picture(), big, keepPlace = false)
        val parts = flirParts(jpeg)
        assertTrue(parts.size >= 2)
        for ((n, p) in parts.withIndex()) {
            assertEquals(n, p[6].toInt() and 0xFF)
            assertEquals(parts.size - 1, p[7].toInt() and 0xFF)
            if (n < parts.size - 1) assertEquals(8 + FlirJpeg.CHUNK, p.size)
        }
        // Our own reader puts the parts back together and finds the constants.
        assertTrue(FffReader.read(jpeg).sameAs(CameraConstants.of(planck)))
        val embedded = record(jpeg, FlirJpeg.EMBEDDED_IMAGE)
        assertArrayEquals(big, embedded.copyOfRange(32, embedded.size))
        val le = ByteBuffer.wrap(embedded).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(3, le.getShort(0).toInt())
        assertEquals(1200, le.getShort(2).toInt())
        assertEquals(1600, le.getShort(4).toInt())
    }

    @Test
    fun theIndexHasFourteenSlotsWithTheSpareOnesEmpty() {
        val fff = fffOf(FlirJpeg.build(snapshot(), picture(), picture(), keepPlace = true))
        assertEquals("FFF\u0000", String(fff, 0, 4, Charsets.US_ASCII))
        assertEquals(FlirJpeg.CREATOR, String(fff, 4, FlirJpeg.CREATOR.length, Charsets.US_ASCII))
        val b = ByteBuffer.wrap(fff)
        assertEquals(100, b.getInt(0x14))
        assertEquals(0x40, b.getInt(0x18))
        val entries = index(fff)
        assertEquals(14, entries.size)
        assertEquals(
            listOf(FlirJpeg.RAW_DATA, FlirJpeg.CAMERA_INFO, FlirJpeg.EMBEDDED_IMAGE, FlirJpeg.TEXT_INFO, FlirJpeg.KELVINSCOPE_RECORD),
            entries.take(5).map { it.type },
        )
        assertTrue(entries.drop(5).all { it.type == 0 && it.offset == 0 && it.length == 0 })
        // Records one after the other, right after the index, inside the blob.
        var expected = 0x40 + 32 * 14
        for (e in entries.take(5)) {
            assertEquals(expected, e.offset)
            expected += e.length
        }
        assertEquals(fff.size, expected)
    }

    @Test
    fun rawDataHoldsThePgmCountsBitForBit() {
        for ((rotation, mirrored) in listOf(0 to false, 90 to false, 270 to true, 180 to true)) {
            val snap = snapshot(rotation, mirrored)
            val rec = record(FlirJpeg.build(snap, picture(), null, keepPlace = false), FlirJpeg.RAW_DATA)
            val le = ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN)
            val o = RawCounts.orient(snap.raw, snap.width, snap.height, rotation, mirrored)
            assertEquals(2, le.getShort(0).toInt())
            assertEquals(o.width, le.getShort(2).toInt())
            assertEquals(o.height, le.getShort(4).toInt())
            assertEquals(o.width - 1, le.getShort(12).toInt())
            assertEquals(o.height - 1, le.getShort(16).toInt())
            val png = rec.copyOfRange(32, rec.size)
            // flyr reads no more than width x height x 2 bytes of the PNG.
            assertTrue(png.size <= o.width * o.height * 2)
            val img = ImageIO.read(ByteArrayInputStream(png))
            assertEquals(BufferedImage.TYPE_USHORT_GRAY, img.type)
            val r = img.raster
            val back = IntArray(o.width * o.height) {
                val v = r.getSample(it % o.width, it / o.width, 0)
                (((v and 0xFF) shl 8) or (v shr 8)) / 4 // stored low byte first, on the full scale
            }
            assertArrayEquals("rotation $rotation mirrored $mirrored", o.raw, back)
        }
    }

    @Test
    fun cameraInfoCarriesTheSnapshotsConstants() {
        val rec = record(FlirJpeg.build(snapshot(), picture(), null, keepPlace = false), FlirJpeg.CAMERA_INFO)
        assertEquals(FlirJpeg.CAMERA_INFO_SIZE, rec.size)
        val le = ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(60, le.getShort(2).toInt()) // turned a quarter: 60 wide
        assertEquals(80, le.getShort(4).toInt())
        assertEquals(0.9f, le.getFloat(0x20))
        assertEquals(1.0f, le.getFloat(0x24))
        assertEquals(295.15f, le.getFloat(0x28))
        assertEquals(planck.atmosphericTemperature.toFloat(), le.getFloat(0x2C))
        assertEquals(planck.irWindowTemperature.toFloat(), le.getFloat(0x30))
        assertEquals(planck.irWindowTransmission.toFloat(), le.getFloat(0x34))
        assertEquals(0.5f, le.getFloat(0x3C))
        assertEquals(planck.r1.toFloat(), le.getFloat(0x58))
        assertEquals(planck.b.toFloat(), le.getFloat(0x5C))
        assertEquals(planck.f.toFloat(), le.getFloat(0x60))
        assertEquals(-4387, le.getInt(0x308))
        assertEquals(planck.r2.toFloat(), le.getFloat(0x30C))
        assertEquals(0.006569f, le.getFloat(0x70))
        assertEquals(1.9f, le.getFloat(0x80))
        // 2026-12-20 18:30:05 +01:00 = 17:30:05 UTC; an hour east is -60 minutes west.
        assertEquals(1797787805, le.getInt(0x384))
        assertEquals(-60, le.getShort(0x38C).toInt())
    }

    @Test
    fun theAirModelGivesTheTransmissionKelvinscopeUses() {
        // flir_tau from the Python tool, at 1 m, 50 %, 20 C, with the coefficients written.
        val t = planck.atmosphericTemperature - 273.15
        val h2o = 0.5 * kotlin.math.exp(1.5587 + 0.06939 * t - 0.00027816 * t * t + 0.00000068455 * t * t * t)
        val s = -kotlin.math.sqrt(0.5)
        val tau = 1.9 * kotlin.math.exp(s * (0.006569 - 0.002276 * kotlin.math.sqrt(h2o))) +
            (1 - 1.9) * kotlin.math.exp(s * (0.01262 - 0.006677 * kotlin.math.sqrt(h2o)))
        assertEquals(planck.atmosphericTransmission, tau, 5e-5)
    }

    @Test
    fun textInfoSaysOtherProgramsDoNotSeeTheCorrection() {
        val rec = record(FlirJpeg.build(snapshot(), picture(), null, keepPlace = false), FlirJpeg.TEXT_INFO)
        val text = String(rec, 12, rec.size - 12, Charsets.US_ASCII)
        assertTrue(text, text.contains("#1.label text \"Correction\""))
        assertTrue(text, text.contains("x1.0300 +0.03 C, applied by Kelvinscope only"))
        // A note outside ASCII goes as escaped unicode.
        assertTrue(text, text.contains("#2.value unicode \"Kessel, Vorlauf 60 \\00b0C\""))
        val none = FlirJpeg.textInfo(Correction(1.0, 0.0), null)
        assertTrue(String(none, Charsets.US_ASCII).contains("#1.value text \"none\""))
    }

    @Test
    fun theKelvinscopeRecordKeepsTheHeaderAndThePlaceOnlyWhenAsked() {
        val without = String(record(FlirJpeg.build(snapshot(), picture(), null, false), FlirJpeg.KELVINSCOPE_RECORD))
        assertTrue(without.contains("correction_gain=1.03\n"))
        assertTrue(without.contains("rotation=90\n"))
        assertFalse(without.contains("latitude"))
        assertFalse(without.contains("longitude"))
        val with = String(record(FlirJpeg.build(snapshot(), picture(), null, true), FlirJpeg.KELVINSCOPE_RECORD))
        assertTrue(with.contains("latitude=52.52"))
    }

    @Test
    fun exifDatesTheCopyByWhenItWasTaken() {
        val jpeg = FlirJpeg.build(snapshot(), picture(), null, keepPlace = false)
        val exif = appSegments(jpeg)[1].second
        val text = String(exif, Charsets.ISO_8859_1)
        assertTrue(text.contains("Kelvinscope\u0000"))
        assertTrue(text.contains("2026:12:20 18:30:05\u0000"))
        assertTrue(text.contains("+01:00\u0000"))
        // The picture is still a JPEG an ordinary decoder opens.
        val img = ImageIO.read(ByteArrayInputStream(jpeg))
        assertEquals(120, img.width)
        assertEquals(160, img.height)
    }

    @Test
    fun jpegSizeComesFromTheFrameHeader() {
        assertEquals(120 to 160, FlirJpeg.jpegSize(picture()))
        assertNull(FlirJpeg.jpegSize(byteArrayOf(1, 2, 3, 4)))
        assertNull(FlirJpeg.embeddedImage(ByteArray(40)))
    }

    @Test
    fun theOriginalsAreNotChanged() {
        val snap = snapshot()
        val raw = snap.raw.copyOf()
        val pic = picture()
        val picCopy = pic.copyOf()
        FlirJpeg.build(snap, pic, null, keepPlace = false)
        assertArrayEquals(raw, snap.raw)
        assertArrayEquals(picCopy, pic)
    }

    /** Files for `tools/fff_write_check.py --check`; see the class note. */
    @Test
    fun writesSamplesForTheExternalCheck() {
        val dir = File("build/flir-jpeg").apply { mkdirs() }
        val cases = mapOf(
            "rot90-corrected" to snapshot(90, false, place = false),
            "rot270-mirrored" to snapshot(270, true, place = false),
            "rot0" to snapshot(0, false, place = false),
        )
        for ((name, snap) in cases) {
            val pgm = RawCounts.encode(snap.width, snap.height, snap.raw, RawCounts.planckOf(snap.meta)!!, snap.meta)
            File(dir, "$name.pgm").writeBytes(pgm)
            // One as a computer's encoder leaves it, the others as Android's does.
            val card = if (name == "rot0") picture() else androidPicture()
            val jpeg = FlirJpeg.build(snap, card, picture(48, 64), keepPlace = false)
            File(dir, "$name-thermal.jpg").writeBytes(jpeg)
            assertNotNull(ImageIO.read(ByteArrayInputStream(jpeg)))
        }
    }
}
