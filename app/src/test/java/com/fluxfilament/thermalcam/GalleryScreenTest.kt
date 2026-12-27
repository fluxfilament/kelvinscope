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
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** The gallery over a made-up folder: choosing it, losing it, opening, sharing, deleting. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
class GalleryScreenTest {

    /** The system's storage provider, over a temporary directory. Document ids are paths in it. */
    class Storage : ContentProvider() {
        val root: File = File.createTempFile("tree", null).apply { delete(); mkdirs() }

        override fun onCreate() = true

        override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor {
            val asked = File(root, DocumentsContract.getDocumentId(uri))
            return MatrixCursor(p!!).apply {
                for (f in if (asked.isFile) arrayOf(asked) else asked.listFiles().orEmpty()) {
                    addRow(
                        p.map {
                            when (it) {
                                Document.COLUMN_DOCUMENT_ID -> f.relativeTo(root).path
                                Document.COLUMN_DISPLAY_NAME -> f.name
                                else -> if (f.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream"
                            }
                        }
                    )
                }
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(File(root, DocumentsContract.getDocumentId(uri)), ParcelFileDescriptor.parseMode(mode))

        /** Creating and deleting a document are calls, not an insert and a delete. */
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            @Suppress("DEPRECATION")
            val uri = extras!!.getParcelable<Uri>("uri")!!
            if (method == "android:createDocument") {
                val id = DocumentsContract.getDocumentId(uri) + "/" + extras.getString(Document.COLUMN_DISPLAY_NAME)
                val folder = extras.getString(Document.COLUMN_MIME_TYPE) == Document.MIME_TYPE_DIR
                check(File(root, id).run { if (folder) mkdir() else createNewFile() })
                return Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(uri, id)) }
            }
            check(method == "android:deleteDocument" && File(root, DocumentsContract.getDocumentId(uri)).delete())
            return Bundle()
        }

        override fun insert(uri: Uri, v: ContentValues?): Uri? = null
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun getType(uri: Uri): String? = null
    }

    /** MediaStore as far as saving a card goes, into the same folder; [gate] holds the save up. */
    class Media : ContentProvider() {
        lateinit var root: File
        val gate = CountDownLatch(1)
        private val files = mutableListOf<File>()

        override fun onCreate() = true

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            gate.await(10, TimeUnit.SECONDS)
            val folder = values!!.getAsString(MediaStore.MediaColumns.RELATIVE_PATH).removePrefix("Pictures/")
            files += File(File(root, folder), values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
            files.last().parentFile!!.mkdirs()
            return ContentUris.withAppendedId(uri, files.size - 1L)
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(files[ContentUris.parseId(uri).toInt()], ParcelFileDescriptor.parseMode(mode))

        override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor =
            MatrixCursor(p ?: arrayOf(MediaStore.MediaColumns._ID))

        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 1
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun getType(uri: Uri): String? = null
    }

    private lateinit var storage: Storage
    private lateinit var album: File
    private val tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, ALBUM)

    private val prefs get() =
        RuntimeEnvironment.getApplication().getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        prefs.edit().putBoolean("hintDragSpot", true).commit()
        storage = Robolectric.buildContentProvider(Storage::class.java).create(AUTHORITY).get()
        album = File(storage.root, ALBUM)
        File(album, "raw").mkdirs()
    }

    private fun png(note: String?, seed: Int): ByteArray {
        val r = ThermalRenderer().apply { palette = Palette.entries[seed % Palette.entries.size] }
        val small = r.render(ScreenshotTest.scene())
        val b = ViewTransform.orient(Bitmap.createScaledBitmap(small, 800, 600, false), 90, false)
        val png = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return if (note == null) png else PngText.withText(png, PngText.COMMENT, note)
    }

    private fun put(base: String, note: String? = null, seed: Int = 0, counts: Boolean = true) {
        File(album, "$base.png").writeBytes(png(note, seed))
        if (!counts) return
        val s = ScreenshotTest.scene()
        File(album, "raw/$base.pgm").writeBytes(RawCounts.encode(s.width, s.height, s.raw, Planck.DEVELOPMENT_UNIT.copy(emissivity = 0.7)))
        File(album, "raw/$base.json").writeBytes(SnapshotMarkup(spots = listOf(Spot(0.2f, 0.3f)), note = note).encode().toByteArray())
    }

    private fun start(): MainActivity {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        FakeCamera.attach(a, ScreenshotTest.scene())
        a.findViewById<View>(R.id.galleryButton).performClick()
        idle()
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

    private fun MainActivity.shown(id: Int) = findViewById<View>(id).visibility == View.VISIBLE
    private fun MainActivity.message() = findViewById<TextView>(R.id.galleryMessageText).text.toString()

    /** "Choose folder" and the dialog's answer. */
    private fun MainActivity.chooseFolder() {
        findViewById<View>(R.id.galleryChoose).performClick()
        val asked = shadowOf(this).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, asked.intent.action)
        shadowOf(this).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(tree))
    }

    private fun MainActivity.tiles(): List<View> {
        val list = findViewById<ListView>(R.id.galleryList)
        return (0 until list.childCount).map { list.getChildAt(it) }.filterIsInstance<ViewGroup>()
            .flatMap { row -> (0 until row.childCount).map { row.getChildAt(it) } }
            .filter { it.findViewById<View>(R.id.tileMore) != null }
    }

    private fun View.caption() = findViewById<TextView>(R.id.tileNote).text.toString()

    private fun opened(): MainActivity = start().also { a ->
        a.chooseFolder()
        waitFor("the tiles") { a.tiles().isNotEmpty() }
    }

    private fun shoot(a: MainActivity, name: String) {
        idle()
        val root = a.window.decorView
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream().use {
            b.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun withoutAFolderItAsksForOne() {
        val a = start()
        assertTrue(a.shown(R.id.galleryMessage))
        assertTrue(a.shown(R.id.galleryChoose))
        assertTrue(a.message(), a.message().contains("Pictures/Kelvinscope"))
        shoot(a, "gallery-pick-en")
    }

    @Test
    fun theFolderIsRememberedAndListedByDay() {
        put("flir-20261220-183005", "Fuse box, cellar", 1)
        put("flir-20261220-100000", null, 2)
        put("flir-20261220-090000", "Radiator", 3)
        put("flir-20261220-080000", null, 4)
        put("flir-20261219-120000", "Window frame", 0)
        File(album, "holiday.png").writeBytes(png(null, 0))
        val a = opened()
        waitFor("the notes") { a.tiles().any { it.caption() == "18:30 · Fuse box, cellar" } }
        assertEquals(listOf("18:30", "10:00", "09:00", "08:00", "12:00"), a.tiles().map { it.caption().take(5) })
        waitFor("every picture") { a.tiles().all { it.findViewById<android.widget.ImageView>(R.id.tilePicture).drawable != null } }
        shoot(a, "gallery-en")

        val again = start()
        waitFor("the tiles without asking") { again.tiles().size == 5 }
    }

    @Test
    fun anEmptyFolderSaysSo() {
        val a = start()
        a.chooseFolder()
        waitFor("the message") { a.message().startsWith("No snapshots") }
        assertFalse(a.shown(R.id.galleryChoose))
        assertTrue(a.shown(R.id.galleryFolder))
    }

    @Test
    fun lostAccessSaysSoAndOffersToChooseAgain() {
        prefs.edit().putString("galleryFolder", tree.toString()).commit()
        val a = start()
        waitFor("the message") { a.message().contains("out of reach") }
        assertTrue(a.shown(R.id.galleryChoose))
    }

    @Test
    fun aTapOpensTheSnapshotWithItsMarkupAndBackReturnsHere() {
        put("flir-20261220-183005", "Fuse box, cellar")
        val a = opened()
        a.tiles().single().performClick()
        waitFor("the snapshot") { a.shown(R.id.screenReview) }
        assertEquals("ε 0.70", a.findViewById<TextView>(R.id.reviewEmissivityLabel).text.toString())
        assertEquals(0.2f, a.findViewById<ThermalView>(R.id.reviewPicture).spots.single().u)
        a.findViewById<View>(R.id.reviewBack).performClick()
        assertTrue(a.shown(R.id.screenGallery))
        a.findViewById<View>(R.id.galleryBack).performClick()
        assertTrue(a.shown(R.id.screenLive))
    }

    @Test
    fun withoutCountsOnlyThePictureIsShown() {
        put("flir-20261220-183005", counts = false)
        val a = opened()
        a.tiles().single().performClick()
        waitFor("the picture") { a.shown(R.id.galleryPicture) }
        assertFalse(a.shown(R.id.screenReview))
        a.findViewById<View>(R.id.galleryBack).performClick()
        assertFalse(a.shown(R.id.galleryPicture))
        assertTrue("back closed the picture, not the gallery", a.shown(R.id.screenGallery))
    }

    @Test
    fun deletingAsksThenTakesEveryFileOfThatSnapshotOnly() {
        put("flir-20261220-183005")
        put("flir-20261219-120000")
        File(album, "flir-20261220-183005-card-20261221-100000.png").writeBytes(png(null, 1))
        val a = opened()
        fun left() = album.walk().filter { it.isFile }.map { it.name }.toList()
        val gallery = GalleryScreen::class.java.getDeclaredMethod("confirmDelete", GalleryItem::class.java).apply { isAccessible = true }
        val item = GalleryIndex.group(GalleryStore(a, prefs).files()).first()
        gallery.invoke(MainActivity::class.java.getDeclaredField("gallery").apply { isAccessible = true }.get(a), item)
        idle()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals("deleted before the answer", 7, left().size)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        waitFor("the list without it") { a.tiles().size == 1 }
        assertEquals(3, left().size)
        assertTrue(left().toString(), left().all { it.startsWith("flir-20261219-120000") })
    }

    @Test
    fun markupIsWrittenBesideTheCountsAndReadBack() {
        val base = "flir-20261220-183005"
        put(base)
        val json = File(album, "raw/$base.json").apply { delete() }
        val a = opened()
        val store = GalleryStore(a, prefs)
        val markup = SnapshotMarkup(spots = listOf(Spot(0.25f, 0.75f)), note = "Cellar")
        assertTrue(store.saveMarkup(markup, "$base.png"))
        assertEquals(markup.encode(), json.readText())
        assertEquals(markup.encode(), store.markup(base)!!.toString(Charsets.UTF_8))
        assertEquals("$base.json", GalleryIndex.group(store.files()).single().markup!!.name)
        val counts = DocumentsContract.buildDocumentUriUsingTree(tree, "$ALBUM/raw/$base.pgm")
        val read = SnapshotFiles.open(a, counts, store)
        assertEquals("opened by itself, not from the gallery", base, read.base)
        assertEquals(markup, read.markup)
    }

    @Test
    fun editedMarkupReplacesTheFileBesideTheCounts() {
        val base = "flir-20261220-183005"
        put(base, "Fuse box, cellar")
        val a = opened()
        a.tiles().single().performClick()
        waitFor("the snapshot") { a.shown(R.id.screenReview) }
        a.findViewById<View>(R.id.reviewSpotMinus).performClick()
        a.findViewById<View>(R.id.reviewCard).performClick()
        val json = File(album, "raw/$base.json")
        waitFor("the new markup") { SnapshotMarkup.parse(json.readText())?.spots?.isEmpty() == true }
        assertEquals(1, SnapshotMarkup.parse(json.readText())!!.asShot!!.spots.size)
        assertEquals("one markup file", 1, File(album, "raw").list()!!.count { it.endsWith(".json") })
    }

    /** A snapshot opened from the gallery with its note changed, and the save that waits for the gate. */
    private fun renamed(): Pair<MainActivity, Media> {
        val media = Robolectric.buildContentProvider(Media::class.java).create(MediaStore.AUTHORITY).get()
        media.root = album.parentFile!!
        put("flir-20261220-183005", "Fuse box")
        val a = opened()
        a.tiles().single().performClick()
        waitFor("the snapshot") { a.shown(R.id.screenReview) }
        a.findViewById<View>(R.id.reviewInfo).performClick()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        dialog.findViewById<TextView>(R.id.reviewNoteField).text = "Cellar"
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        return a to media
    }

    @Suppress("DEPRECATION")
    private fun MainActivity.back() {
        onBackPressed()
        idle()
    }

    @Test
    fun savingOnTheWayOutShowsTheNewCardInTheGallery() {
        val (a, media) = renamed()
        a.back()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        assertTrue("left before the card was written", a.shown(R.id.screenReview))
        media.gate.countDown()
        waitFor("the gallery") { a.shown(R.id.screenGallery) }
        waitFor("the new card") { a.tiles().singleOrNull()?.caption() == "18:30 · Cellar" }
    }

    @Test
    fun aCardWrittenAfterLeavingStillReachesTheGallery() {
        val (a, media) = renamed()
        a.findViewById<View>(R.id.reviewCard).performClick()
        a.back()
        waitFor("the old card") { a.tiles().singleOrNull()?.caption() == "18:30 · Fuse box" }
        media.gate.countDown()
        waitFor("the new card") { a.tiles().singleOrNull()?.caption() == "18:30 · Cellar" }
        assertTrue("went one screen too far", a.shown(R.id.screenGallery))
    }

    @Test
    fun markupGoesNowhereWithoutTheFolderThatHoldsTheCounts() {
        val markup = SnapshotMarkup(spots = emptyList())
        assertFalse("no folder", GalleryStore(start(), prefs).saveMarkup(markup, "flir-20261220-183005.png"))
        put("flir-20261219-120000")
        val store = GalleryStore(opened(), prefs)
        assertFalse("another folder", store.saveMarkup(markup, "flir-20261220-183005.png"))
        assertFalse(File(album, "raw/flir-20261220-183005.json").exists())
    }

    private fun GalleryScreen.press(item: GalleryItem) =
        GalleryScreen::class.java.getDeclaredMethod("share", StoredFile::class.java).apply { isAccessible = true }
            .invoke(this, item.picture)

    private fun MainActivity.share() {
        // The folder dialog from before is still in the record.
        while (shadowOf(this).nextStartedActivity != null) Unit
        val gallery = MainActivity::class.java.getDeclaredField("gallery").apply { isAccessible = true }.get(this)
        (gallery as GalleryScreen).press(GalleryIndex.group(GalleryStore(this, prefs).files()).single())
    }

    private fun MainActivity.sent(): Intent {
        var chooser: Intent? = null
        waitFor("the share sheet") { chooser = chooser ?: shadowOf(this).nextStartedActivity; chooser != null }
        @Suppress("DEPRECATION")
        return chooser!!.getParcelableExtra(Intent.EXTRA_INTENT)!!
    }

    /** A real card, as the app saves it, at [place]. */
    private fun card(place: String?, note: String = "Fuse box"): ByteArray {
        val context = RuntimeEnvironment.getApplication()
        val s = ScreenshotTest.scene()
        val card = SnapshotCard.draw(
            context,
            CardScene(
                picture = ThermalRenderer().render(s), rotation = 90, mirrored = true, spots = emptyList(),
                palette = Palette.IRON, window = ContrastRange(s.min.toFloat(), s.max.toFloat()),
                planck = Planck.DEVELOPMENT_UNIT, geometry = null, blend = Blend.THERMAL, rangeFixed = false,
                takenAt = java.util.Date(1_797_787_805_000L), note = note, place = place,
            ),
        )
        return SnapshotSaver.encode(card.bitmap, note, place, card.caption)
    }

    private fun pixels(png: ByteArray): IntArray =
        android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size).let { b ->
            IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        }

    @Test
    fun aCardWithoutAPlaceIsSentStraightAwayWithAReadGrant() {
        put("flir-20261220-183005")
        val a = opened()
        a.share()
        val send = a.sent()
        assertEquals(Intent.ACTION_SEND, send.action)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(send.clipData!!.getItemAt(0).uri.toString().endsWith("flir-20261220-183005.png"))
    }

    @Test
    fun aCardWithAPlaceIsSentWithoutItWhenAsked() {
        val file = File(album, "flir-20261220-183005.png").apply { writeBytes(card(PLACE)) }
        val before = file.readBytes()
        val a = opened()
        a.share()
        var dialog: AlertDialog? = null
        waitFor("the question") { dialog = ShadowDialog.getLatestDialog() as? AlertDialog; dialog != null }
        assertEquals("sent before the answer", null, shadowOf(a).peekNextStartedActivity())
        shoot(a, "gallery-share-place")
        shadowOf(dialog).clickOnItem(0)
        val uri = a.sent().clipData!!.getItemAt(0).uri
        assertEquals("${a.packageName}.share", uri.authority)
        val provider = Robolectric.buildContentProvider(ShareProvider::class.java).create(uri.authority).get()
        val sent = ParcelFileDescriptor.AutoCloseInputStream(provider.openFile(uri, "r")).use { it.readBytes() }
        File("build/screenshots/card-place-removed.png").writeBytes(sent)
        File("build/screenshots/card-place-kept.png").writeBytes(before)
        assertEquals(mapOf(PngText.COMMENT to "Fuse box"), PngText.read(sent))
        // The same pixels as a card that never had a place.
        org.junit.Assert.assertArrayEquals(pixels(card(null)), pixels(sent))
        org.junit.Assert.assertArrayEquals("the saved card was changed", before, file.readBytes())
    }

    @Test
    fun aCardWithAPlaceIsSentAsItIsWhenAsked() {
        File(album, "flir-20261220-183005.png").writeBytes(card(PLACE))
        val a = opened()
        a.share()
        waitFor("the question") { ShadowDialog.getLatestDialog() is AlertDialog }
        shadowOf(ShadowDialog.getLatestDialog() as AlertDialog).clickOnItem(1)
        assertEquals(AUTHORITY, a.sent().clipData!!.getItemAt(0).uri.authority)
    }

    @Test
    fun aPlaceThatCannotBeTakenOffIsNotSent() {
        val a = start()
        val noCaption = PngText.withText(png("n", 0), SnapshotPlace.PNG_KEY, PLACE)
        assertEquals(null, SnapshotCard.withoutPlace(a, noCaption, bare = false))
        // The sensor picture has no text drawn on it, so the chunk is all there is.
        assertEquals(mapOf(PngText.COMMENT to "n"), PngText.read(SnapshotCard.withoutPlace(a, noCaption, bare = true)!!))
    }

    @Test
    fun aLongCaptionLosesOnlyThePlace() {
        val a = start()
        val note = "Dacha, north wall under the window, the second visit after the repair"
        val out = SnapshotCard.withoutPlace(a, card(PLACE, note), bare = false)!!
        org.junit.Assert.assertArrayEquals(pixels(card(null, note)), pixels(out))
    }

    private fun MainActivity.heading() = findViewById<TextView>(R.id.galleryHeading).text.toString()

    /** The dialog that comes up after [before]. */
    private fun nextDialog(before: android.app.Dialog?): AlertDialog {
        waitFor("a dialog") { ShadowDialog.getLatestDialog() !== before }
        return ShadowDialog.getLatestDialog() as AlertDialog
    }

    @Test
    fun snapshotsArePickedForAReportAndBackEndsThat() {
        put("flir-20261220-183005", "Fuse box", 1)
        put("flir-20261220-100000", null, 2)
        put("flir-20261219-120000", counts = false)
        val a = opened()
        waitFor("all tiles") { a.tiles().size == 3 }
        a.tiles()[0].performLongClick()
        assertEquals("Picked: 1", a.heading())
        assertFalse(a.shown(R.id.galleryFolder))
        assertFalse("nothing opened", a.shown(R.id.screenReview))
        idle()
        a.tiles()[1].performClick()
        idle()
        assertEquals("Picked: 2", a.heading())
        a.tiles()[2].performClick()
        assertEquals("no counts, nothing to report", "Picked: 2", a.heading())
        shoot(a, "gallery-picking-en")
        a.tiles()[0].performClick()
        assertEquals("Picked: 1", a.heading())
        a.findViewById<View>(R.id.galleryBack).performClick()
        assertTrue(a.shown(R.id.screenGallery))
        assertEquals("Snapshots", a.heading())
        assertTrue(a.shown(R.id.galleryFolder))
        assertFalse(a.shown(R.id.galleryReport))
    }

    @Test
    fun aReportIsSavedThenOpenedOrSharedAndKeepsThePlaceBack() {
        put("flir-20261220-183005", "Fuse box", 1)
        put("flir-20261220-100000", "Radiator", 2)
        val json = File(album, "raw/flir-20261220-183005.json")
        json.writeText(SnapshotMarkup.parse(json.readText())!!.copy(place = 52.5208 to 13.4094).encode())
        fun reports() = storage.root.walk().filter { it.extension == "html" }.sortedBy { it.lastModified() }.toList()
        val a = opened()
        waitFor("both tiles") { a.tiles().size == 2 }
        a.tiles()[0].performLongClick()
        idle()
        a.tiles()[1].performClick()
        val none = ShadowDialog.getLatestDialog()
        a.findViewById<View>(R.id.galleryReport).performClick()
        val ask = nextDialog(none)
        assertEquals(View.VISIBLE, ask.findViewById<View>(R.id.reportPlace).visibility)
        assertFalse("off unless asked for", ask.findViewById<android.widget.CheckBox>(R.id.reportPlace).isChecked)
        ask.findViewById<TextView>(R.id.reportTitle).text = "House <1>"
        ask.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        val done = nextDialog(ask)
        val html = reports().single().readText()
        assertTrue(html.contains("<h1>House &lt;1&gt;</h1>"))
        assertFalse("the place leaked", html.contains("52.5208"))
        assertTrue("oldest first", html.indexOf("1. Radiator") in 0 until html.indexOf("2. Fuse box"))
        assertEquals("Snapshots", a.heading())

        done.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        val view = shadowOf(a).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals("text/html", view.type)
        assertTrue(view.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val provider = Robolectric.buildContentProvider(ShareProvider::class.java).create(view.data!!.authority).get()
        assertEquals("text/html", provider.getType(view.data!!))
        val lent = ParcelFileDescriptor.AutoCloseInputStream(provider.openFile(view.data!!, "r")).use { it.readBytes() }
        assertEquals(html, lent.toString(Charsets.UTF_8))
        assertEquals("beside the snapshots", File(album, "reports"), reports().single().parentFile)

        a.findViewById<View>(R.id.galleryReportsButton).performClick()
        waitFor("the list") { a.reportRows().size == 1 }
        assertEquals("House <1>", a.reportRows().single().findViewById<TextView>(R.id.reportRowTitle).text.toString())
        a.reportRows().single().performClick()
        waitFor("the browser") { shadowOf(a).peekNextStartedActivity()?.action == Intent.ACTION_VIEW }
        assertEquals(Intent.ACTION_VIEW, shadowOf(a).nextStartedActivity.action)
    }

    private fun MainActivity.reportRows(): List<View> =
        findViewById<ListView>(R.id.reportsList).let { l -> (0 until l.childCount).map(l::getChildAt) }

    private fun report(name: String, title: String) = File(album, "reports").apply { mkdirs() }.resolve(name)
        .writeText("<!DOCTYPE html>\n<head><title>${SnapshotReport.escape(title)}</title></head>" + "x".repeat(20_000))

    @Test
    fun reportsAreListedNewestFirstAndDeletedAfterAsking() {
        put("flir-20261220-183005", "Fuse box")
        report("kelvinscope-report-20261220-190000.html", "Cellar & \"attic\"")
        report("kelvinscope-report-20261227-204357.html", "Windows, north side")
        report("somebody-elses.html", "Not ours")
        val a = opened()
        a.findViewById<View>(R.id.galleryReportsButton).performClick()
        waitFor("the list") { a.reportRows().size == 2 }
        assertEquals("Reports", a.heading())
        assertFalse(a.shown(R.id.galleryFolder))
        assertEquals(
            listOf("Windows, north side", "Cellar & \"attic\""),
            a.reportRows().map { it.findViewById<TextView>(R.id.reportRowTitle).text.toString() },
        )
        shoot(a, "reports-en")
        val list = ReportsList(a, GalleryStore(a, prefs))
        list.show()
        waitFor("the list again") { a.reportRows().size == 2 }
        val row = a.findViewById<ListView>(R.id.reportsList).adapter.getItem(0)
        list.javaClass.getDeclaredMethod("confirmDelete", row.javaClass).apply { isAccessible = true }.invoke(list, row)
        idle()
        assertEquals("deleted before the answer", 3, File(album, "reports").list()!!.size)
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        waitFor("one left") { a.reportRows().size == 1 }
        assertFalse(File(album, "reports/kelvinscope-report-20261227-204357.html").exists())
        a.findViewById<View>(R.id.galleryBack).performClick()
        assertTrue("back to the snapshots", a.shown(R.id.screenGallery))
        assertFalse(a.shown(R.id.galleryReports))
        assertEquals("Snapshots", a.heading())
        assertTrue(a.shown(R.id.galleryFolder))
    }

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-port-xhdpi")
    fun withoutReportsItSaysHowToMakeOne() {
        put("flir-20261220-183005", "Щиток")
        val a = opened()
        shoot(a, "gallery-ru-small")
        a.findViewById<View>(R.id.galleryReportsButton).performClick()
        waitFor("the message") { a.shown(R.id.reportsMessage) }
        shoot(a, "reports-empty-ru")
    }

    private fun MainActivity.shareThermal() {
        while (shadowOf(this).nextStartedActivity != null) Unit
        val gallery = MainActivity::class.java.getDeclaredField("gallery").apply { isAccessible = true }.get(this)
        GalleryScreen::class.java.getDeclaredMethod("shareThermal", GalleryItem::class.java).apply { isAccessible = true }
            .invoke(gallery, GalleryIndex.group(GalleryStore(this, prefs).files()).single())
    }

    private fun MainActivity.lent(send: Intent): ByteArray {
        val uri = send.clipData!!.getItemAt(0).uri
        assertEquals("$packageName.share", uri.authority)
        val provider = Robolectric.buildContentProvider(ShareProvider::class.java).create(uri.authority).get()
        assertEquals("image/jpeg", provider.getType(uri))
        return ParcelFileDescriptor.AutoCloseInputStream(provider.openFile(uri, "r")).use { it.readBytes() }
    }

    /** Every file in the album, by path, with its bytes. */
    private fun albumBytes(): Map<String, List<Byte>> =
        album.walkTopDown().filter { it.isFile }.associate { it.relativeTo(album).path to it.readBytes().toList() }

    /** A snapshot whose card and counts both carry [PLACE], with a visible photo. */
    private fun putWithPlace(base: String) {
        File(album, "$base.png").writeBytes(card(PLACE))
        val s = ScreenshotTest.scene()
        val meta = mapOf("rotation" to "90", "mirrored" to "true", "latitude" to "52.5208", "longitude" to "13.4094")
        File(album, "raw").mkdirs()
        File(album, "raw/$base.pgm").writeBytes(RawCounts.encode(s.width, s.height, s.raw, Planck.DEVELOPMENT_UNIT, meta))
        val photo = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }
        File(album, "raw/$base-visible.jpg").writeBytes(
            ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray(),
        )
    }

    private fun MainActivity.menuTitles(): List<String> {
        val view = findViewById<View>(R.id.galleryList)
        val more = mutableListOf<View>()
        fun collect(v: View) {
            if (v.id == R.id.tileMore) more += v
            if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
        }
        collect(view)
        more.single().performClick()
        idle()
        val menu = org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu().menu
        return (0 until menu.size()).map { menu.getItem(it).title.toString() }
    }

    @Test
    fun theThermalJpegIsOfferedOnlyForASnapshotWithCounts() {
        put("flir-20261220-183005")
        assertEquals(listOf("Share", "Share as Thermal JPEG", "Add to a report", "Delete"), opened().menuTitles())
    }

    @Test
    fun aCardWithoutCountsHasNoThermalJpeg() {
        put("flir-20261220-183005", counts = false)
        assertEquals(listOf("Share", "Delete"), opened().menuTitles())
    }

    @Test
    fun aSnapshotIsSharedAsAThermalJpegMadeInTheCache() {
        put("flir-20261220-183005")
        val before = albumBytes()
        val a = opened()
        a.shareThermal()
        val send = a.sent()
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("image/jpeg", send.type)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(send.clipData!!.getItemAt(0).uri.toString().endsWith("flir-20261220-183005-thermal.jpg"))
        val jpeg = a.lent(send)
        assertEquals(0xFF, jpeg[0].toInt() and 0xFF)
        assertEquals(0xD8, jpeg[1].toInt() and 0xFF)
        assertTrue(FffReader.read(jpeg).sameAs(CameraConstants.BUILT_IN))
        // A picture any decoder opens: the card, 800 x 600 turned upright.
        val picture = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(600, picture.width)
        assertEquals(800, picture.height)
        assertEquals("the originals were changed or added to", before, albumBytes())
    }

    @Test
    fun theThermalJpegLeavesThePlaceOutWhenAsked() {
        putWithPlace("flir-20261220-183005")
        val before = albumBytes()
        val a = opened()
        a.shareThermal()
        var dialog: AlertDialog? = null
        waitFor("the question") { dialog = ShadowDialog.getLatestDialog() as? AlertDialog; dialog != null }
        assertEquals("sent before the answer", null, shadowOf(a).peekNextStartedActivity())
        shadowOf(dialog).clickOnItem(0)
        val jpeg = a.lent(a.sent())
        File("build/screenshots").apply { mkdirs() }.resolve("thermal-jpeg-shared.jpg").writeBytes(jpeg)
        val text = String(jpeg, Charsets.ISO_8859_1)
        assertTrue(text.contains("rotation=90\n"))
        assertFalse("coordinates in the counts' header", text.contains("latitude") || text.contains("longitude"))
        assertFalse("coordinates in the picture's caption", text.contains(PLACE))
        // The visible photo rides along as the EmbeddedImage.
        val photo = File(album, "raw/flir-20261220-183005-visible.jpg").readBytes()
        assertTrue(java.util.Collections.indexOfSubList(jpeg.toList(), photo.toList()) > 0)
        assertEquals(before, albumBytes())
    }

    @Test
    fun theThermalJpegSaysWhatTheEditorSays() {
        put("flir-20261220-183005", "as shot")
        val json = File(album, "raw/flir-20261220-183005.json")
        json.writeText(SnapshotMarkup.parse(json.readText())!!.copy(emissivity = 0.61, reflectedC = 31, note = "edited").encode())
        val before = albumBytes()
        val a = opened()
        a.shareThermal()
        val jpeg = a.lent(a.sent())
        val text = String(jpeg, Charsets.ISO_8859_1)
        assertTrue(text.contains("emissivity=0.61\n"))
        assertTrue(text.contains("note=edited\n"))
        assertFalse(text.contains("as shot"))
        // CameraInfo, little-endian: emissivity and, 8 bytes on, the reflected temperature.
        val pair = java.nio.ByteBuffer.allocate(12).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putFloat(0.61f).putFloat(1f).putFloat((31 + 273.15).toFloat()).array()
        assertTrue(java.util.Collections.indexOfSubList(jpeg.toList(), pair.toList()) > 0)
        assertEquals("the snapshot was changed", before, albumBytes())
    }

    @Test
    fun theThermalJpegKeepsThePlaceWhenAsked() {
        putWithPlace("flir-20261220-183005")
        val a = opened()
        a.shareThermal()
        waitFor("the question") { ShadowDialog.getLatestDialog() is AlertDialog }
        shadowOf(ShadowDialog.getLatestDialog() as AlertDialog).clickOnItem(1)
        val text = String(a.lent(a.sent()), Charsets.ISO_8859_1)
        assertTrue(text.contains("latitude=52.5208\n"))
    }

    private companion object {
        const val AUTHORITY = "com.android.externalstorage.documents"
        const val PLACE = "52.5208, 13.4094"
        const val ALBUM = "primary:Pictures/Kelvinscope"
    }
}
