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
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en")
class SnapshotReportTest {

    private val planck = Planck.DEVELOPMENT_UNIT.copy(emissivity = 0.80, reflectedTemperature = 10 + 273.15)

    private val markup = SnapshotMarkup(
        spots = listOf(Spot(0.25f, 0.25f), Spot(0.7f, 0.5f)),
        areas = listOf(Area(0.1f, 0.1f, 0.4f, 0.4f)),
        line = Spot(0.1f, 0.9f) to Spot(0.9f, 0.9f),
        extremes = true,
        isotherm = IsothermMarkup(on = true, mode = IsothermMode.BETWEEN, c = 35, secondC = 45, fusion = false),
        scale = ScaleMarkup(fixed = true, lowC = 12.0, highC = 48.0),
        photo = PhotoMarkup(0, 100, 1f, 0f, 0f),
        note = "Fuse box, cellar",
        place = 52.5208 to 13.4094,
    )

    /** Blue where the sensor's left is, red on its right. */
    private val photo: ByteArray by lazy {
        val b = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(Color.rgb(20, 40, 200))
            drawRect(320f, 0f, 640f, 480f, Paint().apply { color = Color.rgb(200, 30, 20) })
        }
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
    }

    private fun snapshot(markup: SnapshotMarkup?, visible: ByteArray? = photo, meta: Map<String, String> = emptyMap()): OpenedSnapshot {
        val s = ScreenshotTest.scene()
        val pgm = RawCounts.encode(
            s.width, s.height, s.raw, planck,
            mapOf("taken_at" to "2026-12-20T18:30:05+01:00", "rotation" to "90", "mirrored" to "false", "lepton" to "2.5") + meta,
        )
        return SnapshotFiles.assemble("flir-20261220-183005", pgm, markup?.encode()?.toByteArray(), visible)
    }

    private fun report(
        vararg shots: OpenedSnapshot, title: String = "House", withPlace: Boolean = false,
        withPhotos: Boolean = true, unit: TempUnit = TempUnit.CELSIUS,
    ): String = StringWriter().also { out ->
        SnapshotReport(RuntimeEnvironment.getApplication(), unit, title, withPlace, withPhotos, "0.5.0").write(shots.size, out) { shots[it] }
    }.toString()

    private fun keep(name: String, html: String) =
        File("build/reports-html").apply { mkdirs() }.resolve(name).writeText(html)

    private fun attribute(html: String, name: String) = Regex(" $name=\"([^\"]*)\"").find(html)!!.groupValues[1]

    private fun pictures(html: String): List<Bitmap> =
        Regex("src=\"data:image/[a-z]+;base64,([^\"]+)\"").findAll(html)
            .map { m -> Base64.decode(m.groupValues[1], Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
            .toList()

    @Test
    fun theTablesSayWhatTheToolsRead() {
        val s = snapshot(markup)
        val html = report(s)
        val frame = ThermalFrame(80, 60, s.counts.raw, 0, 0, FrameStatus("{}"), null)
        val r = Readings(RuntimeEnvironment.getApplication(), planck, TempUnit.CELSIUS, java.util.Locale.ENGLISH)
        for (label in r.spots(frame, markup.spots, false)) {
            assertTrue(label.text, html.contains("<th>Spot ${label.number}</th><td>${label.text}</td>"))
        }
        val area = r.areas(frame, markup.areas).single().text.lines().map { it.substringAfter(' ') }
        assertTrue(html.contains("<th>Area 1 (A1)</th><td>${area[0]}</td><td>${area[1]}</td><td>${area[2]}</td>"))
        val line = r.line(frame, markup.line!!.first, markup.line!!.second).text.lines().map { it.substringAfter(' ') }
        assertTrue(html.contains("<th>Measuring line</th><td>${line[0]}</td><td>${line[1]}</td><td>${line[2]}</td>"))
        assertTrue(html.contains("Emissivity 0.80"))
        keep("one.html", html)
        keep("three.html", report(s, snapshot(markup.copy(note = "Radiator", photo = markup.photo!!.copy(mix = 50))), snapshot(null)))
    }

    @Test
    fun underThePointerIsWhatASpotReadsThere() {
        val html = report(snapshot(markup))
        val width = attribute(html, "data-w").toInt()
        val t = attribute(html, "data-t").split(' ')
        assertEquals(60, width)
        assertEquals(80 * 60, t.size)
        // Turned by 90 degrees: the sensor's u runs down the picture, its v from right to left.
        val spot = markup.spots[1]
        val value = t[(spot.u * 80).toInt() * width + (59 - (spot.v * 60).toInt())].toInt() / 10.0
        assertTrue("$value", html.contains("<th>Spot 2</th><td>$value°C</td>"))
    }

    @Test
    fun thePhotoLiesTheWayTheHeatDoes() {
        val (heat, visible) = pictures(report(snapshot(markup)))
        assertTrue(heat.height > heat.width && visible.height > visible.width)
        val top = visible.getPixel(visible.width / 2, visible.height / 5)
        val bottom = visible.getPixel(visible.width / 2, visible.height * 4 / 5)
        assertTrue(Color.blue(top) > 150 && Color.red(bottom) > 150)
    }

    @Test
    fun aSnapshotWithoutMarkupOrPhotoStillMakesAReport() {
        val html = report(snapshot(null, visible = null))
        assertEquals(1, pictures(html).size)
        assertFalse(html.contains("Spot 1"))
        assertTrue(html.contains("<th>Whole picture</th>"))
        assertEquals("a photo that does not decode is left out", 1, pictures(report(snapshot(markup, ByteArray(40)))).size)
    }

    @Test
    fun thePlaceIsThereOnlyWhenAskedFor() {
        assertFalse(report(snapshot(markup)).contains("52.5208"))
        assertTrue(report(snapshot(markup), withPlace = true).contains("52.5208, 13.4094"))
        val old = snapshot(null, meta = mapOf("latitude" to "52.5208", "longitude" to "13.4094"))
        assertFalse(report(old).contains("52.5208"))
        assertTrue(report(old, withPlace = true).contains("52.5208, 13.4094"))
    }

    @Test
    fun whatPeopleTypeStaysText() {
        val evil = "</title><script>alert(1)</script>\"'&"
        val html = report(snapshot(markup.copy(note = evil)), snapshot(markup), title = evil)
        assertEquals("the page's own one", 1, Regex("<script").findAll(html).count())
        assertFalse(html.contains("alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;&quot;&#39;&amp;"))
    }

    @Test
    fun theReflectedTemperatureIsNamedAlsoAtItsDefault() {
        val html = report(snapshot(markup.copy(reflectedC = Materials.DEFAULT_REFLECTED_C)))
        assertTrue(html.contains("Reflected temperature ${Materials.DEFAULT_REFLECTED_C} °C"))
    }

    @Test
    fun theSettingsAndDatesAreInWords() {
        val mixed = markup.copy(photo = markup.photo!!.copy(mix = 41))
        val html = report(snapshot(mixed, meta = mapOf("mirrored" to "true")))
        assertTrue(
            html.contains(
                "Emissivity 0.80 · Reflected temperature 10 °C · Marked green: from 35 °C to 45 °C · " +
                    "Visible photo mixed in, 41 % · Sensor 80×60 pixels</p>",
            ),
        )
        assertTrue(html, Regex("""<p class="when">\d{1,2} Dec 2026, \d\d:\d\d</p>""").containsMatchIn(html))
        for (shorthand in listOf("MIRROR", "FIXED", "LEPTON", "IR ")) assertFalse(shorthand, html.contains(">$shorthand") || html.contains("· $shorthand"))
    }

    @Test
    fun withoutAPhotoTheReadingsGoBesideThePicture() {
        val html = report(snapshot(markup), withPhotos = false)
        keep("alone.html", html)
        assertTrue(html.contains("<div class=\"alone\">"))
        assertFalse(report(snapshot(markup)).contains("<div class=\"alone\">"))
        assertEquals("every block closed", Regex("<div").findAll(html).count(), Regex("</div>").findAll(html).count())
    }

    @Test
    fun thePhotosCanBeLeftOut() {
        val mixed = snapshot(markup.copy(photo = markup.photo!!.copy(mix = 100)))
        val only = pictures(report(mixed, withPhotos = false)).single()
        val top = only.getPixel(only.width / 2, only.height / 20)
        assertTrue("one mixed in stays", Color.blue(top) > 150)
    }

    @Test
    fun nothingIsFetchedFromOutside() {
        val html = report(snapshot(markup), snapshot(markup))
        assertFalse(Regex("https?://|//[a-z]").containsMatchIn(html.replace(Regex("base64,[^\"]+"), "")))
        assertTrue(html.contains("default-src 'none'"))
    }

    @Test
    @Config(qualifiers = "ru")
    fun russianAndFahrenheit() {
        val html = report(snapshot(markup), unit = TempUnit.FAHRENHEIT)
        assertTrue(html.contains("<html lang=\"ru"))
        assertTrue(html.contains("<th>Точка 1</th>"))
        assertEquals("°F", attribute(html, "data-unit"))
        assertEquals(",", attribute(html, "data-point"))
        assertFalse(html.replace(Regex("base64,[^\"]+"), "").contains("°C"))
        keep("ru.html", report(snapshot(markup), snapshot(markup.copy(note = "Радиатор"))))
    }
}
