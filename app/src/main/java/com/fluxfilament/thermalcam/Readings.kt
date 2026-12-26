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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What the tools on a picture read, in words: the live screen and the snapshot screen
 * both label their spots, areas and line through this, so the same frame can never
 * read differently on the two.
 *
 * Holds the conversion it was made with. One is made per frame, so every number on a
 * picture comes from the same emissivity even if a slider moves meanwhile.
 */
class Readings(
    private val context: Context,
    private val planck: Planck,
    private val unit: TempUnit,
    private val locale: Locale,
) {
    fun number(value: Double, digits: Int = 1): String =
        if (value.isNaN()) context.getString(R.string.stat_none)
        else String.format(locale, "%.${digits}f", value)

    /** A reading on the picture, unit hard against the figure: "21.5°C". */
    fun reading(celsius: Double): String = number(unit.of(celsius)) + unit.symbol

    /** A whole-degree setting in a sentence: "40 °C". */
    fun signedPercent(share: Float): String =
        (if (share < 0) "−" else "+") + String.format(locale, "%.1f", kotlin.math.abs(share) * 100)

    fun whole(celsius: Int?): String =
        if (celsius == null) context.getString(R.string.stat_none) else "${unit.whole(celsius)} ${unit.symbol}"

    private fun raw(counts: Int): String = reading(planck.rawToCelsius(counts))

    /** [delta]: every spot after the first also says how far it is from spot 1. */
    fun spots(frame: ThermalFrame, positions: List<Spot>, delta: Boolean): List<SpotLabel> {
        val celsius = positions.map { planck.rawToCelsius(frame.rawAt(it.u, it.v)) }
        return positions.mapIndexed { index, spot ->
            val reading = reading(celsius[index])
            // Spot 1 is the reference: "how much hotter is this contact than that one".
            val text = if (delta && index > 0) {
                val d = celsius[index] - celsius[0]
                reading + " Δ" + (if (d < 0) "−" else "+") + number(unit.difference(abs(d)))
            } else {
                reading
            }
            SpotLabel(spot.u, spot.v, index + 1, text)
        }
    }

    fun extremes(frame: ThermalFrame): List<ExtremeLabel> {
        val e = Extremes.of(frame)
        return listOf(
            ExtremeLabel(e.cold.u, e.cold.v, hot = false, raw(e.coldRaw)),
            ExtremeLabel(e.hot.u, e.hot.v, hot = true, raw(e.hotRaw)),
        )
    }

    fun areas(frame: ThermalFrame, positions: List<Area>): List<AreaLabel> =
        positions.mapIndexed { index, area ->
            val st = MeasureAreas.stats(frame, area)
            AreaLabel(
                area, index + 1,
                context.getString(R.string.area_readings, raw(st.maxRaw), raw(st.meanRaw.roundToInt()), raw(st.minRaw)),
            )
        }

    fun line(frame: ThermalFrame, a: Spot, b: Spot): LineLabel {
        val r = LineProfile.sample(frame.raw, frame.width, frame.height, a, b)
        val profile = FloatArray(r.samples.size) { planck.rawToCelsius(r.samples[it]).toFloat() }
        return LineLabel(
            a, b,
            // Three lines like an area's: in one, the block was too wide to sit
            // beside an upright line in a portrait picture.
            context.getString(R.string.area_readings, raw(r.maxRaw), raw(r.meanRaw.roundToInt()), raw(r.minRaw)),
            profile,
            "${number(unit.of(planck.rawToCelsius(r.maxRaw)))}°",
            "${number(unit.of(planck.rawToCelsius(r.minRaw)))}°",
        )
    }

    /** The isotherm as a card names it: painted green, or as heat on the photo. */
    fun isothermNote(isotherm: Isotherm, fusion: Boolean): String {
        val (lo, hi) = isotherm.celsiusBand()
        if (fusion) {
            // The same band, said without the green.
            val range = when (isotherm.mode) {
                IsothermMode.ABOVE -> "> ${whole(lo)}"
                IsothermMode.BELOW -> "< ${whole(hi)}"
                IsothermMode.BETWEEN -> "${unit.whole(lo!!)}…${whole(hi)}"
            }
            return context.getString(R.string.card_fusion, range)
        }
        return when (isotherm.mode) {
            IsothermMode.ABOVE -> context.getString(R.string.card_iso_above, whole(lo))
            IsothermMode.BELOW -> context.getString(R.string.card_iso_below, whole(hi))
            IsothermMode.BETWEEN -> context.getString(R.string.card_iso_between, whole(lo), whole(hi))
        }
    }
}
