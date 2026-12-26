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
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.EditText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The shutter writes the snapshot's markup and its visible photo beside the counts,
 * under the same base name: the markup as the screen had it, the photo byte for byte
 * as the camera sent it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
class SnapshotFilesFlowTest {

    /** What was written, by the name MediaStore was asked to give it. */
    private val written = linkedMapOf<Uri, ByteArrayOutputStream>()

    // Keys as MainActivity stores them; its constants are private.
    private val prefs get() =
        RuntimeEnvironment.getApplication().getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE)

    @Before
    fun catchFiles() {
        prefs.edit()
            .putBoolean("hintDragSpot", true)
            .putBoolean("hintDragArea", true)
            .putBoolean("hintDragLine", true)
            // A screen with something of everything on it.
            .putInt("spots", 3)
            .putBoolean("areasOn", true)
            .putInt("areaCount", 1)
            .putBoolean("lineProfile", true)
            .putBoolean("extremes", true)
            .putString("palette", Palette.RAINBOW.name)
            .putBoolean("isothermOn", true)
            .putInt("isothermC", 40)
            .putString("isothermMode", IsothermMode.BETWEEN.name)
            .putInt("isothermC2", 55)
            .putBoolean("rangeFixed", true)
            .putInt("rangeLow", 10)
            .putInt("rangeHigh", 50)
            .putString(TempUnit.PREF, TempUnit.FAHRENHEIT.name)
            .commit()
        val resolver = shadowOf(RuntimeEnvironment.getApplication().contentResolver)
        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            MediaStore.Files.getContentUri("external"),
        )
        for (collection in collections) {
            for (id in 1..40) {
                val uri = Uri.withAppendedPath(collection, id.toString())
                resolver.registerOutputStreamSupplier(uri) { ByteArrayOutputStream().also { written[uri] = it } }
            }
        }
    }

    private fun start(frame: ThermalFrame): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        FakeCamera.attach(activity, frame)
        shadowOf(Looper.getMainLooper()).idle()
        return activity
    }

    private fun shoot(a: MainActivity, note: String? = null) {
        a.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        if (note != null) {
            a.findViewById<EditText>(R.id.noteText).setText(note)
            a.findViewById<View>(R.id.noteSave).performClick()
        } else {
            a.findViewById<View>(R.id.noteSkip).performClick()
        }
    }

    /** Waits for the save thread's toast, then names every file it wrote. */
    @Suppress("DEPRECATION") // insertStatements: the only record of the names asked for
    private fun files(): Map<String, Pair<String, ByteArray>> {
        val deadline = System.currentTimeMillis() + 10_000
        while (ShadowToast.getTextOfLatestToast() == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val toast = ShadowToast.getTextOfLatestToast()
        assertNotNull("nothing was saved", toast)
        assertTrue("save failed: $toast", toast.startsWith("Снимок сохранён"))
        val resolver = shadowOf(RuntimeEnvironment.getApplication().contentResolver)
        // Without a provider, inserts hand out /1, /2, ... from one counter, in order;
        // match them back up. The card and the raw picture share a name (they differ
        // by folder), so only the last of the two is kept: these tests do not need them.
        val out = linkedMapOf<String, Pair<String, ByteArray>>()
        for ((index, insert) in resolver.insertStatements.withIndex()) {
            val uri = Uri.withAppendedPath(insert.uri, (index + 1).toString())
            val name = insert.contentValues.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
            val path = insert.contentValues.getAsString(MediaStore.MediaColumns.RELATIVE_PATH)
            val bytes = written[uri]?.toByteArray() ?: continue
            out[name] = path to bytes
        }
        return out
    }

    private fun Map<String, Pair<String, ByteArray>>.base(): String =
        keys.single { it.endsWith(".pgm") }.removeSuffix(".pgm")

    @Test
    fun theMarkupGoesBesideTheCountsAndSaysWhatWasOnScreen() {
        val a = start(ScreenshotTest.scene())
        shoot(a, "Щиток в подвале")
        val files = files()
        val base = files.base()
        val (countsPath, _) = files.getValue("$base.pgm")
        val (markupPath, json) = files.getValue("$base.json")
        assertEquals("beside the counts", countsPath, markupPath)

        val markup = SnapshotMarkup.parse(String(json, Charsets.UTF_8))
        assertNotNull("not readable: ${String(json, Charsets.UTF_8)}", markup)
        val expectedSpots = SpotMeter().apply { setCount(3) }.positions()
        val line = LineProfile()
        assertEquals(
            SnapshotMarkup(
                spots = expectedSpots,
                areas = MeasureAreas().apply { setCount(1) }.positions(),
                line = line.start to line.end,
                extremes = true,
                isotherm = IsothermMarkup(true, IsothermMode.BETWEEN, 40, 55, fusion = false),
                palette = Palette.RAINBOW,
                scale = ScaleMarkup(fixed = true, lowC = 10.0, highC = 50.0),
                photo = PhotoMarkup(0, fov = Compositor.DEFAULT_FOV_RATIO, offset = Compositor.DEFAULT_PARALLAX, across = 0f),
                unit = TempUnit.FAHRENHEIT,
                note = "Щиток в подвале",
            ),
            markup,
        )
        // An example for the journal.
        File("build/screenshots").apply { mkdirs() }.resolve("markup-example.json").writeBytes(json)
    }

    @Test
    fun theOverlayAtTheShotIsInTheMarkup() {
        val a = start(ScreenshotTest.scene())
        a.findViewById<View>(R.id.blendTool).performClick()
        shoot(a)
        val files = files()
        val markup = SnapshotMarkup.parse(String(files.getValue("${files.base()}.json").second, Charsets.UTF_8))!!
        assertEquals(Blend.DEFAULT_MIX, markup.photo!!.mix)
        assertEquals(100, markup.photo!!.curtain)
    }

    @Test
    fun aFrameWithoutAPhotoLeavesNoPhotoFile() {
        val a = start(ScreenshotTest.scene())
        shoot(a)
        val files = files()
        assertTrue(files.keys.toString(), files.keys.none { it.endsWith(".jpg") })
        assertTrue(files.keys.toString(), files.keys.any { it.endsWith(".json") })
    }

    @Test
    fun thePhotoIsTheCamerasOwnBytesMarkedWithItsOrientation() {
        val photo = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(90, 120, 60)) }
        val jpeg = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val scene = ScreenshotTest.scene()
        val frame = ThermalFrame(scene.width, scene.height, scene.raw, scene.min, scene.max, scene.status, jpeg.copyOf())
        val a = start(frame)
        shoot(a)
        val files = files()
        val base = files.base()
        val (photoPath, saved) = files.getValue("$base-visible.jpg")
        assertEquals("beside the counts", files.getValue("$base.pgm").first, photoPath)
        val exif = saved.size - jpeg.size
        assertArrayEquals(jpeg, saved.copyOfRange(0, 2) + saved.copyOfRange(2 + exif, saved.size))
        // What the platform's own reader makes of it: turned as the live view is.
        val expected = JpegOrientation.exifValue(ViewTransform.DEFAULT_ROTATION, prefs.getBoolean("mirrored", true))
        assertEquals(expected, ExifInterface(ByteArrayInputStream(saved)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        assertNotNull(BitmapFactory.decodeByteArray(saved, 0, saved.size))
    }

    @Test
    fun withTheIsothermOffItsThresholdsAreStillKept() {
        prefs.edit().putBoolean("isothermOn", false).putBoolean("lineProfile", false).commit()
        val a = start(ScreenshotTest.scene())
        shoot(a)
        val files = files()
        val markup = SnapshotMarkup.parse(String(files.getValue("${files.base()}.json").second, Charsets.UTF_8))!!
        assertEquals(IsothermMarkup(false, IsothermMode.BETWEEN, 40, 55, false), markup.isotherm)
        assertEquals(null, markup.line)
        assertEquals(null, markup.note)
    }
}
