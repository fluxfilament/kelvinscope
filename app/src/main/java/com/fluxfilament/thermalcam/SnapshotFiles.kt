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

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A saved snapshot read back: the counts, and what was found beside them. */
class OpenedSnapshot(
    /** The name shared by all files of the snapshot, without an extension. */
    val base: String,
    val counts: RawCounts.Decoded,
    /** The conversion it was saved with. */
    val planck: Planck,
    /** What was drawn over it, or null: saved before 0.5, or the file is not to be had. */
    val markup: SnapshotMarkup?,
    /** The camera's visible photo, or null when there was none. */
    val visible: ByteArray?,
) {
    /** When it was taken: from the counts file, else from the name, else null. */
    val takenAt: Date? get() = takenAt(counts.meta["taken_at"], base)

    /** The conversion as last set in the editor, or [planck] when that was never touched. */
    val edited: Planck get() = planck.copy(
        emissivity = markup?.emissivity ?: planck.emissivity,
        reflectedTemperature = markup?.reflectedC?.let { it + KELVIN } ?: planck.reflectedTemperature,
    )

    /** [counts] with the header saying what the editor says: [edited] and the note. */
    val editedCounts: RawCounts.Decoded get() {
        val markup = markup ?: return counts
        val meta = LinkedHashMap(counts.meta)
        // Only what was edited: the header's own digits stay as they are.
        markup.emissivity?.let { meta["emissivity"] = it.toString() }
        markup.reflectedC?.let { meta["reflected_k"] = (it + KELVIN).toString() }
        if (markup.note == null) meta.remove("note") else meta["note"] = markup.note
        return RawCounts.Decoded(counts.width, counts.height, counts.raw, meta)
    }

    /** Where it was taken, [SnapshotPlace.format]ted; null when that was not kept. */
    val place: String? get() {
        val (lat, lon) = markup?.place ?: run {
            val lat = counts.meta["latitude"]?.toDoubleOrNull() ?: return null
            val lon = counts.meta["longitude"]?.toDoubleOrNull() ?: return null
            lat to lon
        }
        return SnapshotPlace.format(lat, lon)
    }

    companion object {
        private const val KELVIN = 273.15

        fun takenAt(meta: String?, base: String): Date? =
            parse("yyyy-MM-dd'T'HH:mm:ssXXX", meta)
                ?: parse("yyyyMMdd-HHmmss", base.removePrefix("flir-").take(15))

        private fun parse(pattern: String, text: String?): Date? = try {
            text?.let { SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(it) }
        } catch (_: ParseException) {
            null
        }
    }
}

/**
 * Reads a snapshot back from the one file the user picked.
 *
 * The system picker grants that file alone, not its folder. The markup and the photo
 * beside it are asked of MediaStore instead, which shows an app its own files without
 * any permission. Markup written through the gallery's folder is not in there, and is
 * read back the way it was written, through [GalleryStore]. After a reinstall Android no longer counts them as its own; the
 * snapshot then opens on its counts alone, as one saved before the markup existed.
 */
object SnapshotFiles {

    /** Throws when the file is not a snapshot's counts. */
    fun open(context: Context, uri: Uri, gallery: GalleryStore): OpenedSnapshot {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw java.io.IOException("empty")
        val base = (displayName(context, uri) ?: "snapshot").substringBeforeLast('.')
        return assemble(
            base,
            bytes,
            gallery.markup(base) ?: sibling(context, SnapshotSaver.markupName(base)),
            sibling(context, SnapshotSaver.visibleName(base)),
        )
    }

    /** The snapshot out of its files' bytes. Throws when [pgm] is not a snapshot's counts. */
    fun assemble(base: String, pgm: ByteArray, markup: ByteArray?, visible: ByteArray?): OpenedSnapshot {
        val counts = RawCounts.decode(pgm)
        val planck = RawCounts.planckOf(counts.meta)
            ?: throw IllegalArgumentException("no conversion in the file")
        return OpenedSnapshot(base, counts, planck, SnapshotMarkup.parse(markup?.toString(Charsets.UTF_8)), visible)
    }

    fun displayName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (_: Exception) {
        null
    }

    /** One of the app's own files called [name], the newest if there are several, or null. */
    fun sibling(context: Context, name: String): ByteArray? = try {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // Where SnapshotSaver.saveBytes puts them on these versions.
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
                ?.let { File(File(it, SnapshotSaver.RAW), name) }
                ?.takeIf { it.isFile }?.readBytes()
        } else {
            find(context, name)?.let { context.contentResolver.openInputStream(it) }?.use { it.readBytes() }
        }
    } catch (_: Exception) {
        // Gone, or no longer ours: the snapshot opens without it.
        null
    }

    /**
     * Puts [markup] in place of what the snapshot [base] had, wherever that is, or
     * beside its counts when it had none. The counts file is never touched.
     */
    fun saveMarkup(context: Context, gallery: GalleryStore, base: String, markup: SnapshotMarkup) {
        val bytes = markup.encode().toByteArray(Charsets.UTF_8)
        if (gallery.replaceMarkup(base, bytes) || replaceSibling(context, SnapshotSaver.markupName(base), bytes)) return
        if (!gallery.saveMarkup(markup, base)) SnapshotSaver.saveMarkup(context, markup, base)
    }

    private fun replaceSibling(context: Context, name: String, bytes: ByteArray): Boolean {
        // On older versions SnapshotSaver writes to the same path again anyway.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        replace(context, find(context, name) ?: return false, bytes)
        return true
    }

    /** Overwrites [uri], and puts the old content back when that goes wrong halfway. */
    fun replace(context: Context, uri: Uri, bytes: ByteArray) {
        val resolver = context.contentResolver
        fun write(content: ByteArray) = resolver.openOutputStream(uri, "wt").use {
            (it ?: throw java.io.IOException("no output stream")).write(content)
        }
        val before = resolver.openInputStream(uri)?.use { it.readBytes() }
        try {
            write(bytes)
        } catch (e: Exception) {
            if (before != null) runCatching { write(before) }
            throw e
        }
    }

    /** Deletes one of the app's own files called [name], if there is one. */
    fun deleteSibling(context: Context, name: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            find(context, name)?.let { context.contentResolver.delete(it, null, null) }
        } catch (_: Exception) {
            // Not ours to delete.
        }
    }

    private fun find(context: Context, name: String): Uri? {
        val files = MediaStore.Files.getContentUri("external")
        return context.contentResolver.query(
            files,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(name),
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(files, c.getLong(0)) else null }
    }
}
