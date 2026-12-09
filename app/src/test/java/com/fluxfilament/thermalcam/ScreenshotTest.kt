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
import android.graphics.Canvas
import android.os.Looper
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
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
 * The manifest locks the activity to portrait, so there is no landscape picture. Until
 * the camera can be faked, the live screen shows the frame veiled under the "no
 * camera" hint, exactly as a phone does with the camera unplugged.
 *
 * They assert only that the window drew something, so a picture that looks wrong does
 * not fail the build: there is no reference image to compare against yet. What they do
 * catch is a screen that crashes on start or on its first frame.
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
    fun palettes() {
        val frame = scene()
        val renderer = ThermalRenderer()
        for (palette in Palette.entries) {
            renderer.palette = palette
            save(renderer.render(frame), "palette-${palette.name.lowercase()}")
        }
    }

    private fun shootLive(name: String) {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.onFrame(scene())
        shadowOf(Looper.getMainLooper()).idle()
        val root = activity.window.decorView
        assertTrue("window was not laid out", root.width > 0 && root.height > 0)
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        save(bitmap, name)
    }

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
