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

/**
 * Where the isotherm's thresholds fall on the colour scale.
 *
 * A green patch on the picture says "inside the band" but not where the band is; the
 * mark on the scale says it in the same place the other temperatures are read. Shared
 * by the live scale and the card's, for the same reason [ScaleTicks] is.
 *
 * Placed by count, like the ticks, so a mark sits exactly where the palette changes to
 * the colour of that temperature. A threshold outside the window cannot sit on the
 * strip at all: it becomes an arrow at the end it lies beyond, which still says
 * "hotter than all of this" without drawing a line past the scale.
 */
object IsothermScale {

    /** Which end of the window a threshold lies beyond. */
    enum class Off { BELOW, ABOVE }

    /**
     * One threshold on the strip: [fraction] from 0 at the cold end to 1 at the hot
     * one, [off] non-null when the threshold is outside the window (then [fraction] is
     * that end), and [degrees] the threshold in the unit shown.
     */
    data class Mark(val fraction: Float, val off: Off?, val degrees: Int)

    /**
     * The isotherm's thresholds on a strip spanning [rawLo]..[rawHi] counts, low first.
     * One mark for above or below, two for between; none without an isotherm, or when
     * the window is empty or a threshold cannot be converted.
     */
    fun marks(iso: Isotherm?, planck: Planck, rawLo: Float, rawHi: Float, unit: TempUnit): List<Mark> {
        if (iso == null) return emptyList()
        val span = rawHi - rawLo
        if (!(span > 0f)) return emptyList()
        val (lo, hi) = iso.celsiusBand()
        val out = ArrayList<Mark>(2)
        for (c in listOfNotNull(lo, hi)) {
            val raw = planck.celsiusToRaw(c.toDouble())
            if (raw.isNaN()) return emptyList()
            val fraction = ((raw - rawLo) / span).toFloat()
            // A hair of slack, so a threshold set to exactly the window's end (a pinned
            // range of 20-40 with the isotherm at 40) stays a line, not an arrow.
            out += when {
                fraction < -EDGE_SLACK -> Mark(0f, Off.BELOW, unit.whole(c))
                fraction > 1f + EDGE_SLACK -> Mark(1f, Off.ABOVE, unit.whole(c))
                else -> Mark(fraction.coerceIn(0f, 1f), null, unit.whole(c))
            }
        }
        return out
    }

    /**
     * Whether a degree tick at [tick] would collide with a mark's label. [room] is a
     * label's width as a fraction of the strip. A mark's label is centred on it; an
     * arrow's sits against its end, inside the strip.
     */
    fun crowds(tick: Float, marks: List<Mark>, room: Float): Boolean = marks.any {
        val centre = when (it.off) {
            null -> it.fraction
            Off.BELOW -> room / 2f
            Off.ABOVE -> 1f - room / 2f
        }
        kotlin.math.abs(tick - centre) < room
    }

    /** Counts are whole numbers; a threshold rounding onto the end is on the scale. */
    private const val EDGE_SLACK = 0.002f
}
