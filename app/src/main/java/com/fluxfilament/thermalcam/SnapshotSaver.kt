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

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes a snapshot to the phone's picture gallery.
 *
 * PNG, not JPEG: at 80x60 every pixel is a measurement, and JPEG's ringing around
 * the hard edges of a thermal image would corrupt exactly the parts worth looking
 * at, for no meaningful saving on a file this small.
 *
 * Each shutter press writes two files under the same name. The album itself gets the
 * card from [SnapshotCard] - the picture with the scale, the spots and the settings
 * on it, which is what anyone looking at a thermal image actually needs. A [RAW]
 * subfolder gets the sensor's own pixels, nothing interpolated and nothing drawn
 * over, so the measurement survives whatever the card's layout later becomes.
 */
object SnapshotSaver {

    private const val ALBUM = "Kelvinscope"

    /** Where the untouched sensor picture goes, beside the album rather than in it. */
    internal const val RAW = "raw"

    class Result(val displayPath: String)

    /** A name for both files of one shutter press, so the pair stays obvious. */
    fun nameFor(takenAt: Date): String =
        "flir-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(takenAt) + ".png"

    /**
     * Writes [bitmap] as [name]. [subfolder] puts it under the album rather than in
     * it; the returned path is what to tell the user. A [note] goes into the file as
     * a PNG `Comment`, so it travels with the picture wherever it is sent; a [place]
     * (already [SnapshotPlace.format]ted) under [SnapshotPlace.PNG_KEY], and with it
     * the card's [caption], from which the place can be taken out again.
     */
    fun save(
        context: Context,
        bitmap: Bitmap,
        name: String,
        subfolder: String? = null,
        note: String? = null,
        place: String? = null,
        caption: String? = null,
    ): Result {
        val png = encode(bitmap, note, place, caption)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(context, png, name, subfolder)
        } else {
            saveToAppStorage(context, png, name, subfolder)
        }
    }

    /** The sensor's own pixels, kept out of the album so the gallery shows one picture. */
    fun saveRaw(context: Context, bitmap: Bitmap, name: String, note: String? = null, place: String? = null): Result =
        save(context, bitmap, name, RAW, note, place)

    /**
     * The PNG bytes, with the note in them. Encoded in memory rather than straight
     * into the file: Bitmap.compress cannot add text, so the chunk goes in afterwards.
     * At 80x60 and a 1000-pixel card that is well under a megabyte.
     */
    internal fun encode(
        bitmap: Bitmap,
        note: String?,
        place: String? = null,
        caption: String? = null,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
            throw IllegalStateException("PNG encoding failed")
        }
        var png = out.toByteArray()
        // Each chunk goes in right after the header, so the last added is read first:
        // the note before the place, as on the card.
        if (place != null && caption != null) png = PngText.withText(png, SnapshotCard.CAPTION_KEY, caption)
        if (place != null) png = PngText.withText(png, SnapshotPlace.PNG_KEY, place)
        if (note != null) png = PngText.withText(png, PngText.COMMENT, note)
        return png
    }

    /**
     * Any other file - the counts of a snapshot, a spot log - written as is. Images go
     * beside the pictures; anything MediaStore will not take as an image goes to
     * Downloads/Kelvinscope, which accepts every type.
     */
    fun saveBytes(context: Context, bytes: ByteArray, name: String, mime: String, subfolder: String? = null): Result {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
                ?: throw IllegalStateException("no external storage available")
            val dir = if (subfolder == null) base else File(base, subfolder)
            dir.mkdirs()
            val file = File(dir, name)
            file.writeBytes(bytes)
            return Result(file.absolutePath)
        }
        val album = if (subfolder == null) ALBUM else "$ALBUM/$subfolder"
        val targets = buildList {
            if (mime.startsWith("image/")) {
                add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_PICTURES}/$album")
            }
            add(MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/$album")
        }
        var last: Exception? = null
        for ((collection, relative) in targets) {
            try {
                writeEntry(context, collection, relative, name, mime, bytes)
                return Result("$relative/$name")
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("nowhere to save")
    }

    private fun writeEntry(
        context: Context,
        collection: android.net.Uri,
        relative: String,
        name: String,
        mime: String,
        bytes: ByteArray,
    ) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("MediaStore refused to create an entry")
        try {
            resolver.openOutputStream(uri).use { out ->
                checkNotNull(out) { "MediaStore returned no output stream" }
                out.write(bytes)
            }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    }

    /** The counts behind a snapshot, under the same name as its pictures. */
    fun saveCounts(context: Context, bytes: ByteArray, pngName: String): Result =
        saveBytes(context, bytes, pngName.removeSuffix(".png") + "." + RawCounts.EXTENSION, RawCounts.MIME, RAW)

    /** The name of the visible photo of the snapshot [pngName]. */
    fun visibleName(pngName: String): String = pngName.removeSuffix(".png") + "-visible.jpg"

    /**
     * The name of a further card made from the snapshot [base] at [now]. It starts with
     * the snapshot's own name, so it sorts beside it and is known to belong to it.
     */
    fun extraCardName(base: String, now: Date): String =
        base + EXTRA_CARD + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now) + ".png"

    /** Between a snapshot's name and the time a further card of it was made. */
    internal const val EXTRA_CARD = "-card-"

    /** The name of the markup of the snapshot [pngName]. */
    fun markupName(pngName: String): String = pngName.removeSuffix(".png") + "." + SnapshotMarkup.EXTENSION

    /**
     * The visible-light JPEG of a snapshot as the camera sent it, never re-encoded: that
     * would lose detail for nothing. Only which way up it goes is added, see
     * [JpegOrientation]; the app itself reads the pixels and passes that mark over.
     */
    fun saveVisible(context: Context, jpeg: ByteArray, pngName: String): Result =
        saveBytes(context, jpeg, visibleName(pngName), "image/jpeg", RAW)

    /**
     * The [SnapshotMarkup] of a snapshot, meant to sit beside its counts. MediaStore
     * files only images under Pictures, so on Android 10+ the general Files
     * collection is asked for the same folder first; where a phone refuses a
     * non-image there, it goes to Downloads/Kelvinscope/raw like any other file.
     */
    fun saveMarkup(context: Context, markup: SnapshotMarkup, pngName: String): Result {
        val bytes = markup.encode().toByteArray(Charsets.UTF_8)
        val name = markupName(pngName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative = "${Environment.DIRECTORY_PICTURES}/$ALBUM/$RAW"
            try {
                writeEntry(context, MediaStore.Files.getContentUri("external"), relative, name, SnapshotMarkup.MIME, bytes)
                return Result("$relative/$name")
            } catch (_: Exception) {
                // Refused beside the pictures: fall through to Downloads.
            }
        }
        return saveBytes(context, bytes, name, SnapshotMarkup.MIME, RAW)
    }

    /**
     * Android 10+: MediaStore takes the file into shared storage with no storage
     * permission at all. IS_PENDING hides the entry until the bytes are written, so
     * a gallery scanning at the wrong moment never sees a half-file.
     */
    private fun saveViaMediaStore(
        context: Context,
        png: ByteArray,
        name: String,
        subfolder: String?,
    ): Result {
        val album = if (subfolder == null) ALBUM else "$ALBUM/$subfolder"
        val relative = "${Environment.DIRECTORY_PICTURES}/$album"
        writeEntry(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, relative, name, "image/png", png)
        return Result("$relative/$name")
    }

    /**
     * Android 9 and older: shared storage would need WRITE_EXTERNAL_STORAGE, and
     * asking for a broad storage permission to save one small PNG is a bad trade.
     * The app's own external directory needs no permission; the file lands outside
     * the gallery, so the path is reported in full for the user to find it.
     */
    private fun saveToAppStorage(
        context: Context,
        png: ByteArray,
        name: String,
        subfolder: String?,
    ): Result {
        val pictures = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: throw IllegalStateException("no external storage available")
        val dir = if (subfolder == null) pictures else File(pictures, subfolder)
        dir.mkdirs()
        val file = File(dir, name)
        file.writeBytes(png)
        return Result(file.absolutePath)
    }
}
