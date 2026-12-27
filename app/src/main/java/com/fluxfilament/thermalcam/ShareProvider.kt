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

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Lends another app a file made only to be sent: the card without the coordinates, the
 * snapshot as a thermal JPEG, or a report on its way to a browser or a mail.
 *
 * Such a copy has no place among the snapshots, so it lives in the app's cache. The
 * provider is not exported; an app reads one file, and only when handed its address.
 */
class ShareProvider : ContentProvider() {

    override fun onCreate() = true

    /** The file behind [uri], and nothing outside the one folder. */
    private fun file(uri: Uri): File {
        val name = uri.pathSegments.singleOrNull()
        val dir = folder(context!!)
        return dir.listFiles()?.firstOrNull { it.isFile && it.name == name }
            ?: throw FileNotFoundException(uri.toString())
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read only")
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?,
    ): Cursor {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(columns)
        val file = try {
            file(uri)
        } catch (_: FileNotFoundException) {
            return cursor
        }
        cursor.addRow(
            columns.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.length()
                    else -> null
                }
            },
        )
        return cursor
    }

    override fun getType(uri: Uri) =
        when (uri.lastPathSegment?.substringAfterLast('.')) {
            SnapshotReport.EXTENSION -> SnapshotReport.MIME
            "jpg" -> FlirJpeg.MIME
            else -> "image/png"
        }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0

    companion object {
        /** Long enough for a messenger still uploading the one before. */
        private const val KEEP_MS = 60 * 60_000L

        private fun folder(context: Context) = File(context.cacheDir, "share")

        /** Puts [bytes] up under [name], sweeps out old ones, and returns its address. */
        fun lend(context: Context, name: String, bytes: ByteArray): Uri {
            val dir = folder(context).apply { mkdirs() }
            dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > KEEP_MS }?.forEach { it.delete() }
            File(dir, name).writeBytes(bytes)
            return Uri.Builder().scheme("content").authority("${context.packageName}.share").appendPath(name).build()
        }
    }
}
