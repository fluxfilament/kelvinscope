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

    companion object {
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
 * any permission. After a reinstall Android no longer counts them as its own; the
 * snapshot then opens on its counts alone, as one saved before the markup existed.
 */
object SnapshotFiles {

    /** Throws when the file is not a snapshot's counts. */
    fun open(context: Context, uri: Uri): OpenedSnapshot {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw java.io.IOException("empty")
        val counts = RawCounts.decode(bytes)
        val planck = RawCounts.planckOf(counts.meta)
            ?: throw IllegalArgumentException("no conversion in the file")
        val base = (displayName(context, uri) ?: "snapshot").substringBeforeLast('.')
        return OpenedSnapshot(
            base,
            counts,
            planck,
            SnapshotMarkup.parse(sibling(context, SnapshotSaver.markupName(base))?.toString(Charsets.UTF_8)),
            sibling(context, SnapshotSaver.visibleName(base)),
        )
    }

    fun displayName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (_: Exception) {
        null
    }

    /** One of the app's own files called [name], the newest if there are several, or null. */
    private fun sibling(context: Context, name: String): ByteArray? = try {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // Where SnapshotSaver.saveBytes puts them on these versions.
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
                ?.let { File(File(it, SnapshotSaver.RAW), name) }
                ?.takeIf { it.isFile }?.readBytes()
        } else {
            val files = MediaStore.Files.getContentUri("external")
            context.contentResolver.query(
                files,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(name),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
                ?.let { id -> context.contentResolver.openInputStream(ContentUris.withAppendedId(files, id)) }
                ?.use { it.readBytes() }
        }
    } catch (_: Exception) {
        // Gone, or no longer ours: the snapshot opens without it.
        null
    }
}
