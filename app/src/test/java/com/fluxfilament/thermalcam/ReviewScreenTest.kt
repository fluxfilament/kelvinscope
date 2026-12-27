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

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * A saved snapshot opened on its own screen: as it was taken when it has markup, with
 * the live tools when it has none, and the live screen untouched either way.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
class ReviewScreenTest {

    /** MediaStore and the system picker in one: files by id, found by name, and inserts kept. */
    class Media : ContentProvider() {
        class Entry(val name: String, val file: File, val path: String?)

        val entries = linkedMapOf<Long, Entry>()

        /** Refuses to be written to. */
        @Volatile
        var full = false

        fun put(name: String, bytes: ByteArray): Uri {
            val id = entries.size + 1L
            entries[id] = Entry(name, File.createTempFile("media", null).apply { writeBytes(bytes); deleteOnExit() }, null)
            return ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id)
        }

        override fun onCreate() = true

        override fun query(uri: Uri, p: Array<String>?, sel: String?, args: Array<String>?, sort: String?): Cursor {
            val columns = p ?: arrayOf(MediaStore.MediaColumns._ID)
            val found = if (args != null) {
                entries.filterValues { it.name == args[0] }
            } else {
                entries.filterKeys { it == ContentUris.parseId(uri) }
            }
            return MatrixCursor(columns).apply {
                for ((id, e) in found) {
                    addRow(columns.map { if (it == OpenableColumns.DISPLAY_NAME) e.name else id })
                }
            }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = entries.size + 1L
            entries[id] = Entry(
                values!!.getAsString(MediaStore.MediaColumns.DISPLAY_NAME),
                File.createTempFile("media", null).apply { deleteOnExit() },
                values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH),
            )
            return ContentUris.withAppendedId(uri, id)
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            if (full && mode != "r") throw java.io.FileNotFoundException("full") else ParcelFileDescriptor.open(entries.getValue(ContentUris.parseId(uri)).file, ParcelFileDescriptor.parseMode(mode))

        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 1
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun getType(uri: Uri): String? = null
    }

    private lateinit var media: Media

    private val prefs get() =
        RuntimeEnvironment.getApplication().getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE)

    private val planck = Planck.DEVELOPMENT_UNIT.copy(emissivity = 0.80, reflectedTemperature = 10 + 273.15)

    private val markup = SnapshotMarkup(
        spots = listOf(Spot(0.25f, 0.25f), Spot(0.7f, 0.5f)),
        areas = listOf(Area(0.1f, 0.1f, 0.4f, 0.4f)),
        line = Spot(0.1f, 0.9f) to Spot(0.9f, 0.9f),
        extremes = true,
        isotherm = IsothermMarkup(on = true, mode = IsothermMode.BETWEEN, c = 35, secondC = 45, fusion = false),
        palette = Palette.RAINBOW,
        scale = ScaleMarkup(fixed = true, lowC = 12.0, highC = 48.0),
        note = "Fuse box, cellar",
    )

    @Before
    fun setUp() {
        prefs.edit()
            .putBoolean("hintDragSpot", true).putBoolean("hintDragArea", true).putBoolean("hintDragLine", true)
            .putInt("spots", 3)
            .putFloat("emissivity", 0.95f)
            .commit()
        media = Robolectric.buildContentProvider(Media::class.java).create(MediaStore.AUTHORITY).get()
    }

    private fun pgm(): ByteArray {
        val scene = ScreenshotTest.scene()
        return RawCounts.encode(
            scene.width, scene.height, scene.raw, planck,
            mapOf("taken_at" to "2026-12-20T18:30:05+01:00", "rotation" to "90", "mirrored" to "false", "lepton" to "2.5"),
        )
    }

    private fun start(): MainActivity {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        FakeCamera.attach(a, ScreenshotTest.scene())
        return a
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun waitFor(what: String, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000
        while (!done() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            idle()
        }
        assertTrue("never happened: $what; last toast: ${ShadowToast.getTextOfLatestToast()}", done())
    }

    /** Settings, "Open a snapshot", and the picker's answer. */
    private fun MainActivity.pick(uri: Uri) {
        findViewById<View>(R.id.settingsButton).performClick()
        findViewById<View>(R.id.rowOpenSnapshot).performClick()
        val asked = shadowOf(this).nextStartedActivityForResult
        shadowOf(this).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(uri))
    }

    private fun MainActivity.shown(id: Int) = findViewById<View>(id).visibility == View.VISIBLE

    private fun MainActivity.open(uri: Uri) {
        pick(uri)
        waitFor("the snapshot screen") { shown(R.id.screenReview) }
    }

    private val MainActivity.picture get() = findViewById<ThermalView>(R.id.reviewPicture)
    private val MainActivity.livePicture get() = findViewById<ThermalView>(R.id.thermalView)
    private fun MainActivity.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun ThermalView.places() = spots.map { Spot(it.u, it.v) }

    @Suppress("DEPRECATION")
    private fun MainActivity.back() {
        onBackPressed()
        idle()
    }

    private fun MainActivity.answer(button: Int) {
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(button).performClick()
        idle()
    }

    private fun Media.text(name: String) = entries.values.single { it.name == name }.file.readText()

    /** "Save", and the thread behind it. */
    private fun MainActivity.save() {
        ShadowToast.reset()
        findViewById<View>(R.id.reviewCard).performClick()
        waitFor("the toast") { ShadowToast.getTextOfLatestToast() != null }
        assertTrue(ShadowToast.getTextOfLatestToast(), ShadowToast.getTextOfLatestToast().startsWith("Snapshot saved"))
    }

    private fun stepUp(seek: SeekBar) = (seek.parent as ViewGroup).getChildAt(2).performClick()

    @Test
    fun aSnapshotWithMarkupOpensAsItWasTaken() {
        media.put("flir-20261220-183005.json", markup.encode().toByteArray())
        val a = start()
        a.open(media.put("flir-20261220-183005.pgm", pgm()))

        assertEquals(markup.spots, a.picture.places())
        assertEquals(markup.areas, a.picture.areas.map { it.area })
        assertEquals(markup.line, a.picture.line!!.let { it.start to it.end })
        assertEquals(2, a.picture.extremes.size)
        assertEquals("ε 0.80", a.text(R.id.reviewEmissivityLabel))
        assertEquals("refl. 10 °C", a.text(R.id.reviewReflectedLabel))
        assertTrue(a.findViewById<Switch>(R.id.reviewIsothermSwitch).isChecked)
        assertEquals("35 °C", a.text(R.id.reviewIsothermLabel))
        assertEquals("45 °C", a.text(R.id.reviewIsothermLabel2))
        assertTrue(a.findViewById<Switch>(R.id.reviewScaleSwitch).isChecked)
        assertEquals("12 °C", a.text(R.id.reviewLowLabel))
        assertEquals("48 °C", a.text(R.id.reviewHighLabel))
        assertTrue(a.text(R.id.reviewInfo), a.text(R.id.reviewInfo).endsWith("Fuse box, cellar"))
        // The readings come from the file's own conversion.
        val scene = ScreenshotTest.scene()
        val expected = planck.rawToCelsius(scene.rawAt(0.25f, 0.25f))
        assertEquals(String.format(java.util.Locale.US, "%.1f°C", expected), a.picture.spots[0].text)
    }

    @Test
    fun backReturnsToTheSettingsAndTheLiveToolsAreAsTheyWere() {
        media.put("s.json", markup.encode().toByteArray())
        val a = start()
        val before = a.livePicture.spots.map { Triple(it.u, it.v, it.text) }
        val stored = prefs.all.toMap()
        a.open(media.put("s.pgm", pgm()))

        // Everything on the screen touched once.
        a.findViewById<View>(R.id.reviewSpotPlus).performClick()
        a.picture.onSpotMoved!!(0, 0.9f, 0.9f)
        a.findViewById<View>(R.id.reviewAreaPlus).performClick()
        a.findViewById<View>(R.id.reviewLineSwitch).performClick()
        stepUp(a.findViewById(R.id.reviewEmissivitySeek))
        stepUp(a.findViewById(R.id.reviewReflectedSeek))
        stepUp(a.findViewById(R.id.reviewIsothermSeek))
        stepUp(a.findViewById(R.id.reviewLowSeek))
        (a.findViewById<ViewGroup>(R.id.reviewPalettes)).getChildAt(0).performClick()
        idle()
        assertEquals("ε 0.81", a.text(R.id.reviewEmissivityLabel))
        assertEquals("13 °C", a.text(R.id.reviewLowLabel))
        assertEquals(3, a.picture.spots.size)
        assertNull(a.picture.line)

        a.back()
        assertTrue("left without asking about the changes", a.shown(R.id.screenReview))
        a.answer(AlertDialog.BUTTON_NEGATIVE)
        assertEquals("changes written though refused", markup.encode(), media.text("s.json"))
        assertTrue("back goes where it was opened from", a.shown(R.id.screenSettings))
        assertFalse(a.shown(R.id.screenReview))
        a.back()
        assertTrue(a.shown(R.id.screenLive))
        FakeCamera.frame(a, ScreenshotTest.scene())
        assertEquals(before, a.livePicture.spots.map { Triple(it.u, it.v, it.text) })
        assertEquals("ε 0.95", a.text(R.id.emissivityChip))
        assertEquals("a live setting was changed", stored, prefs.all.toMap())
    }

    @Test
    fun aSnapshotWithoutMarkupBorrowsTheLiveToolsAndEmissivity() {
        val a = start()
        val live = a.livePicture.places()
        a.open(media.put("old.pgm", pgm()))
        assertEquals(live, a.picture.places())
        assertEquals("ε 0.95", a.text(R.id.reviewEmissivityLabel))
        assertEquals("At the shot: ε 0.80, reflected 10\u00A0°C", a.text(R.id.reviewSavedValues))
        assertFalse(a.findViewById<Switch>(R.id.reviewScaleSwitch).isChecked)
        // Copies, not the live tools themselves.
        a.picture.onSpotMoved!!(0, 0.1f, 0.1f)
        a.back()
        a.answer(AlertDialog.BUTTON_NEGATIVE)
        a.back()
        FakeCamera.frame(a, ScreenshotTest.scene())
        assertEquals(live, a.livePicture.places())
    }

    @Test
    fun framesFromTheCameraDoNotReachTheOpenSnapshot() {
        val a = start()
        a.open(media.put("old.pgm", pgm()))
        val before = a.picture.spots.map { it.text }
        val scene = ScreenshotTest.scene()
        val hotter = IntArray(scene.raw.size) { scene.raw[it] + 300 }
        FakeCamera.frame(a, ThermalFrame(scene.width, scene.height, hotter, hotter.min(), hotter.max(), scene.status, null))
        assertTrue(a.shown(R.id.screenReview))
        assertEquals(before, a.picture.spots.map { it.text })
    }

    @Test
    fun aCardIsSavedUnderTheSnapshotsNameAndNothingElseIsWritten() {
        media.put("flir-20261220-183005.json", markup.encode().toByteArray())
        val counts = pgm()
        val uri = media.put("flir-20261220-183005.pgm", counts)
        val a = start()
        a.open(uri)
        val had = media.entries.size
        a.findViewById<View>(R.id.reviewCard).performClick()
        waitFor("the toast") { ShadowToast.getTextOfLatestToast() != null }
        assertTrue(ShadowToast.getTextOfLatestToast(), ShadowToast.getTextOfLatestToast().startsWith("Snapshot saved"))
        val added = media.entries.values.drop(had)
        assertEquals(1, added.size)
        assertTrue(added[0].name, Regex("flir-20261220-183005-card-\\d{8}-\\d{6}\\.png").matches(added[0].name))
        assertEquals("Pictures/Kelvinscope", added[0].path)
        assertEquals("Fuse box, cellar", PngText.read(added[0].file.readBytes())[PngText.COMMENT])
        assertTrue(counts.contentEquals(media.entries.values.first { it.name.endsWith(".pgm") }.file.readBytes()))
        added[0].file.copyTo(File("build/screenshots").apply { mkdirs() }.resolve("review-card-en.png"), overwrite = true)
    }

    @Test
    fun editsAreKeptAndCanBeTakenBack() {
        val name = "flir-20261220-183005"
        media.put("$name.json", markup.encode().toByteArray())
        val counts = pgm()
        val uri = media.put("$name.pgm", counts)
        val a = start()
        a.open(uri)
        assertFalse("nothing to take back yet", a.shown(R.id.reviewAsShot))
        a.picture.onSpotMoved!!(0, 0.9f, 0.9f)
        assertTrue(a.shown(R.id.reviewAsShot))
        a.findViewById<View>(R.id.reviewLineSwitch).performClick()
        stepUp(a.findViewById(R.id.reviewEmissivitySeek))
        stepUp(a.findViewById(R.id.reviewReflectedSeek))
        a.findViewById<View>(R.id.reviewInfo).performClick()
        (ShadowDialog.getLatestDialog() as AlertDialog).findViewById<TextView>(R.id.reviewNoteField).text = " Cellar,  after repair "
        a.answer(AlertDialog.BUTTON_POSITIVE)
        assertTrue(a.text(R.id.reviewInfo), a.text(R.id.reviewInfo).endsWith("Cellar, after repair"))
        a.save()

        val written = SnapshotMarkup.parse(media.text("$name.json"))!!
        assertEquals(markup, written.asShot)
        assertEquals(0.81, written.emissivity!!, 1e-9)
        assertEquals(11, written.reflectedC)
        assertEquals("Cellar, after repair", written.note)
        assertTrue("the counts were written to", counts.contentEquals(media.entries.values.first { it.name == "$name.pgm" }.file.readBytes()))
        a.back()
        assertTrue("asked though saved", a.shown(R.id.screenSettings))
        a.back()

        a.open(uri)
        assertEquals(Spot(0.9f, 0.9f), a.picture.places()[0])
        assertNull(a.picture.line)
        assertEquals("ε 0.81", a.text(R.id.reviewEmissivityLabel))
        assertEquals("refl. 11 °C", a.text(R.id.reviewReflectedLabel))
        assertEquals("At the shot: ε 0.80, reflected 10\u00A0°C", a.text(R.id.reviewSavedValues))
        a.window.decorView.let { root ->
            idle()
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(b))
            FileOutputStream(File("build/screenshots").apply { mkdirs() }.resolve("review-edited-en.png")).use {
                b.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        a.findViewById<View>(R.id.reviewAsShot).performClick()
        assertEquals(markup.spots, a.picture.places())
        assertEquals("ε 0.80", a.text(R.id.reviewEmissivityLabel))
        assertTrue(a.text(R.id.reviewInfo), a.text(R.id.reviewInfo).endsWith("Fuse box, cellar"))
        assertFalse(a.shown(R.id.reviewAsShot))
        a.save()
        assertEquals("the file is as the shutter left it", markup.encode(), media.text("$name.json"))
    }

    @Test
    fun savingOnTheWayOutWritesAndLeaves() {
        media.put("s.json", markup.encode().toByteArray())
        val a = start()
        a.open(media.put("s.pgm", pgm()))
        a.findViewById<View>(R.id.reviewSpotMinus).performClick()
        a.back()
        a.answer(AlertDialog.BUTTON_POSITIVE)
        waitFor("the way out") { a.shown(R.id.screenSettings) }
        assertEquals("left before it was written", 1, SnapshotMarkup.parse(media.text("s.json"))!!.spots.size)
    }

    @Test
    fun aFailedSaveOnTheWayOutStaysWithTheEdits() {
        media.put("s.json", markup.encode().toByteArray())
        val a = start()
        a.open(media.put("s.pgm", pgm()))
        a.findViewById<View>(R.id.reviewSpotMinus).performClick()
        media.full = true
        ShadowToast.reset()
        a.back()
        a.answer(AlertDialog.BUTTON_POSITIVE)
        waitFor("the toast") { ShadowToast.getTextOfLatestToast() != null }
        assertTrue("the edits went with the screen", a.shown(R.id.screenReview))
        assertEquals(1, a.picture.spots.size)
    }

    @Test
    fun aClearedNoteStaysCleared() {
        media.put("s.json", markup.encode().toByteArray())
        val uri = media.put("s.pgm", RawCounts.encode(80, 60, ScreenshotTest.scene().raw, planck, mapOf("note" to "Fuse box, cellar")))
        val a = start()
        a.open(uri)
        a.findViewById<View>(R.id.reviewInfo).performClick()
        (ShadowDialog.getLatestDialog() as AlertDialog).findViewById<TextView>(R.id.reviewNoteField).text = ""
        a.answer(AlertDialog.BUTTON_POSITIVE)
        a.save()
        a.back()
        a.back()
        a.open(uri)
        assertFalse(a.text(R.id.reviewInfo), a.text(R.id.reviewInfo).contains("cellar"))
    }

    @Test
    fun aSnapshotWithoutMarkupGetsItsOwnOnSaving() {
        val uri = media.put("old.pgm", pgm())
        val a = start()
        a.open(uri)
        a.picture.onSpotMoved!!(0, 0.1f, 0.2f)
        a.save()
        val written = SnapshotMarkup.parse(media.text("old.json"))!!
        assertEquals(Spot(0.1f, 0.2f), written.spots[0])
        assertEquals(0.95, written.emissivity!!, 1e-6)
        assertNull("how it was taken is not known", written.asShot)
        a.picture.onSpotMoved!!(0, 0.3f, 0.3f)
        a.save()
        val again = SnapshotMarkup.parse(media.text("old.json"))!!
        assertEquals(Spot(0.3f, 0.3f), again.spots[0])
        assertNull("the first edit passed off as how it was taken", again.asShot)
    }

    @Test
    fun aFailedSaveIsNotTakenForASavedOne() {
        media.put("s.json", markup.encode().toByteArray())
        val a = start()
        a.open(media.put("s.pgm", pgm()))
        a.findViewById<View>(R.id.reviewSpotMinus).performClick()
        media.full = true
        ShadowToast.reset()
        a.findViewById<View>(R.id.reviewCard).performClick()
        waitFor("the toast") { ShadowToast.getTextOfLatestToast() != null }
        assertFalse(ShadowToast.getTextOfLatestToast().startsWith("Snapshot saved"))
        assertEquals("the markup was damaged", markup.encode(), media.text("s.json"))
        a.back()
        assertTrue("left as if saved", a.shown(R.id.screenReview))
        media.full = false
        a.answer(AlertDialog.BUTTON_NEUTRAL)
        a.save()
        assertEquals(1, SnapshotMarkup.parse(media.text("s.json"))!!.spots.size)
    }

    @Test
    fun aBrokenFileSaysSoAndLeavesTheScreenAlone() {
        val a = start()
        a.pick(media.put("holiday.jpg", byteArrayOf(1, 2, 3)))
        waitFor("the toast") { ShadowToast.getTextOfLatestToast() != null }
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("Could not open the snapshot"))
        assertTrue(a.shown(R.id.screenSettings))
    }

    @Test
    fun heatOnThePhotoComesBackWithThePhotoAndFallsBackToGreenWithout() {
        val photo = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(20, 40, 200)) }
        val jpeg = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        // Grayscale: no blue of its own to be taken for the photo.
        val fused = markup.copy(palette = Palette.GRAYSCALE, isotherm = markup.isotherm!!.copy(fusion = true))
        media.put("a.json", fused.encode().toByteArray())
        media.put("a-visible.jpg", jpeg)
        media.put("b.json", fused.encode().toByteArray())
        val a = start()
        fun blue(b: Bitmap): Int {
            var n = 0
            for (y in 0 until b.height step 9) for (x in 0 until b.width step 9) {
                val c = b.getPixel(x, y)
                if (Color.blue(c) > 170 && Color.red(c) < 60 && Color.green(c) < 80) n++
            }
            return n
        }
        fun MainActivity.pictureNow(): Bitmap {
            idle()
            return Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888).also { picture.draw(Canvas(it)) }
        }
        a.open(media.put("a.pgm", pgm()))
        val with = blue(a.pictureNow())
        a.back()
        a.back()
        a.open(media.put("b.pgm", pgm()))
        val without = blue(a.pictureNow())
        assertTrue("photo $with, no photo $without", with > without * 3 && with > 200)
    }

    /** A blue left half and a red right one, as the sensor sees them. */
    private fun photo(): ByteArray {
        val b = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(20, 40, 200))
        c.drawRect(320f, 0f, 640f, 480f, Paint().apply { color = Color.rgb(200, 30, 20) })
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
    }

    private val lined = PhotoMarkup(0, 100, 1f, 0f, 0f)
    private val gray = SnapshotMarkup(palette = Palette.GRAYSCALE, photo = lined)

    private fun MainActivity.openPhoto(m: SnapshotMarkup) {
        media.put("s.json", m.encode().toByteArray())
        media.put("s-visible.jpg", photo())
        open(media.put("s.pgm", pgm()))
    }

    /** The colour at a place in the picture as the viewer sees it, in fractions. */
    private fun MainActivity.at(x: Float, y: Float): Int {
        idle()
        val b = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        picture.draw(Canvas(b))
        val m = ViewTransform.matrixFor(80f, 60f, b.width.toFloat(), b.height.toFloat(), 90, false, Matrix())
        val r = RectF(0f, 0f, 80f, 60f).also { m.mapRect(it) }
        return b.getPixel((r.left + x * r.width()).toInt(), (r.top + y * r.height()).toInt())
    }

    private fun blue(c: Int) = Color.blue(c) > 150 && Color.red(c) < 80
    private fun red(c: Int) = Color.red(c) > 150 && Color.blue(c) < 80
    private fun colourless(c: Int) = Math.abs(Color.red(c) - Color.blue(c)) < 12

    private fun MainActivity.slide(id: Int, to: Int) {
        val seek = findViewById<SeekBar>(id)
        val button = (seek.parent as ViewGroup).getChildAt(if (to > seek.progress) 2 else 0)
        repeat(Math.abs(to - seek.progress)) { button.performClick() }
        assertEquals(to, seek.progress)
    }

    private fun writtenPhoto() = SnapshotMarkup.parse(media.text("s.json"))!!.photo

    @Test
    fun theMixPutsThePhotoOverTheHeatAndIsSaved() {
        val a = start()
        a.openPhoto(gray)
        assertTrue("heat alone as taken", colourless(a.at(0.5f, 0.2f)))
        assertFalse("nothing to line up yet", a.findViewById<View>(R.id.reviewOffsetSeek).isEnabled)
        a.slide(R.id.reviewMixSeek, 100)
        // Turned by 90 degrees: the sensor's left is the viewer's top.
        assertTrue(blue(a.at(0.5f, 0.2f)))
        assertTrue(red(a.at(0.5f, 0.8f)))
        assertTrue(a.findViewById<View>(R.id.reviewOffsetSeek).isEnabled)
        a.save()
        assertEquals(lined.copy(mix = 100), writtenPhoto())
        assertEquals(gray, SnapshotMarkup.parse(media.text("s.json"))!!.asShot)
        a.findViewById<View>(R.id.reviewAsShot).performClick()
        assertTrue(colourless(a.at(0.5f, 0.2f)))
        a.save()
        assertEquals("taken back", gray.encode(), media.text("s.json"))
    }

    @Test
    fun theCurtainUncoversTheHeatOnTheViewersRight() {
        val a = start()
        a.openPhoto(gray.copy(photo = lined.copy(mix = 100, curtain = 60)))
        assertTrue(blue(a.at(0.55f, 0.2f)))
        assertTrue(red(a.at(0.05f, 0.8f)))
        assertTrue(colourless(a.at(0.65f, 0.2f)))
        assertTrue(colourless(a.at(0.95f, 0.8f)))
    }

    @Test
    fun rightOfFollowsTheTurnAndTheMirror() {
        fun part(rotation: Int, mirrored: Boolean) = ViewTransform.rightOf(0.75f, rotation, mirrored).let { r ->
            listOf(r.left, r.top, r.right, r.bottom).map { Math.round(it * 100) }
        }
        assertEquals(listOf(75, 0, 100, 100), part(0, false))
        assertEquals(listOf(0, 0, 25, 100), part(0, true))
        assertEquals(listOf(0, 0, 100, 25), part(90, false))
        assertEquals(listOf(0, 75, 100, 100), part(90, true))
        assertEquals(listOf(0, 0, 25, 100), part(180, false))
    }

    @Test
    fun theOffsetMovesThisPhotoAndNotTheCamerasSetting() {
        val a = start()
        a.openPhoto(gray.copy(photo = lined.copy(mix = 100)))
        assertTrue(blue(a.at(0.5f, 0.45f)))
        a.slide(R.id.reviewOffsetSeek, 200)
        assertTrue("the edge did not move", red(a.at(0.5f, 0.45f)))
        a.save()
        assertEquals(0.1f, writtenPhoto()!!.offset, 0f)
        assertFalse("the camera's own setting was changed", prefs.contains("parallax"))
        a.slide(R.id.reviewOffsetSeek, 100)
        assertFalse("there and back is no change", a.shown(R.id.reviewAsShot))
    }

    @Test
    fun heatOnThePhotoTakesThePlaceOfTheMix() {
        val a = start()
        a.openPhoto(gray.copy(isotherm = IsothermMarkup(true, IsothermMode.ABOVE, 150, 160, false)))
        assertTrue(colourless(a.at(0.5f, 0.2f)))
        a.findViewById<View>(R.id.reviewFusionSwitch).performClick()
        assertTrue(blue(a.at(0.5f, 0.2f)))
        assertFalse(a.findViewById<View>(R.id.reviewMixSeek).isEnabled)
        a.save()
        assertTrue(SnapshotMarkup.parse(media.text("s.json"))!!.isotherm!!.fusion)
    }

    @Test
    fun withoutAPhotoTheTabSaysSo() {
        for ((name, jpeg) in listOf("none" to null, "broken" to byteArrayOf(1, 2, 3))) {
            media.put("$name.json", gray.copy(photo = lined.copy(mix = 50)).encode().toByteArray())
            jpeg?.let { media.put("$name-visible.jpg", it) }
            val a = start()
            a.open(media.put("$name.pgm", pgm()))
            assertTrue(colourless(a.at(0.5f, 0.2f)))
            assertTrue(a.shown(R.id.reviewPhotoNone))
            assertFalse(a.shown(R.id.reviewPhotoControls))
            assertFalse(a.shown(R.id.reviewAsShot))
        }
    }

    @Test
    fun aFileFromBeforeThePhotoWasKeptTakesTheLiveAlignment() {
        prefs.edit().putFloat("parallax", 0.05f).putFloat("fovRatio", 0.8f).commit()
        val a = start()
        a.openPhoto(gray.copy(photo = null))
        assertFalse(a.shown(R.id.reviewAsShot))
        a.slide(R.id.reviewMixSeek, 10)
        a.save()
        assertEquals(PhotoMarkup(10, 100, 0.8f, 0.05f, 0f), writtenPhoto())
    }

    @Test
    fun panelsForTheEye() = shoot("en")

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
    fun panelsForTheEyeRussian() = shoot("ru")

    @Test
    @Config(qualifiers = "de-w360dp-h640dp-port-xhdpi")
    fun panelsForTheEyeSmallGerman() = shoot("de-small")

    @Test
    @Config(qualifiers = "pt-w360dp-h640dp-port-xhdpi")
    fun panelsForTheEyeSmallPortuguese() = shoot("pt-small")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-port-xhdpi")
    fun panelsForTheEyeLargeType() {
        RuntimeEnvironment.setFontScale(1.3f)
        shoot("ru-large")
    }

    /** A finger over the snapshot, from a place on the sensor and on by some pixels of the view. */
    private fun MainActivity.touch(u: Float, v: Float, dx: Float = 0f, dy: Float = 0f, lift: Int = MotionEvent.ACTION_UP) {
        idle()
        val p = floatArrayOf(u * 80f, v * 60f)
        ViewTransform.matrixFor(80f, 60f, picture.width.toFloat(), picture.height.toFloat(), 90, false, Matrix()).mapPoints(p)
        fun send(action: Int, x: Float, y: Float) =
            MotionEvent.obtain(0, 0, action, x, y, 0).let { picture.dispatchTouchEvent(it); it.recycle() }
        picture.draw(Canvas(Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)))
        send(MotionEvent.ACTION_DOWN, p[0], p[1])
        if (dx != 0f || dy != 0f) send(MotionEvent.ACTION_MOVE, p[0] + dx, p[1] + dy)
        send(lift, p[0] + dx, p[1] + dy)
        idle()
    }

    private fun MainActivity.press(id: Int) = findViewById<View>(id).performClick()

    @Test
    fun aTapPicksASpotWithoutMovingItAndDeleteRemovesJustThatOne() {
        val a = start()
        media.put("s.json", markup.copy(spots = listOf(Spot(0.25f, 0.25f), Spot(0.7f, 0.5f), Spot(0.5f, 0.8f))).encode().toByteArray())
        a.open(media.put("s.pgm", pgm()))
        val before = a.picture.places()
        assertFalse(a.shown(R.id.reviewPickedRow))
        a.press(R.id.reviewTabPhoto)
        // Beside the spot, as a finger lands.
        a.touch(0.72f, 0.52f)
        assertEquals(before, a.picture.places())
        assertEquals(Picked(false, 1), a.picture.picked)
        assertTrue("the tools' tab", a.shown(R.id.reviewPanelTools))
        assertTrue(a.shown(R.id.reviewPickedRow))
        assertEquals("Spot 2", a.text(R.id.reviewPickedLabel))
        a.press(R.id.reviewPickedDelete)
        assertEquals(listOf(before[0], before[2]), a.picture.places())
        assertEquals("2", a.text(R.id.reviewSpotCount))
        assertFalse(a.shown(R.id.reviewPickedRow))
        assertNull(a.picture.picked)
        a.save()
        val written = SnapshotMarkup.parse(media.text("s.json"))!!
        assertEquals(listOf(before[0], before[2]), written.spots)
        assertEquals(3, written.asShot!!.spots.size)
    }

    @Test
    fun theArrowsMoveAPixelTheWayTheyPoint() {
        val a = start()
        media.put("s.json", markup.encode().toByteArray())
        a.open(media.put("s.pgm", pgm()))
        a.touch(0.7f, 0.5f)
        // Turned by 90 degrees: the viewer's right is the sensor's up, the viewer's down its right.
        a.press(R.id.reviewPickedRight)
        assertEquals(Spot(0.7f, 29.5f / 60), a.picture.places()[1])
        a.press(R.id.reviewPickedDown)
        assertEquals(Spot(57.5f / 80, 29.5f / 60), a.picture.places()[1])
        a.press(R.id.reviewPickedLeft)
        a.press(R.id.reviewPickedUp)
        assertEquals(Spot(56.5f / 80, 30.5f / 60), a.picture.places()[1])
        repeat(100) { a.press(R.id.reviewPickedUp) }
        assertEquals("stops at the edge", 0.5f / 80, a.picture.places()[1].u, 1e-6f)
    }

    @Test
    fun aDragCarriesTheSpotFromWhereItIs() {
        val a = start()
        media.put("s.json", markup.encode().toByteArray())
        a.open(media.put("s.pgm", pgm()))
        val scale = minOf(a.picture.width / 60f, a.picture.height / 80f)
        a.touch(0.72f, 0.5f, dy = 10 * scale)
        val spot = a.picture.places()[1]
        assertEquals(0.7f + 10f / 80, spot.u, 0.002f)
        assertEquals(0.5f, spot.v, 0.002f)
        assertEquals(Picked(false, 1), a.picture.picked)
        a.touch(0.25f, 0.25f, lift = MotionEvent.ACTION_CANCEL)
        assertEquals("a cancelled touch is no tap", Picked(false, 1), a.picture.picked)
    }

    @Test
    fun anAreaIsPickedMovedAndDeletedToo() {
        val a = start()
        media.put("s.json", markup.copy(spots = emptyList()).encode().toByteArray())
        a.open(media.put("s.pgm", pgm()))
        a.touch(0.2f, 0.2f)
        assertEquals("Area 1", a.text(R.id.reviewPickedLabel))
        a.press(R.id.reviewPickedDown)
        assertEquals(0.1f + 1f / 80, a.picture.areas.single().area.left, 1e-5f)
        // Elsewhere: nothing is picked any more.
        a.touch(0.6f, 0.6f)
        assertNull(a.picture.picked)
        assertFalse(a.shown(R.id.reviewPickedRow))
        a.touch(0.2f, 0.2f)
        a.press(R.id.reviewAreaMinus)
        assertNull("gone with the count", a.picture.picked)
        assertTrue(a.picture.areas.isEmpty())
    }

    @Test
    fun aTouchOnTheLiveScreenStillPutsTheSpotUnderTheFinger() {
        val a = start()
        waitFor("the live picture") { a.livePicture.spots.isNotEmpty() }
        val live = a.livePicture
        live.draw(Canvas(Bitmap.createBitmap(live.width, live.height, Bitmap.Config.ARGB_8888)))
        // Spot 1 stands in the middle; the finger comes down a little below it.
        val x = live.width / 2f
        val y = live.height / 2f + 20f
        var put: Pair<Int, Spot>? = null
        live.onSpotMoved = { index, u, v -> put = index to Spot(u, v) }
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            MotionEvent.obtain(0, 0, action, x, y, 0).let { live.dispatchTouchEvent(it); it.recycle() }
        }
        assertEquals(0, put!!.first)
        assertNotEquals(live.places()[0], put!!.second)
        assertNull(live.picked)
    }

    private fun percentStaysWithItsNumber(lines: Int) {
        val a = start()
        a.openPhoto(gray.copy(photo = PhotoMarkup(100, 100, 1f, -0.1f, -0.1f)))
        a.findViewById<View>(R.id.reviewTabPhoto).performClick()
        idle()
        val labels = listOf(R.id.reviewMixLabel, R.id.reviewOffsetLabel, R.id.reviewAcrossLabel, R.id.reviewCurtainLabel)
            .map { a.findViewById<TextView>(it) }
        for (label in labels) {
            val layout = label.layout
            assertTrue("${label.text}: ${layout.lineCount} lines", layout.lineCount <= lines)
            val last = label.text.substring(layout.getLineStart(layout.lineCount - 1))
            assertTrue("<$last>", last.any { it.isDigit() } && last.endsWith("%"))
            assertEquals("the sliders line up", labels[0].width, label.width)
        }
        val tops = labels.map { l -> IntArray(2).also { l.getLocationOnScreen(it) }[1] }
        assertEquals("the curtain comes last", tops.maxOrNull(), tops.last())
    }

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-port-xhdpi")
    fun photoLabelsFitOneLine() = percentStaysWithItsNumber(1)

    @Test
    @Config(qualifiers = "pt-w360dp-h640dp-port-xhdpi")
    fun longPhotoLabelsBreakAfterTheWord() {
        RuntimeEnvironment.setFontScale(1.3f)
        percentStaysWithItsNumber(2)
    }

    private fun shoot(suffix: String) {
        media.put(
            "flir-20261220-183005.json",
            markup.copy(photo = PhotoMarkup(40, 70, 0.77f, -0.034f, 0f)).encode().toByteArray(),
        )
        media.put("flir-20261220-183005-visible.jpg", photo())
        val a = start()
        a.open(media.put("flir-20261220-183005.pgm", pgm()))
        for ((name, tab) in listOf(
            "tools" to R.id.reviewTabTools, "emissivity" to R.id.reviewTabEmissivity,
            "isotherm" to R.id.reviewTabIsotherm, "scale" to R.id.reviewTabScale,
            "photo" to R.id.reviewTabPhoto, "picked" to R.id.reviewTabTools,
        )) {
            a.findViewById<View>(tab).performClick()
            if (name == "picked") a.touch(0.7f, 0.5f)
            idle()
            val root = a.window.decorView
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(b))
            FileOutputStream(File("build/screenshots").apply { mkdirs() }.resolve("review-$name-$suffix.png")).use {
                b.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test
    fun takenAtComesFromTheFileThenFromTheName() {
        val fromMeta = OpenedSnapshot.takenAt("2026-12-20T18:30:05+01:00", "whatever")
        assertEquals(1_797_787_805_000L, fromMeta!!.time)
        assertNotNull(OpenedSnapshot.takenAt(null, "flir-20261220-183005"))
        assertNotEquals(fromMeta, OpenedSnapshot.takenAt(null, "flir-20261220-183006"))
        assertNull(OpenedSnapshot.takenAt("yesterday", "holiday"))
    }
}
