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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SnapshotMarkupTest {

    private val full = SnapshotMarkup(
        spots = listOf(Spot(0.5f, 0.5f), Spot(0.1234567f, 0.9f), Spot(0f, 1f)),
        areas = listOf(Area(0.1f, 0.2f, 0.4f, 0.55f)),
        line = Spot(0.2f, 0.5f) to Spot(0.8f, 0.3333333f),
        extremes = true,
        isotherm = IsothermMarkup(on = true, mode = IsothermMode.BETWEEN, c = -5, secondC = 40, fusion = true),
        palette = Palette.ARCTIC,
        scale = ScaleMarkup(fixed = false, lowC = 12.34, highC = 61.07),
        photo = PhotoMarkup(mix = 35, curtain = 60, fov = 0.77f, offset = 0.034f, across = -0.012f),
        unit = TempUnit.FAHRENHEIT,
        note = "Дача, \"северная\" стена \\ угол\tок",
        place = 52.5208 to -13.4094,
    )

    @Test
    fun everythingWrittenIsReadBack() {
        assertEquals(full, SnapshotMarkup.parse(full.encode()))
    }

    @Test
    fun aBareMarkupIsReadBackBare() {
        val bare = SnapshotMarkup()
        assertEquals(bare, SnapshotMarkup.parse(bare.encode()))
    }

    @Test
    fun aPhotoThatMakesNoSenseIsHeatAloneOrNothing() {
        fun photo(json: String) = SnapshotMarkup.parse(
            "{\"format\": \"kelvinscope-markup\", \"version\": 1, \"photo\": $json}",
        )!!.photo
        assertEquals(
            PhotoMarkup(0, 100, 0.77f, 0.1f, 0f),
            photo("{\"mix\": 101, \"curtain\": -1, \"fov\": 0.77, \"offset\": 0.1, \"across\": 0}"),
        )
        // A crop of nothing would put infinities into the drawing matrix.
        assertNull(photo("{\"mix\": 50, \"fov\": 0, \"offset\": 0.1, \"across\": 0}"))
        assertNull(photo("{\"mix\": 50, \"fov\": 0.77, \"offset\": 7, \"across\": 0}"))
        assertNull(photo("{\"mix\": 50}"))
        assertNull(photo("35"))
    }

    @Test
    fun anIsothermThatWasOffKeepsItsThresholds() {
        val off = SnapshotMarkup(isotherm = IsothermMarkup(false, IsothermMode.BELOW, 12, 60, false))
        assertEquals(off, SnapshotMarkup.parse(off.encode()))
    }

    @Test
    fun everyPaletteAndModeSurvives() {
        for (p in Palette.entries) for (m in IsothermMode.entries) {
            val markup = SnapshotMarkup(palette = p, isotherm = IsothermMarkup(true, m, 30, 35, false))
            assertEquals(markup, SnapshotMarkup.parse(markup.encode()))
        }
    }

    @Test
    fun controlCharactersAndNonLatinTextSurvive() {
        val markup = SnapshotMarkup(note = "a\u0001b\nc\r — ✓ 中文 🔥")
        assertEquals(markup, SnapshotMarkup.parse(markup.encode()))
    }

    @Test
    fun nothingIsNoMarkup() {
        assertNull(SnapshotMarkup.parse(null))
        assertNull(SnapshotMarkup.parse(""))
        assertNull(SnapshotMarkup.parse("   \n"))
    }

    @Test
    fun aFileCutShortAnywhereIsNoMarkupAndNeverThrows() {
        val text = full.encode()
        // The closing brace and newline are all that may go; anything more is broken.
        for (n in 0 until text.trimEnd().length) {
            assertNull("cut at $n", SnapshotMarkup.parse(text.substring(0, n)))
        }
    }

    @Test
    fun garbageIsNoMarkup() {
        for (junk in listOf("null", "[]", "42", "\"x\"", "{", "{}", "{\"format\": 1}", "<xml/>", "{\"a\":}", "[".repeat(10_000))) {
            assertNull(junk.take(20), SnapshotMarkup.parse(junk))
        }
    }

    @Test
    fun someoneElsesJsonIsNoMarkup() {
        assertNull(SnapshotMarkup.parse(full.encode().replace(SnapshotMarkup.FORMAT, "other-app")))
    }

    @Test
    fun anUnknownVersionIsNoMarkup() {
        assertNull(SnapshotMarkup.parse(full.encode().replace("\"version\": 1", "\"version\": 2")))
        assertNull(SnapshotMarkup.parse(full.encode().replace("\"version\": 1", "\"version\": \"1\"")))
        assertNull(SnapshotMarkup.parse(full.encode().replace("\"version\": 1,", "")))
    }

    @Test
    fun unknownFieldsFromALaterAppAreSkipped() {
        val later = full.encode().replaceFirst(
            "{\n",
            "{\n  \"tools\": [{\"kind\": \"ellipse\", \"at\": [1, 2.5e-3, null]}],\n  \"author\": {\"name\": \"x\", \"deep\": {\"deeper\": true}},\n",
        ).replace("\"u\": 0.5,", "\"u\": 0.5, \"label\": \"door\",")
        assertEquals(full, SnapshotMarkup.parse(later))
    }

    @Test
    fun valuesThatMakeNoSenseFallBackRatherThanFail() {
        val text = """
            {"format": "kelvinscope-markup", "version": 1,
             "spots": [{"u": 1.7, "v": -0.2}, {"u": "x", "v": 0.1}, 3],
             "areas": [{"left": 0.5, "top": 0.5, "right": 0.2, "bottom": 0.9}],
             "line": {"start": {"u": 0.1, "v": 0.1}},
             "isotherm": {"on": true, "mode": "sideways", "c": 10},
             "palette": "plaid", "unit": "K",
             "scale": {"fixed": true, "low_c": "cold"},
             "place": {"latitude": 123.0, "longitude": 0.0},
             "note": ""}
        """.trimIndent()
        val markup = SnapshotMarkup.parse(text)
        assertNotNull(markup)
        assertEquals(listOf(Spot(1f, 0f)), markup!!.spots)
        assertEquals(emptyList<Area>(), markup.areas)
        assertNull(markup.line)
        assertNull(markup.isotherm)
        assertEquals(Palette.IRON, markup.palette)
        assertEquals(TempUnit.CELSIUS, markup.unit)
        assertNull(markup.scale)
        assertNull(markup.place)
        assertNull(markup.note)
    }

    @Test
    fun noMoreToolsThanTheAppHolds() {
        val many = SnapshotMarkup(
            spots = List(20) { Spot(it / 20f, 0.5f) },
            areas = List(5) { Area(0.1f, 0.1f, 0.2f, 0.2f) },
        )
        val back = SnapshotMarkup.parse(many.encode())!!
        assertEquals(SpotMeter.MAX, back.spots.size)
        assertEquals(MeasureAreas.MAX, back.areas.size)
    }

    @Test
    fun aWindowThatIsNotANumberIsLeftOut() {
        val markup = SnapshotMarkup(scale = ScaleMarkup(false, Double.NaN, 30.0))
        assertNull(SnapshotMarkup.parse(markup.encode())!!.scale)
    }

    @Test
    fun theOutputIsPlainJsonForOtherTools() {
        val text = full.encode()
        assert(text.startsWith("{\n  \"format\": \"kelvinscope-markup\",\n  \"version\": 1,"))
        assert("\"palette\": \"arctic\"" in text)
        assert("\"unit\": \"F\"" in text)
        assert("\\\"северная\\\"" in text)
    }

    @Test
    fun anEditedSnapshotRemembersHowItWasTaken() {
        val shot = SnapshotMarkup(spots = listOf(Spot(0.5f, 0.5f)), note = "a \"b\"\n{", place = 1.5 to -2.25)
        val edited = shot.copy(note = null, emissivity = 0.8, reflectedC = -5, asShot = shot)
        assertEquals(edited, SnapshotMarkup.parse(edited.encode()))
        // One step back only, and values from a damaged file are dropped.
        assertEquals(edited, SnapshotMarkup.parse(edited.copy(asShot = shot.copy(asShot = shot)).encode()))
        val odd = SnapshotMarkup.parse(edited.encode().replace("0.8", "7.0").replace("-5,", "9999,"))!!
        assertEquals(null, odd.emissivity)
        assertEquals(null, odd.reflectedC)
    }
}
