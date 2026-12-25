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
 * The spot numbers at the right end of the log's graph. Each spot's line is labelled
 * with its number in the line's own colour, level with where the line ends, so the
 * graph needs no legend: room on the picture is scarce.
 *
 * Lines that end close together would put their numbers on top of each other, so the
 * labels are pushed apart vertically, each as little as it can be.
 */
object TrendLabels {

    /** The label for series [index] of [TrendBuffer.snapshot]: spots get their number, Max and Min none. */
    fun labelFor(index: Int): String? = if (index >= 2) (index - 1).toString() else null

    /** The series' last reading, where its line ends; NaN if it has none. */
    fun lastValue(values: FloatArray): Float {
        for (i in values.indices.reversed()) if (!values[i].isNaN()) return values[i]
        return Float.NaN
    }

    /**
     * Label centres, in the order of [wanted], at least [gap] apart and within
     * [top]..[bottom], keeping their order and moving each as little as possible:
     * a crowded group spreads evenly about its middle.
     *
     * If the height cannot hold them all [gap] apart, they share it evenly instead,
     * in the order they were wanted.
     */
    fun spread(wanted: FloatArray, gap: Float, top: Float, bottom: Float): FloatArray {
        val n = wanted.size
        val out = FloatArray(n)
        if (n == 0) return out
        val order = wanted.indices.sortedWith(compareBy({ wanted[it] }, { it }))
        if (n == 1) {
            out[0] = wanted[0].coerceIn(top, bottom)
            return out
        }
        if ((n - 1) * gap > bottom - top) {
            val step = (bottom - top) / (n - 1)
            for ((k, i) in order.withIndex()) out[i] = top + k * step
            return out
        }
        // Groups of labels that sit gap apart, each held as its first label's
        // position. A group starts where the mean of its members' wishes puts it,
        // and swallows the group before it whenever the two would overlap.
        val firsts = ArrayList<Int>()  // index into order of each group's first label
        val starts = ArrayList<Float>()
        val sums = ArrayList<Float>()
        fun place(g: Int, end: Int): Float {
            val size = end - firsts[g]
            return (sums[g] / size).coerceIn(top, bottom - (size - 1) * gap)
        }
        for (k in 0 until n) {
            firsts += k
            sums += wanted[order[k]]
            starts += 0f
            var g = firsts.size - 1
            starts[g] = place(g, k + 1)
            while (g > 0) {
                val prevEnd = firsts[g]
                val prevLast = starts[g - 1] + (prevEnd - 1 - firsts[g - 1]) * gap
                if (starts[g] - prevLast >= gap) break
                // Merge: each member's wish is shifted back by its distance from the
                // new first label, so the mean is of where the group should start.
                val shift = (firsts[g] - firsts[g - 1]) * gap
                sums[g - 1] += sums[g] - shift * (k + 1 - firsts[g])
                firsts.removeAt(g)
                sums.removeAt(g)
                starts.removeAt(g)
                g--
                starts[g] = place(g, k + 1)
            }
        }
        for (g in firsts.indices) {
            val end = if (g + 1 < firsts.size) firsts[g + 1] else n
            for (k in firsts[g] until end) out[order[k]] = starts[g] + (k - firsts[g]) * gap
        }
        return out
    }
}
