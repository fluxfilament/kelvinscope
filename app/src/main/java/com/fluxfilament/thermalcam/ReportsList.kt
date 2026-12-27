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
import android.net.Uri
import android.text.format.DateFormat
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** The reports made so far, over the gallery's snapshots: open, share, delete. */
class ReportsList(private val activity: Activity, private val store: GalleryStore) {

    private class Row(val file: StoredFile, val title: String, val made: String)

    private val panel: View = activity.findViewById(R.id.galleryReports)
    private val list: ListView = activity.findViewById(R.id.reportsList)
    private val message: TextView = activity.findViewById(R.id.reportsMessage)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "flir-reports").apply { isDaemon = true } }
    private var rows: List<Row> = emptyList()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val view = recycled ?: activity.layoutInflater.inflate(R.layout.row_report, parent, false)
            val row = rows[position]
            view.findViewById<TextView>(R.id.reportRowTitle).text = row.title
            view.findViewById<TextView>(R.id.reportRowDate).text = row.made
            view.setOnClickListener { open(row.file) }
            view.findViewById<View>(R.id.reportRowMore).setOnClickListener { menu(row, it) }
            return view
        }
    }

    init {
        list.adapter = adapter
    }

    val shown: Boolean get() = panel.visibility == View.VISIBLE

    fun show() {
        rows = emptyList()
        adapter.notifyDataSetChanged()
        message.visibility = View.GONE
        panel.visibility = View.VISIBLE
        refresh()
    }

    fun hide() {
        panel.visibility = View.GONE
    }

    fun close() {
        worker.shutdownNow()
    }

    fun refresh() = inBackground({ store.reports().map(::row) }) { outcome ->
        rows = outcome.getOrDefault(emptyList())
        adapter.notifyDataSetChanged()
        message.setText(if (outcome.isFailure) R.string.gallery_lost_text else R.string.reports_empty)
        message.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun row(file: StoredFile): Row {
        val title = runCatching { SnapshotReport.titleIn(store.head(file, SnapshotReport.HEAD).toString(Charsets.UTF_8)) }
        val made = SnapshotReport.madeAt(file.name)?.let {
            DateFormat.format(DateFormat.getBestDateTimePattern(activity.uiLocale(), "dMMMMyyyyHHmm"), it).toString()
        }
        return Row(file, title.getOrNull() ?: file.name, made.orEmpty())
    }

    private fun menu(row: Row, anchor: View) {
        PopupMenu(activity, anchor).apply {
            menu.add(R.string.gallery_share).setOnMenuItemClickListener { share(row.file); true }
            menu.add(R.string.gallery_delete).setOnMenuItemClickListener { confirmDelete(row); true }
            show()
        }
    }

    private fun open(file: StoredFile) = lend(file) { uri ->
        if (!Outgoing.view(activity, file.name, uri, SnapshotReport.MIME)) {
            toast(activity.getString(R.string.report_no_app))
        }
    }

    private fun share(file: StoredFile) = lend(file) { Outgoing.send(activity, file.name, it, SnapshotReport.MIME) }

    /** A copy goes out, so a browser tab left open does not hold on to the folder. */
    private fun lend(file: StoredFile, then: (Uri) -> Unit) =
        inBackground({ ShareProvider.lend(activity, file.name, store.read(file)) }) { outcome ->
            outcome.onSuccess(then).onFailure {
                toast(activity.getString(R.string.report_not_read, it.message ?: it.javaClass.simpleName))
            }
        }

    private fun confirmDelete(row: Row) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.report_delete_title)
            .setMessage(activity.getString(R.string.report_delete_text, row.title))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.gallery_delete) { _, _ -> delete(row.file) }
            .show()
    }

    private fun delete(file: StoredFile) = inBackground({ store.delete(file) }) { outcome ->
        if (outcome.getOrDefault(false) != true) toast(activity.getString(R.string.gallery_delete_failed, file.name))
        refresh()
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private fun <T> inBackground(work: () -> T, then: (Result<T>) -> Unit) {
        worker.execute {
            val outcome = runCatching(work)
            outcome.exceptionOrNull()?.let { Log.w("Kelvinscope", "reports", it) }
            activity.runOnUiThread { if (!activity.isDestroyed) then(outcome) }
        }
    }
}
