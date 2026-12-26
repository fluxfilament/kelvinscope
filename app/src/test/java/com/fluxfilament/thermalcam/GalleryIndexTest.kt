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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryIndexTest {

    private fun top(name: String) = StoredFile(name, "top/$name", inRaw = false)
    private fun raw(name: String) = StoredFile(name, "raw/$name", inRaw = true)

    private fun full(base: String) = listOf(
        top("$base.png"), raw("$base.png"), raw("$base.pgm"), raw("$base.json"), raw("$base-visible.jpg"),
    )

    @Test
    fun allFilesOfAShotMakeOneItem() {
        val item = GalleryIndex.group(full("flir-20261220-183005")).single()
        assertEquals("flir-20261220-183005", item.base)
        assertEquals("the card, not the raw picture", top("flir-20261220-183005.png"), item.picture)
        assertEquals(raw("flir-20261220-183005.pgm"), item.counts)
        assertEquals(raw("flir-20261220-183005.json"), item.markup)
        assertEquals(raw("flir-20261220-183005-visible.jpg"), item.visible)
        assertEquals(5, item.files.size)
        assertEquals("20261220", item.day)
    }

    @Test
    fun theNewestExtraCardIsShownAndAllBelongToTheShot() {
        val base = "flir-20261220-183005"
        val cards = listOf(top("$base-card-20261222-080000.png"), top("$base-card-20261221-090000.png"))
        val item = GalleryIndex.group(cards + full(base)).single()
        assertEquals("$base-card-20261222-080000.png", item.picture!!.name)
        assertEquals(7, item.files.size)
    }

    @Test
    fun namesTheSaverGivesAreRecognised() {
        val at = java.util.Date(1_797_787_805_000L)
        val png = SnapshotSaver.nameFor(at)
        val base = png.removeSuffix(".png")
        val names = listOf(SnapshotSaver.markupName(png), SnapshotSaver.visibleName(png), "$base.pgm").map(::raw) +
            listOf(png, SnapshotSaver.extraCardName(base, at)).map(::top)
        assertEquals(names.size, GalleryIndex.group(names).single().files.size)
    }

    @Test
    fun twoShotsInOneSecondStayTwo() {
        val items = GalleryIndex.group(
            listOf(
                top("flir-20261220-183005.png"), top("flir-20261220-183005 (1).png"),
                raw("flir-20261220-183005.pgm"), raw("flir-20261220-183005 (1).pgm"),
                raw("flir-20261220-183005-visible (1).jpg"),
            )
        )
        assertEquals(2, items.size)
        assertEquals("flir-20261220-183005 (1)", items[0].base)
        assertEquals("flir-20261220-183005-visible (1).jpg", items[0].visible!!.name)
        assertNull(items[1].visible)
    }

    @Test
    fun otherFilesArePassedOver() {
        val others = listOf(
            "holiday.png", "flir-2026.png", "flir-20261220-183005.gif", "flir-20261220-183005.csv",
            "flir-20261220-183005-visible.png", "flir-20261220-183005-0001.pgm", "xflir-20261220-183005.png", ".nomedia",
        ).flatMap { listOf(top(it), raw(it)) }
        assertTrue(GalleryIndex.group(others).isEmpty())
    }

    @Test
    fun aShotWithPartOfItsFiles() {
        val card = GalleryIndex.group(listOf(top("flir-20261001-100000.png"))).single()
        assertNull(card.counts)
        val bare = GalleryIndex.group(listOf(raw("flir-20261001-100000.png"), raw("flir-20261001-100000.pgm"))).single()
        assertEquals("raw/flir-20261001-100000.png", bare.picture!!.id)
        val countsOnly = GalleryIndex.group(listOf(raw("flir-20261001-100000.pgm"))).single()
        assertNull(countsOnly.picture)
        assertTrue("a leftover markup is not a snapshot", GalleryIndex.group(listOf(raw("flir-20261001-100000.json"))).isEmpty())
    }

    @Test
    fun newestFirstWithAHeadingForEachDay() {
        val bases = listOf(
            "flir-20261219-120000", "flir-20261220-080000", "flir-20261220-183005", "flir-20261220-090000", "flir-20261220-100000",
        )
        val items = GalleryIndex.group(bases.flatMap(::full))
        assertEquals(bases.sortedDescending(), items.map { it.base })
        val rows = GalleryIndex.rows(items, 3)
        assertEquals(
            listOf("20261220", 3, 1, "20261219", 1),
            rows.map { if (it is GalleryRow.Day) it.day else (it as GalleryRow.Items).items.size },
        )
    }
}
