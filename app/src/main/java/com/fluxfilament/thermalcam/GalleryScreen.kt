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
import android.content.ClipData
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.DateFormat
import android.util.Log
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * The saved snapshots by day, newest first: open, share, delete.
 *
 * The folder is read and the thumbnails decoded on one background thread of its own;
 * the list holds only what is on screen and a few dozen thumbnails.
 */
class GalleryScreen(
    private val activity: Activity,
    prefs: SharedPreferences,
    /** Starts the folder dialog; its answer comes back through [onFolder]. */
    private val pickFolder: (Intent) -> Unit,
    /** Shows a snapshot that has its counts. */
    private val openSnapshot: (OpenedSnapshot) -> Unit,
) {
    private class Thumb(val picture: Bitmap?, val note: String?)

    private val store = GalleryStore(activity, prefs)
    private val list: ListView = activity.findViewById(R.id.galleryList)
    private val message: View = activity.findViewById(R.id.galleryMessage)
    private val messageText: TextView = activity.findViewById(R.id.galleryMessageText)
    private val choose: View = activity.findViewById(R.id.galleryChoose)
    private val folderButton: View = activity.findViewById(R.id.galleryFolder)
    private val large: ImageView = activity.findViewById(R.id.galleryPicture)

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "flir-gallery").apply { isDaemon = true } }
    private val thumbs = LruCache<String, Thumb>(60)
    private var rows: List<GalleryRow> = emptyList()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position] is GalleryRow.Day) 0 else 1
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = false
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View =
            when (val row = rows[position]) {
                is GalleryRow.Day -> heading(row, recycled as TextView?)
                is GalleryRow.Items -> tiles(row, recycled as LinearLayout?, parent)
            }
    }

    init {
        list.adapter = adapter
        choose.setOnClickListener { pickFolder(store.pickIntent()) }
        folderButton.setOnClickListener { pickFolder(store.pickIntent()) }
        large.setOnClickListener { closeLarge() }
    }

    /** The folder dialog's answer. */
    fun onFolder(tree: Uri) {
        try {
            store.remember(tree)
        } catch (e: SecurityException) {
            Log.e(TAG, "folder not granted", e)
        }
        thumbs.evictAll()
        refresh()
    }

    /** Reads the folder again; called whenever the screen comes to the front. */
    fun refresh() {
        if (store.folder == null) {
            say(R.string.gallery_pick_text, offerFolder = true)
            return
        }
        inBackground({ GalleryIndex.group(store.files()) }) { outcome ->
            outcome.onFailure { say(R.string.gallery_lost_text, offerFolder = true) }
            outcome.onSuccess { items ->
                rows = GalleryIndex.rows(items, COLUMNS)
                adapter.notifyDataSetChanged()
                if (items.isEmpty()) say(R.string.gallery_empty_text, offerFolder = false) else showList()
            }
        }
    }

    /** True when back closed the large picture rather than the gallery. */
    fun handleBack(): Boolean {
        if (large.visibility != View.VISIBLE) return false
        closeLarge()
        return true
    }

    fun close() {
        worker.shutdownNow()
    }

    private fun showList() {
        message.visibility = View.GONE
        list.visibility = View.VISIBLE
        folderButton.visibility = View.VISIBLE
    }

    private fun say(text: Int, offerFolder: Boolean) {
        rows = emptyList()
        adapter.notifyDataSetChanged()
        messageText.setText(text)
        choose.visibility = if (offerFolder) View.VISIBLE else View.GONE
        // One way to the dialog at a time.
        folderButton.visibility = if (offerFolder) View.GONE else View.VISIBLE
        list.visibility = View.GONE
        message.visibility = View.VISIBLE
    }

    private fun <T> inBackground(work: () -> T, then: (Result<T>) -> Unit) {
        worker.execute {
            val outcome = runCatching(work)
            outcome.exceptionOrNull()?.let { Log.w(TAG, "gallery", it) }
            activity.runOnUiThread { if (!activity.isDestroyed) then(outcome) }
        }
    }

    // --- the list -----------------------------------------------------------------

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private fun heading(row: GalleryRow.Day, recycled: TextView?): View {
        val view = recycled ?: TextView(activity, null, 0, R.style.Ff_Eyebrow).apply {
            setPadding(dp(4), dp(18), dp(4), dp(8))
        }
        return view.apply { text = date(row.day) }
    }

    private fun date(day: String): String = try {
        val locale = activity.uiLocale()
        SimpleDateFormat("yyyyMMdd", Locale.US).apply { isLenient = false }.parse(day)
            ?.let { DateFormat.format(DateFormat.getBestDateTimePattern(locale, "dMMMMyyyy"), it).toString() } ?: day
    } catch (_: ParseException) {
        day
    }

    private fun tiles(row: GalleryRow.Items, recycled: LinearLayout?, parent: ViewGroup): View {
        val line = recycled ?: LinearLayout(activity)
        line.removeAllViews()
        for (column in 0 until COLUMNS) {
            val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            params.setMargins(dp(4), 0, dp(4), dp(8))
            val item = row.items.getOrNull(column)
            line.addView(if (item == null) Space(activity) else tile(item, parent), params)
        }
        return line
    }

    private fun tile(item: GalleryItem, parent: ViewGroup): View {
        val view = activity.layoutInflater.inflate(R.layout.tile_gallery, parent, false)
        val picture: ImageView = view.findViewById(R.id.tilePicture)
        val note: TextView = view.findViewById(R.id.tileNote)
        // "18:30" from flir-20261220-183005.
        val time = item.base.drop(14).let { "${it.take(2)}:${it.drop(2).take(2)}" }
        note.text = time
        view.contentDescription = "${date(item.day)}, $time"
        fun fill(thumb: Thumb) {
            picture.setImageBitmap(thumb.picture)
            if (thumb.note != null) {
                note.text = activity.getString(R.string.gallery_time_note, time, thumb.note)
                view.contentDescription = "${date(item.day)}, $time, ${thumb.note}"
            }
        }
        val file = item.picture
        if (file != null) {
            val ready = thumbs.get(file.id)
            if (ready != null) {
                fill(ready)
            } else {
                inBackground({ thumb(file) }) { outcome ->
                    val thumb = outcome.getOrDefault(Thumb(null, null))
                    thumbs.put(file.id, thumb)
                    // A tile is never reused for another snapshot, only thrown away.
                    fill(thumb)
                }
            }
        }
        view.setOnClickListener { open(item) }
        view.findViewById<View>(R.id.tileMore).setOnClickListener { menu(item, it) }
        return view
    }

    private fun thumb(file: StoredFile): Thumb {
        val bytes = store.read(file)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        var sample = 1
        while (size.outWidth / (sample * 2) >= THUMB_PX) sample *= 2
        val picture = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample },
        )
        return Thumb(picture, runCatching { PngText.read(bytes)[PngText.COMMENT] }.getOrNull())
    }

    // --- what a snapshot can do -------------------------------------------------------

    private fun open(item: GalleryItem) {
        if (item.counts == null) {
            val file = item.picture ?: return
            inBackground({ store.read(file).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }) { outcome ->
                val picture = outcome.getOrNull()
                if (picture == null) {
                    failed(outcome.exceptionOrNull())
                } else {
                    large.setImageBitmap(picture)
                    large.visibility = View.VISIBLE
                    toast(activity.getString(R.string.gallery_no_counts))
                }
            }
            return
        }
        inBackground({ store.open(item) }) { outcome ->
            outcome.onSuccess(openSnapshot).onFailure(::failed)
        }
    }

    private fun failed(e: Throwable?) =
        toast(activity.getString(R.string.review_failed, e?.message ?: e?.javaClass?.simpleName ?: "?"))

    private fun menu(item: GalleryItem, anchor: View) {
        PopupMenu(activity, anchor).apply {
            if (item.picture != null) {
                menu.add(R.string.gallery_share).setOnMenuItemClickListener { share(item.picture); true }
                if (item.counts != null) {
                    menu.add(R.string.gallery_share_flir).setOnMenuItemClickListener { shareFlir(item); true }
                }
            }
            menu.add(R.string.gallery_delete).setOnMenuItemClickListener { confirmDelete(item); true }
            show()
        }
    }

    /** A card that names a place is a street address; whether that goes along is asked. */
    private fun share(card: StoredFile) {
        inBackground({ PngText.read(store.read(card))[SnapshotPlace.PNG_KEY] }) { outcome ->
            outcome.onFailure(::failed).onSuccess { place ->
                if (place == null) {
                    send(card.name, store.uri(card))
                } else {
                    askPlace({ shareWithoutPlace(card) }, { send(card.name, store.uri(card)) })
                }
            }
        }
    }

    private fun askPlace(without: () -> Unit, with: () -> Unit) {
        val choices = arrayOf(
            activity.getString(R.string.share_without_place),
            activity.getString(R.string.share_with_place),
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.share_place_title)
            .setItems(choices) { _, which -> if (which == 0) without() else with() }
            .show()
    }

    /**
     * The snapshot as a FLIR radiometric JPEG, made now from its card, counts and
     * visible photo and lent from the cache: nothing is written beside the originals.
     * The place question is the card's, and the answer covers the counts' header too.
     */
    private fun shareFlir(item: GalleryItem) {
        val card = item.picture ?: return
        inBackground({ PngText.read(store.read(card))[SnapshotPlace.PNG_KEY] }) { outcome ->
            outcome.onFailure(::failed).onSuccess { place ->
                if (place == null) {
                    sendFlir(item, card, keepPlace = false)
                } else {
                    askPlace({ sendFlir(item, card, keepPlace = false) }, { sendFlir(item, card, keepPlace = true) })
                }
            }
        }
    }

    private fun sendFlir(item: GalleryItem, card: StoredFile, keepPlace: Boolean) {
        val name = FlirJpeg.fileName(item.base)
        inBackground({
            val png = store.read(card)
            val picture = if (keepPlace || PngText.read(png)[SnapshotPlace.PNG_KEY] == null) {
                png
            } else {
                SnapshotCard.withoutPlace(activity, png, bare = card.inRaw)
            }
            picture?.let {
                val counts = RawCounts.decode(store.read(item.counts ?: throw IOException("no counts")))
                val visible = item.visible?.let { file -> runCatching { store.read(file) }.getOrNull() }
                ShareProvider.lend(activity, name, FlirJpeg.build(counts, jpeg(it), visible, keepPlace))
            }
        }) { outcome ->
            outcome.onFailure(::failed).onSuccess { uri ->
                // Never with the place instead: the user has just said not to send it.
                if (uri == null) toast(activity.getString(R.string.share_place_failed)) else send(name, uri, FlirJpeg.MIME)
            }
        }
    }

    /** The card as the JPEG the FLIR file's picture has to be. */
    private fun jpeg(png: ByteArray): ByteArray {
        val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size) ?: throw IOException("card not readable")
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
    }

    private fun shareWithoutPlace(card: StoredFile) {
        inBackground({
            SnapshotCard.withoutPlace(activity, store.read(card), bare = card.inRaw)
                ?.let { ShareProvider.lend(activity, card.name, it) }
        }) { outcome ->
            val uri = outcome.getOrNull()
            // Never the original instead: the user has just said not to send it.
            if (uri == null) toast(activity.getString(R.string.share_place_failed)) else send(card.name, uri)
        }
    }

    private fun send(name: String, uri: Uri, mime: String = "image/png") {
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The grant goes with the clip; the chooser hands on only what is in it.
        send.clipData = ClipData.newRawUri(name, uri)
        activity.startActivity(Intent.createChooser(send, null))
    }

    private fun confirmDelete(item: GalleryItem) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.gallery_delete_title)
            .setMessage(R.string.gallery_delete_text)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.gallery_delete) { _, _ -> delete(item) }
            .show()
    }

    private fun delete(item: GalleryItem) {
        inBackground({ store.delete(item) }) { outcome ->
            val left = outcome.getOrElse { listOf(it.message ?: item.base) }
            if (left.isNotEmpty()) toast(activity.getString(R.string.gallery_delete_failed, left.joinToString()))
            refresh()
        }
    }

    private fun closeLarge() {
        large.visibility = View.GONE
        large.setImageDrawable(null)
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private companion object {
        const val TAG = "Kelvinscope"
        const val COLUMNS = 3

        /** Thumbnails are decoded to at least this wide: a third of a phone's screen. */
        const val THUMB_PX = 240

        /** Signs on the card stay clean at 2x zoom; see the protocol notes of 20.12. */
        const val JPEG_QUALITY = 95
    }
}
