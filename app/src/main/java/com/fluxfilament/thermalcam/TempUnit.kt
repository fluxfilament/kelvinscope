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

import android.content.SharedPreferences
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The unit temperatures are shown in.
 *
 * Only the display changes. Everything the app keeps - thresholds, the scale window,
 * the correction, the .pgm export - stays in degrees Celsius, so switching the unit
 * back and forth never moves a setting by a rounding step.
 */
enum class TempUnit(val symbol: String) {
    CELSIUS("°C"),
    FAHRENHEIT("°F");

    /** A temperature in °C, in this unit. */
    fun of(celsius: Double): Double = if (this == CELSIUS) celsius else celsius * 9.0 / 5.0 + 32.0

    /** A temperature in this unit, back in °C. */
    fun toCelsius(value: Double): Double = if (this == CELSIUS) value else (value - 32.0) * 5.0 / 9.0

    /** A difference of temperatures in °C, in this unit: no zero offset. */
    fun difference(celsius: Double): Double = if (this == CELSIUS) celsius else celsius * 9.0 / 5.0

    /** A whole-degree setting, as the whole number shown for it. */
    fun whole(celsius: Int): Int = of(celsius.toDouble()).roundToInt()

    companion object {
        const val PREF = "tempUnit"

        /** What the preference holds when nothing was picked: follow the phone. */
        const val SYSTEM = "system"

        /**
         * Where Fahrenheit is what people read a thermometer in: the United States
         * and its territories, Liberia, the Bahamas, Belize, the Cayman Islands and
         * the three Pacific states associated with the US.
         */
        private val FAHRENHEIT_REGIONS = setOf(
            "US", "AS", "GU", "MP", "PR", "UM", "VI",
            "LR", "BS", "BZ", "KY", "FM", "MH", "PW",
        )

        /** The unit picked in settings, or the phone's when there is none. */
        fun current(prefs: SharedPreferences, phone: Locale = Locale.getDefault()): TempUnit =
            picked(prefs.getString(PREF, SYSTEM)) ?: forLocale(phone)

        /** The unit a stored choice names; null for [SYSTEM] or anything unknown. */
        fun picked(stored: String?): TempUnit? = entries.firstOrNull { it.name == stored }

        /**
         * The phone's unit. Android 14 lets the user set it under regional
         * preferences, which arrive as the locale's "mu" extension; that wins over
         * the region, which is all older phones have to go on.
         */
        fun forLocale(locale: Locale): TempUnit =
            when (locale.getUnicodeLocaleType("mu")) {
                "celsius" -> CELSIUS
                "fahrenhe" -> FAHRENHEIT
                else -> if (locale.country.uppercase(Locale.ROOT) in FAHRENHEIT_REGIONS) FAHRENHEIT else CELSIUS
            }
    }
}
