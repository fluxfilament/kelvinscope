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
import android.net.Uri
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Switch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The shutter asks for a note, and what is answered ends up on the card and in both
 * pictures - or nowhere, when there is none. The files are caught where MediaStore
 * would have written them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
class SnapshotNoteFlowTest {

    private val written = linkedMapOf<Uri, ByteArrayOutputStream>()

    @Before
    fun catchFiles() {
        RuntimeEnvironment.getApplication().getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE).edit()
            .putBoolean("hintDragSpot", true)
            .putBoolean("hintDragArea", true)
            .putBoolean("hintDragLine", true)
            .commit()
        // Without a provider behind it, an insert hands out content://.../1, /2 and so
        // on, counting afresh in every test; a stream waits behind each of them.
        val resolver = shadowOf(RuntimeEnvironment.getApplication().contentResolver)
        for (collection in listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Downloads.EXTERNAL_CONTENT_URI)) {
            for (id in 1..20) {
                val uri = Uri.withAppendedPath(collection, id.toString())
                resolver.registerOutputStreamSupplier(uri) { ByteArrayOutputStream().also { written[uri] = it } }
            }
        }
    }

    private fun start(): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        FakeCamera.attach(activity, ScreenshotTest.scene())
        shadowOf(Looper.getMainLooper()).idle()
        return activity
    }

    private fun MainActivity.noteShown() = findViewById<View>(R.id.noteLayer).visibility == View.VISIBLE

    /** Waits for the save thread's toast, then hands back the files it wrote. */
    private fun files(): List<ByteArray> {
        val deadline = System.currentTimeMillis() + 10_000
        while (ShadowToast.getTextOfLatestToast() == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val toast = ShadowToast.getTextOfLatestToast()
        assertNotNull("nothing was saved", toast)
        assertTrue("save failed: $toast", toast.startsWith("Снимок сохранён"))
        return written.values.map { it.toByteArray() }.filter { it.isNotEmpty() }
    }

    private fun List<ByteArray>.pngs() = filter { it.size > 8 && it[1] == 'P'.code.toByte() && it[2] == 'N'.code.toByte() }
    private fun List<ByteArray>.counts() = single { it[0] == 'P'.code.toByte() && it[1] == '5'.code.toByte() }

    @Test
    fun theShutterAsksForANoteBeforeWritingAnything() {
        val a = start()
        a.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(a.noteShown())
        assertTrue("written before the note", written.values.all { it.size() == 0 })
    }

    @Test
    fun aNoteGoesOnTheCardAndIntoBothPictures() {
        val a = start()
        a.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        a.findViewById<EditText>(R.id.noteText).setText("  Дача,\nсеверная стена ")
        a.findViewById<View>(R.id.noteSave).performClick()
        assertFalse(a.noteShown())

        val files = files()
        val pngs = files.pngs()
        assertEquals("card and raw picture", 2, pngs.size)
        for (png in pngs) assertEquals("Дача, северная стена", PngText.read(png)[PngText.COMMENT])
        assertEquals("Дача, северная стена", RawCounts.decode(files.counts()).meta["note"])

        // The card is the larger of the two; keep it for looking at.
        val card = pngs.maxBy { it.size }
        File("build/screenshots").apply { mkdirs() }.resolve("card-note-ru.png").writeBytes(card)
    }

    @Test
    fun noNoteLeavesTheFilesWithoutText() {
        val a = start()
        a.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        a.findViewById<EditText>(R.id.noteText).setText("typed, then thought better of it")
        a.findViewById<View>(R.id.noteSkip).performClick()

        val files = files()
        val pngs = files.pngs()
        assertEquals(2, pngs.size)
        for (png in pngs) assertTrue(PngText.read(png).isEmpty())
        assertNull(RawCounts.decode(files.counts()).meta["note"])
        File("build/screenshots").apply { mkdirs() }.resolve("card-plain-ru.png").writeBytes(pngs.maxBy { it.size })
    }

    @Test
    fun backSavesTheShotWithoutANote() {
        val a = start()
        a.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        @Suppress("DEPRECATION")
        a.onBackPressed()
        assertFalse(a.noteShown())
        assertEquals(2, files().pngs().size)
    }

    @Test
    fun theSheetIsShownForTheEye() {
        val a = start()
        a.findViewById<View>(R.id.shutterButton).performClick()
        a.findViewById<EditText>(R.id.noteText).setText("Дача, северная стена")
        shadowOf(Looper.getMainLooper()).idle()
        val root = a.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        root.draw(android.graphics.Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("note-sheet-ru.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun askingIsOnByDefault() {
        val a = start()
        a.findViewById<View>(R.id.settingsButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(a.findViewById<Switch>(R.id.askNoteSwitch).isChecked)
    }

    @Test
    fun withAskingOffTheShutterSavesAtOnce() {
        val a = start()
        a.findViewById<View>(R.id.settingsButton).performClick()
        a.findViewById<View>(R.id.rowAskNote).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(a.findViewById<Switch>(R.id.askNoteSwitch).isChecked)
        @Suppress("DEPRECATION")
        a.onBackPressed()
        a.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("the sheet came up anyway", a.noteShown())
        val files = files()
        assertEquals(2, files.pngs().size)
        for (png in files.pngs()) assertTrue(PngText.read(png).isEmpty())
    }

    @Test
    fun theChoiceSurvivesARestart() {
        val a = start()
        a.findViewById<View>(R.id.settingsButton).performClick()
        a.findViewById<View>(R.id.rowAskNote).performClick()
        val again = start()
        assertFalse(again.findViewById<Switch>(R.id.askNoteSwitch).isChecked)
        again.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(again.noteShown())
        // The save thread left running would write into the next test's files.
        files()
    }

    @Test
    fun theSettingIsShownForTheEye() {
        val a = start()
        a.findViewById<View>(R.id.settingsButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val row = a.findViewById<View>(R.id.rowAskNote)
        // Scrolled so the row sits near the top, the way someone looking for it would see it.
        var top = 0
        var v: View = row
        while (v.parent !is ScrollView) {
            top += v.top
            v = v.parent as View
        }
        (v.parent as ScrollView).scrollTo(0, top + v.top - 200)
        shadowOf(Looper.getMainLooper()).idle()
        val root = a.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        root.draw(android.graphics.Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("settings-note-ru.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
