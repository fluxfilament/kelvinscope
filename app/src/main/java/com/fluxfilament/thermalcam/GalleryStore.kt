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
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import java.io.IOException

/**
 * The folder the snapshots are in, picked once by the user in the system's own dialog.
 *
 * That pick is what stands in for a storage permission: it covers one folder, survives
 * restarts, and also covers snapshots from before a reinstall, which MediaStore no
 * longer shows the app as its own. It can be taken back, or the folder deleted, at any
 * time; [files] then throws and the gallery asks again.
 */
class GalleryStore(private val context: Context, private val prefs: SharedPreferences) {

    private val resolver get() = context.contentResolver

    /** The picked folder, or null when none was ever picked. */
    val folder: Uri? get() = prefs.getString(PREF_FOLDER, null)?.let(Uri::parse)

    /** The system's folder dialog, opened on Pictures/Kelvinscope where it allows that. */
    fun pickIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            DocumentsContract.buildDocumentUri(STORAGE, "primary:Pictures/$ALBUM"),
        )

    /** Keeps the user's pick for good, and lets go of the one before it. */
    fun remember(tree: Uri) {
        val before = folder
        resolver.takePersistableUriPermission(tree, ACCESS)
        prefs.edit().putString(PREF_FOLDER, tree.toString()).apply()
        if (before != null && before != tree) {
            try {
                resolver.releasePersistableUriPermission(before, ACCESS)
            } catch (_: SecurityException) {
                // Already gone.
            }
        }
    }

    /** Everything in the folder and its `raw`. Throws when the folder is out of reach. */
    fun files(): List<StoredFile> {
        val tree = tree()
        val top = album(tree)
        val raw = rawIn(top)?.let { children(tree, it.id) }.orEmpty()
        return top.filter { !it.directory }.map { StoredFile(it.name, it.id, inRaw = false) } +
            raw.filter { !it.directory }.map { StoredFile(it.name, it.id, inRaw = true) }
    }

    /**
     * Writes the markup of the snapshot [pngName] beside its counts, where MediaStore
     * takes no such file. False, and nothing written, without a folder - or when the
     * folder does not hold those counts: it is then a copy, or somebody else's.
     */
    fun saveMarkup(markup: SnapshotMarkup, pngName: String): Boolean = try {
        val tree = tree()
        val raw = rawIn(album(tree))
        val counts = pngName.removeSuffix(".png") + "." + RawCounts.EXTENSION
        if (raw == null || children(tree, raw.id).none { it.name == counts }) {
            false
        } else {
            val made = DocumentsContract.createDocument(
                resolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, raw.id),
                SnapshotMarkup.MIME,
                SnapshotSaver.markupName(pngName),
            ) ?: throw IOException("not created")
            try {
                resolver.openOutputStream(made).use { out ->
                    (out ?: throw IOException("no output stream")).write(markup.encode().toByteArray(Charsets.UTF_8))
                }
            } catch (e: Exception) {
                // Half a file would be read as the markup before the good one elsewhere.
                DocumentsContract.deleteDocument(resolver, made)
                throw e
            }
            true
        }
    } catch (e: Exception) {
        Log.w("Kelvinscope", "markup not written beside the snapshot", e)
        false
    }

    /** The markup written by [saveMarkup] for the snapshot [base], or null. */
    fun markup(base: String): ByteArray? = try {
        markupFile(base)?.let(::read)
    } catch (_: Exception) {
        null
    }

    /** The reports in the folder, newest first. Throws when the folder is out of reach. */
    fun reports(): List<StoredFile> {
        val tree = tree()
        val folder = album(tree).firstOrNull { it.directory && it.name == REPORTS } ?: return emptyList()
        return children(tree, folder.id)
            .filter { !it.directory && SnapshotReport.madeAt(it.name) != null }
            .map { StoredFile(it.name, it.id, inRaw = false) }
            .sortedByDescending { it.name }
    }

    /**
     * Puts a report beside the snapshots, in a folder of its own, and returns where, for
     * the user to read. Throws when it could not be written; nothing is left then.
     */
    fun saveReport(bytes: ByteArray, name: String): String {
        val tree = tree()
        val album = albumId(tree)
        fun make(parent: String, mime: String, called: String): Uri = DocumentsContract.createDocument(
            resolver, DocumentsContract.buildDocumentUriUsingTree(tree, parent), mime, called,
        ) ?: throw IOException("not created")
        val folder = children(tree, album).firstOrNull { it.directory && it.name == REPORTS }?.id
            ?: DocumentsContract.getDocumentId(make(album, Document.MIME_TYPE_DIR, REPORTS))
        val made = make(folder, SnapshotReport.MIME, name)
        try {
            resolver.openOutputStream(made).use { (it ?: throw IOException("no output stream")).write(bytes) }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, made) }
            throw e
        }
        // "primary:Pictures/Kelvinscope/reports/…": the part after the volume is the path.
        return DocumentsContract.getDocumentId(made).substringAfter(':')
    }

    /** The first [limit] bytes of [file], or all of it when it is shorter. */
    fun head(file: StoredFile, limit: Int): ByteArray =
        resolver.openInputStream(uri(file))?.use { input ->
            val out = ByteArray(limit)
            var n = 0
            while (n < limit) {
                val read = input.read(out, n, limit - n)
                if (read < 0) break
                n += read
            }
            out.copyOf(n)
        } ?: throw IOException(file.name)

    /** False when [file] would not go. */
    fun delete(file: StoredFile): Boolean = try {
        DocumentsContract.deleteDocument(resolver, uri(file))
    } catch (_: Exception) {
        false
    }

    /** Overwrites the markup of [base]; false when there is none in the folder. */
    fun replaceMarkup(base: String, bytes: ByteArray): Boolean {
        val file = try {
            markupFile(base)
        } catch (_: Exception) {
            null
        } ?: return false
        SnapshotFiles.replace(context, uri(file), bytes)
        return true
    }

    private fun markupFile(base: String): StoredFile? {
        val name = SnapshotSaver.markupName(base)
        val tree = tree()
        return rawIn(album(tree))?.let { raw -> children(tree, raw.id).firstOrNull { it.name == name } }
            ?.let { StoredFile(it.name, it.id, inRaw = true) }
    }

    private fun tree(): Uri {
        val tree = folder ?: throw IOException("no folder")
        if (resolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission }) {
            throw IOException("no access")
        }
        return tree
    }

    /** What is in the album itself, also when Pictures was picked and it is one step down. */
    private fun album(tree: Uri): List<Child> {
        val top = children(tree, DocumentsContract.getTreeDocumentId(tree))
        val inside = top.firstOrNull { it.directory && it.name == ALBUM } ?: return top
        return children(tree, inside.id)
    }

    private fun albumId(tree: Uri): String {
        val top = DocumentsContract.getTreeDocumentId(tree)
        return children(tree, top).firstOrNull { it.directory && it.name == ALBUM }?.id ?: top
    }

    private fun rawIn(album: List<Child>): Child? =
        album.firstOrNull { it.directory && it.name == SnapshotSaver.RAW }

    fun uri(file: StoredFile): Uri =
        DocumentsContract.buildDocumentUriUsingTree(folder ?: throw IOException("no folder"), file.id)

    fun read(file: StoredFile): ByteArray =
        resolver.openInputStream(uri(file))?.use { it.readBytes() } ?: throw IOException(file.name)

    /** The snapshot for the snapshot screen. Throws when its counts cannot be read. */
    fun open(item: GalleryItem): OpenedSnapshot {
        val counts = item.counts ?: throw IOException("no counts")
        fun orNull(file: StoredFile?) = try {
            file?.let(::read)
        } catch (_: Exception) {
            null
        }
        return SnapshotFiles.assemble(
            item.base,
            read(counts),
            // Where the phone would not have a .json among pictures, it is in Downloads.
            orNull(item.markup) ?: SnapshotFiles.sibling(context, SnapshotSaver.markupName(item.base)),
            orNull(item.visible),
        )
    }

    /** Deletes every file of [item]; the names of those that would not go. */
    fun delete(item: GalleryItem): List<String> {
        val left = item.files.filterNot { file ->
            try {
                DocumentsContract.deleteDocument(resolver, uri(file))
            } catch (_: Exception) {
                false
            }
        }
        if (item.markup == null) SnapshotFiles.deleteSibling(context, SnapshotSaver.markupName(item.base))
        return left.map { it.name }
    }

    private class Child(val id: String, val name: String, val directory: Boolean)

    private fun children(tree: Uri, parent: String): List<Child> {
        val cursor = resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent),
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
            null, null, null,
        ) ?: throw IOException("folder not readable")
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Child(c.getString(0), c.getString(1) ?: continue, c.getString(2) == Document.MIME_TYPE_DIR))
                }
            }
        }
    }

    private companion object {
        const val PREF_FOLDER = "galleryFolder"
        const val ALBUM = "Kelvinscope"
        const val REPORTS = "reports"
        const val STORAGE = "com.android.externalstorage.documents"
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
