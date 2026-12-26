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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode

/** The note a snapshot can carry: how it is tidied, and how it rides in the PNG. */
class SnapshotNoteTest {

    // --- tidying ------------------------------------------------------------------

    @Test
    fun nothingTypedIsNoNote() {
        assertNull(SnapshotNote.clean(null))
        assertNull(SnapshotNote.clean(""))
        assertNull(SnapshotNote.clean("  \n\t "))
    }

    @Test
    fun spacesAndLineBreaksCollapse() =
        assertEquals("Dacha, north wall", SnapshotNote.clean("  Dacha,\n north \t wall  "))

    @Test
    fun controlCharactersAreDropped() =
        assertEquals("ab", SnapshotNote.clean("a\u0000b\u0007"))

    @Test
    fun aNoteAtTheLimitIsKept() {
        val text = "x".repeat(SnapshotNote.MAX_LENGTH)
        assertEquals(text, SnapshotNote.clean(text))
    }

    @Test
    fun aLongNoteIsCutWithAnEllipsis() {
        val cut = SnapshotNote.clean("y".repeat(200))!!
        assertEquals(SnapshotNote.MAX_LENGTH, cut.codePointCount(0, cut.length))
        assertTrue(cut.endsWith("…"))
    }

    @Test
    fun theCutNeverHalvesACharacter() {
        // Emoji are two UTF-16 units each; a cut by units could leave half of one.
        val cut = SnapshotNote.clean("🔥".repeat(100))!!
        assertEquals(SnapshotNote.MAX_LENGTH, cut.codePointCount(0, cut.length))
        assertEquals("🔥".repeat(SnapshotNote.MAX_LENGTH - 1) + "…", cut)
    }

    @Test
    fun theCutDoesNotLeaveATrailingSpace() {
        val cut = SnapshotNote.clean("a".repeat(SnapshotNote.MAX_LENGTH - 2) + " " + "b".repeat(20))!!
        assertEquals("a".repeat(SnapshotNote.MAX_LENGTH - 2) + "…", cut)
    }

    // --- PNG text chunk -----------------------------------------------------------

    @Test
    fun latinTextGoesInATextChunk() {
        val png = PngText.withText(samplePng(), PngText.COMMENT, "Dacha, north wall")
        assertEquals(mapOf("Comment" to "Dacha, north wall"), PngText.read(png))
        assertEquals("tEXt", chunkTypes(png)[1])
        assertEquals("Dacha, north wall", imageIoText(png, "tEXtEntry", "value"))
    }

    @Test
    fun cyrillicTextGoesInAnInternationalTextChunk() {
        // tEXt is Latin-1 only; Russian would arrive as question marks.
        val note = "Дача, северная стена · 21 °C"
        val png = PngText.withText(samplePng(), PngText.COMMENT, note)
        assertEquals(mapOf("Comment" to note), PngText.read(png))
        assertEquals("iTXt", chunkTypes(png)[1])
        assertEquals(note, imageIoText(png, "iTXtEntry", "text"))
    }

    @Test
    fun theChunkFollowsTheHeaderAndTheRestIsUntouched() {
        val before = samplePng()
        val after = PngText.withText(before, PngText.COMMENT, "x")
        val types = chunkTypes(after)
        assertEquals("IHDR", types[0])
        assertEquals(chunkTypes(before), types.filterIndexed { i, _ -> i != 1 })
        // The picture still decodes to the same pixels.
        val a = ImageIO.read(ByteArrayInputStream(before))
        val b = ImageIO.read(ByteArrayInputStream(after))
        assertEquals(a.getRGB(3, 2), b.getRGB(3, 2))
        // Everything after the inserted chunk is byte for byte what it was.
        val headerEnd = 8 + 8 + 13 + 4
        val inserted = after.size - before.size
        assertArrayEquals(
            before.copyOfRange(headerEnd, before.size),
            after.copyOfRange(headerEnd + inserted, after.size),
        )
    }

    @Test
    fun aPictureWithoutANoteHasNoText() =
        assertEquals(emptyMap<String, String>(), PngText.read(samplePng()))

    @Test(expected = IllegalArgumentException::class)
    fun notAPngIsRefused() {
        PngText.withText(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9), PngText.COMMENT, "x")
    }

    @Test(expected = IllegalArgumentException::class)
    fun aKeywordOutsideTheRulesIsRefused() {
        PngText.withText(samplePng(), "", "x")
    }

    private fun samplePng(): ByteArray {
        val image = BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 6) for (x in 0 until 8) image.setRGB(x, y, (x * 30 shl 16) or (y * 40 shl 8))
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun chunkTypes(png: ByteArray): List<String> {
        val types = mutableListOf<String>()
        var at = 8
        while (at < png.size) {
            val length = ((png[at].toInt() and 0xFF) shl 24) or ((png[at + 1].toInt() and 0xFF) shl 16) or
                ((png[at + 2].toInt() and 0xFF) shl 8) or (png[at + 3].toInt() and 0xFF)
            types += String(png, at + 4, 4, Charsets.US_ASCII)
            at += 12 + length
        }
        return types
    }

    /** The same text as an independent PNG reader sees it, CRC and all. */
    private fun imageIoText(png: ByteArray, entry: String, attribute: String): String? {
        val reader = ImageIO.getImageReadersByFormatName("png").next()
        reader.input = ImageIO.createImageInputStream(ByteArrayInputStream(png))
        val root = reader.getImageMetadata(0).getAsTree("javax_imageio_png_1.0") as IIOMetadataNode
        val nodes = root.getElementsByTagName(entry)
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as IIOMetadataNode
            if (node.getAttribute("keyword") == "Comment") return node.getAttribute(attribute)
        }
        return null
    }
}
