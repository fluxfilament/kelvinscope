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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.widget.ScrollView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.hypot

/**
 * Pictures of the real screens, for looking at rather than for asserting on.
 *
 * A change to what the app draws can only be judged by eye, and the phone is not
 * always at hand: the work is often done on a server with no device attached. These
 * tests start [MainActivity] under Robolectric, feed it a synthetic sensor frame the
 * way the camera would, and write what the window draws to
 * `app/build/screenshots/<name>.png`. Open the files to see the result.
 *
 * The manifest locks the activity to portrait, so there is no landscape picture.
 *
 * The camera is faked from the test side: [FakeCamera] marks the activity's
 * [FlirOneCamera] as running and reports the sensor's geometry, which is all the
 * screen asks before it drops the "no camera" hint. Nothing in `main` knows about it,
 * so the app on a phone behaves exactly as before.
 *
 * They assert only that the window drew something and that the live screen is not
 * veiled, so a picture that looks wrong does not fail the build: there is no reference
 * image to compare against yet. What they do catch is a screen that crashes on start
 * or on its first frame.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun liveScreenEnglish() = shootLive("live-en")

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
    fun liveScreenRussian() = shootLive("live-ru")

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun liveScreenLight() {
        prefs().edit().putString("theme", "light").commit()
        shootLive("live-light-en")
    }

    /**
     * The live screen with the system font at 130 %. The readings drawn on the picture
     * must grow with it like the rest of the screen does, so the same screen is
     * started at 100 % first to have something to compare against.
     */
    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun liveScreenLargeFont() {
        enableOverlays()
        val normal = startWithCamera().findViewById<ThermalView>(R.id.thermalView).readingTextSize
        RuntimeEnvironment.setFontScale(1.3f)
        shootLive("live-font130-en")
        val large = lastLive!!.findViewById<ThermalView>(R.id.thermalView).readingTextSize
        assertTrue("readings on the picture did not grow: $normal -> $large", large > normal * 1.2f)
        assertEquals(1, lastLive!!.findViewById<android.widget.TextView>(R.id.mirrorLabel).lineCount)
    }

    /** German has the longest tool caption (SPIEGEL): it must stay on one line. */
    @Test
    @Config(qualifiers = "de-w400dp-h860dp-port-xhdpi")
    fun liveScreenLargeFontGerman() {
        RuntimeEnvironment.setFontScale(1.3f)
        shootLive("live-font130-de")
        assertEquals(1, lastLive!!.findViewById<android.widget.TextView>(R.id.mirrorLabel).lineCount)
    }

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun settingsEnglish() = shootScreen("settings-en")

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
    fun settingsRussian() = shootScreen("settings-ru")

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun logEnglish() = shootScreen("log-en", R.id.rowLog)

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
    fun logRussian() = shootScreen("log-ru", R.id.rowLog)

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun fovEnglish() = shootScreen("fov-en", R.id.rowFov)

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
    fun fovRussian() = shootScreen("fov-ru", R.id.rowFov)

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun calibrationEnglish() = shootScreen("calibration-en", R.id.rowCalibration)

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
    fun calibrationRussian() = shootScreen("calibration-ru", R.id.rowCalibration)

    /**
     * The isotherm between 30 and 80 °C on a scene whose window tops out near 60: the
     * low threshold is a line on the scale, the high one an arrow at the hot end.
     */
    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun liveIsothermBetween() {
        enableOverlays()
        prefs().edit()
            .putString("isothermMode", "BETWEEN")
            .putInt("isothermC", 30)
            .putInt("isothermC2", 80)
            .commit()
        save(draw(startWithCamera()), "live-isotherm-between-en")
    }

    /** The same marks on saved cards: above 40 °C, and between 30 and 80 in °F. */
    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun cardIsotherm() {
        val context = RuntimeEnvironment.getApplication()
        val planck = Planck.DEVELOPMENT_UNIT
        val frame = scene()
        val renderer = ThermalRenderer()
        val window = ContrastRange(frame.min.toFloat(), frame.max.toFloat())
        for ((name, iso, unit) in listOf(
            Triple("card-isotherm-above", Isotherm(IsothermMode.ABOVE, 40, 0), TempUnit.CELSIUS),
            Triple("card-isotherm-between-f", Isotherm(IsothermMode.BETWEEN, 30, 80), TempUnit.FAHRENHEIT),
        )) {
            renderer.isotherm = iso.rawBand(planck::celsiusToRaw)
            renderer.fixedRange = window
            val card = SnapshotCard.render(
                context,
                CardScene(
                    picture = renderer.render(frame),
                    rotation = 0,
                    mirrored = false,
                    spots = emptyList(),
                    palette = renderer.palette,
                    window = window,
                    planck = planck,
                    geometry = null,
                    blend = Blend.THERMAL,
                    rangeFixed = true,
                    takenAt = java.util.Date(0),
                    unit = unit,
                    isotherm = iso,
                ),
            )
            save(card, name)
        }
    }

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun palettes() {
        val frame = scene()
        val renderer = ThermalRenderer()
        for (palette in Palette.entries) {
            renderer.palette = palette
            save(renderer.render(frame), "palette-${palette.name.lowercase()}")
        }
    }

    private fun shootLive(name: String) {
        enableOverlays()
        val activity = startWithCamera()
        assertEquals(
            "the live screen still says why it is empty",
            View.GONE, activity.findViewById<View>(R.id.emptyHint).visibility,
        )
        assertFalse(
            "the live picture is still veiled",
            activity.findViewById<ThermalView>(R.id.thermalView).stale,
        )
        save(draw(activity), name)
        lastLive = activity
    }

    private var lastLive: MainActivity? = null

    /** All six modes as settings from before the switches kept them: every one on. */
    private fun modesOnTheOldWay() {
        prefs().edit()
            .putInt("areaCount", 2)
            .putInt("isothermC", 40)
            .putString("isothermMode", "BETWEEN")
            .putString("alarmMode", "MAX_ABOVE")
            .putInt("moistureLimit", 80)
            .putInt("insulationIndex", 70)
            .commit()
    }

    /** Settings scrolled so that the row [id] is at the top. */
    private fun shootSettingsAt(name: String, id: Int, timelapseOn: Boolean = false, open: Boolean = false) {
        val activity = startWithCamera()
        activity.findViewById<View>(R.id.settingsButton).performClick()
        if (timelapseOn) activity.findViewById<View>(R.id.rowTimelapse).performClick()
        FakeCamera.frame(activity, scene())
        shadowOf(Looper.getMainLooper()).idle()
        if (open) {
            // The row's own screen, scrolled to its list of materials.
            activity.findViewById<View>(id).performClick()
            FakeCamera.frame(activity, scene())
            save(draw(activity), "$name-1")
            shadowOf(Looper.getMainLooper()).idle()
            var m: View = activity.findViewById(R.id.materialRows)
            var y = 0
            while (m.parent !is ScrollView) {
                y += m.top
                m = m.parent as View
            }
            (m.parent as ScrollView).scrollTo(0, y + m.top - 200)
            save(draw(activity), "$name-2")
            return
        }
        var v: View = activity.findViewById(id)
        var y = 0
        while (v.parent !is ScrollView) {
            y += v.top
            v = v.parent as View
        }
        (v.parent as ScrollView).scrollTo(0, y + v.top)
        save(draw(activity), name)
    }

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun modesOffEnglish() {
        shootSettingsAt("modes-off-1-en", R.id.rowAreas)
        shootSettingsAt("modes-off-2-en", R.id.rowIsotherm)
    }

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
    fun modesOffRussian() {
        shootSettingsAt("modes-off-1-ru", R.id.rowAreas)
        shootSettingsAt("modes-off-2-ru", R.id.rowIsotherm)
    }

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun modesOnEnglish() {
        modesOnTheOldWay()
        shootSettingsAt("modes-on-1-en", R.id.rowAreas, timelapseOn = true)
        shootSettingsAt("modes-on-2-en", R.id.rowIsotherm)
        shootSettingsAt("modes-on-3-en", R.id.rowMoisture)
    }

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
    fun modesOnRussian() {
        modesOnTheOldWay()
        shootSettingsAt("modes-on-1-ru", R.id.rowAreas, timelapseOn = true)
        shootSettingsAt("modes-on-2-ru", R.id.rowIsotherm)
        shootSettingsAt("modes-on-3-ru", R.id.rowMoisture)
    }

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun emissivityEnglish() = shootSettingsAt("emissivity-en", R.id.rowEmissivity, open = true)

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
    fun emissivityRussian() = shootSettingsAt("emissivity-ru", R.id.rowEmissivity, open = true)

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun dragHintEnglish() {
        val activity = startWithCamera(hints = true)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.dragHint).visibility)
        save(draw(activity), "drag-hint-en")
    }

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun rangeSheetEnglish() {
        val activity = startWithCamera()
        activity.findViewById<View>(R.id.rangeHighButton).performClick()
        save(draw(activity), "range-sheet-en")
    }

    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun noCameraEnglish() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertFalse("the shutter works without a frame", activity.findViewById<View>(R.id.shutterButton).isEnabled)
        save(draw(activity), "no-camera-en")
    }

    /**
     * The log's graph across the top with three spots, two of whose lines end almost
     * together: their numbers must stand apart, each in its line's colour. The run
     * is made up and handed to the view, since a real one takes minutes of frames.
     */
    @Test
    @Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
    fun logGraphEnglish() {
        val activity = startWithCamera()
        val n = 120
        fun run(f: (Float) -> Float) = FloatArray(n) { f(it / (n - 1f)) }
        val trend = arrayOfNulls<FloatArray>(TrendBuffer.SERIES)
        trend[0] = run { 50f + 10f * it }
        trend[1] = run { 8f }
        trend[2] = run { 18f + 3f * it }
        trend[3] = run { 26f - 4.6f * it }
        trend[4] = run { 30f + 12f * it * it }
        val view = activity.findViewById<ThermalView>(R.id.thermalView)
        view.trend = trend
        view.invalidate()
        save(draw(activity), "log-graph-en")
    }

    /** Settings, then the row [row] leads to if there is one, with frames coming in. */
    private fun shootScreen(name: String, row: Int? = null) {
        val activity = startWithCamera()
        activity.findViewById<View>(R.id.settingsButton).performClick()
        if (row != null) activity.findViewById<View>(row).performClick()
        // A screen that shows the picture redraws it from the next frame.
        FakeCamera.frame(activity, scene())
        save(draw(activity), name)
    }

    /**
     * The "drag it" hints are marked as seen unless [hints]: shown once on a first
     * frame, they would otherwise sit over the bottom of every live picture here.
     */
    private fun startWithCamera(hints: Boolean = false): MainActivity {
        if (!hints) {
            prefs().edit()
                .putBoolean("hintDragSpot", true)
                .putBoolean("hintDragArea", true)
                .putBoolean("hintDragLine", true)
                .commit()
        }
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        FakeCamera.attach(activity, scene())
        return activity
    }

    private fun draw(activity: MainActivity): Bitmap {
        shadowOf(Looper.getMainLooper()).idle()
        val root = activity.window.decorView
        assertTrue("window was not laid out", root.width > 0 && root.height > 0)
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        return bitmap
    }

    /**
     * Turns on everything the live screen can draw over the picture: the Max/Min
     * markers, one measuring area, the line and an isotherm above 40 °C, which
     * catches the mug and nothing else. The keys are [MainActivity]'s preference
     * names, which are private to it, so they are spelled out here.
     */
    private fun enableOverlays() {
        prefs().edit()
            .putBoolean("extremes", true)
            .putInt("areaCount", 1)
            .putBoolean("lineProfile", true)
            .putInt("isothermC", 40)
            .commit()
    }

    private fun prefs() = RuntimeEnvironment.getApplication()
        .getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE)

    private fun save(bitmap: Bitmap, name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // A blank picture would pass every other check here, so look for at least two
        // different colours before calling it a screenshot.
        val first = bitmap.getPixel(0, 0)
        var varied = false
        loop@ for (y in 0 until bitmap.height step 7) for (x in 0 until bitmap.width step 7) {
            if (bitmap.getPixel(x, y) != first) { varied = true; break@loop }
        }
        assertTrue("$name is a single colour", varied)
    }

    companion object {
        /**
         * An 80x60 room scene with a known layout: a wall at about 20 °C warming
         * towards the bottom, a hot mug at 60 °C right of centre and a cold window
         * at 8 °C top left - enough contrast to show the palette, the markers and the
         * scale at once.
         */
        fun scene(): ThermalFrame {
            val planck = Planck.DEVELOPMENT_UNIT
            val w = 80
            val h = 60
            val raw = IntArray(w * h) { i ->
                val x = i % w
                val y = i / w
                val celsius = when {
                    hypot((x - 52).toDouble(), (y - 34).toDouble()) < 7 -> 60.0
                    x in 6..24 && y in 5..20 -> 8.0
                    else -> 18.0 + 5.0 * y / h + 1.5 * x / w
                }
                planck.celsiusToRaw(celsius).toInt()
            }
            return ThermalFrame(w, h, raw, raw.min(), raw.max(), FrameStatus("{}"), jpeg = null)
        }
    }
}
