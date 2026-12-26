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

/** A file in the snapshots' folder: its name, how to reach it, and which folder it is in. */
data class StoredFile(val name: String, val id: String, val inRaw: Boolean)

/** One press of the shutter with every file that belongs to it. */
class GalleryItem(
    /** The name the files share, `flir-20261220-183005`. */
    val base: String,
    /** What to show: the newest card, else the bare sensor picture, else null. */
    val picture: StoredFile?,
    val counts: StoredFile?,
    val markup: StoredFile?,
    val visible: StoredFile?,
    /** All of the above and the rest: what deleting the snapshot deletes. */
    val files: List<StoredFile>,
) {
    /** `20261220`, for the heading over a day's snapshots. */
    val day: String get() = base.removePrefix("flir-").take(8)
}

/** A line of the gallery: a day's heading, or a few snapshots side by side. */
sealed interface GalleryRow {
    data class Day(val day: String) : GalleryRow
    data class Items(val items: List<GalleryItem>) : GalleryRow
}

/**
 * Makes snapshots out of a folder listing. Pure, by names alone: the folder is the
 * user's, and anything in it that is not a snapshot of ours is passed over.
 */
object GalleryIndex {

    /**
     * The shared name, then what tells the file apart. Android puts " (1)" before the
     * extension when a name is taken, which happens to two shots in one second; it is
     * read as part of the shared name, so such a pair stays two snapshots.
     */
    private val NAME = Regex(
        """(flir-\d{8}-\d{6})(-visible|""" + SnapshotSaver.EXTRA_CARD + """\d{8}-\d{6})?( \(\d+\))?\.(png|pgm|json|jpg)""",
    )

    /** Newest first. A snapshot with neither a picture nor counts left is not one. */
    fun group(files: List<StoredFile>): List<GalleryItem> {
        val byBase = linkedMapOf<String, MutableList<Pair<StoredFile, String>>>()
        for (file in files) {
            val m = NAME.matchEntire(file.name) ?: continue
            val (stem, middle, copy, extension) = m.destructured
            val extra = middle.startsWith(SnapshotSaver.EXTRA_CARD)
            val kind = when {
                extra && extension == "png" -> CARD
                middle == "-visible" && extension == "jpg" -> VISIBLE
                middle.isNotEmpty() -> continue
                extension == "png" -> if (file.inRaw) RAW else CARD
                extension == "pgm" -> COUNTS
                extension == "json" -> MARKUP
                else -> continue
            }
            // A second card made in the same second is a copy of the card, not of the shot.
            val base = if (extra) stem else stem + copy
            byBase.getOrPut(base) { mutableListOf() } += file to kind
        }
        return byBase.mapNotNull { (base, members) ->
            fun of(kind: String) = members.filter { it.second == kind }.map { it.first }
            // The shot's own card is the shortest name; later ones sort after it by time.
            val card = of(CARD).maxByOrNull { it.name.removeSuffix(".png") }
            val picture = card ?: of(RAW).firstOrNull()
            val counts = of(COUNTS).firstOrNull()
            if (picture == null && counts == null) null
            else GalleryItem(base, picture, counts, of(MARKUP).firstOrNull(), of(VISIBLE).firstOrNull(), members.map { it.first })
        }.sortedByDescending { it.base }
    }

    /** The grid, [columns] wide, with a heading wherever the day changes. */
    fun rows(items: List<GalleryItem>, columns: Int): List<GalleryRow> {
        val rows = mutableListOf<GalleryRow>()
        for ((day, shots) in items.groupBy { it.day }) {
            rows += GalleryRow.Day(day)
            shots.chunked(columns).forEach { rows += GalleryRow.Items(it) }
        }
        return rows
    }

    private const val CARD = "card"
    private const val RAW = "raw"
    private const val COUNTS = "counts"
    private const val MARKUP = "markup"
    private const val VISIBLE = "visible"
}
