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
 * Everything inside the app - the Planck conversion, the stored settings, the saved
 * raw files - stays in Celsius. Only what is put in front of the user is converted,
 * at the moment it is formatted, so switching units never touches a stored value.
 */
object TempUnit {

    const val PREF = "tempUnit"
    const val CELSIUS = "C"
    const val FAHRENHEIT = "F"

    @Volatile
    var fahrenheit: Boolean = false

    /** Reads the setting; with none stored, follows the phone's region. */
    fun load(prefs: SharedPreferences) {
        fahrenheit = when (prefs.getString(PREF, null)) {
            FAHRENHEIT -> true
            CELSIUS -> false
            else -> Locale.getDefault().country in FAHRENHEIT_REGIONS
        }
    }

    /** A temperature in Celsius, in the display unit. */
    fun of(celsius: Double): Double = if (fahrenheit) celsius * 1.8 + 32.0 else celsius

    /** A temperature difference in Celsius degrees, in display degrees. */
    fun delta(celsius: Double): Double = if (fahrenheit) celsius * 1.8 else celsius

    /** A display-unit temperature back to Celsius. */
    fun toCelsius(display: Double): Double = if (fahrenheit) (display - 32.0) / 1.8 else display

    /** A whole-degree Celsius setting, shown as whole display degrees. */
    fun whole(celsius: Int): Int = of(celsius.toDouble()).roundToInt()

    val symbol: String get() = if (fahrenheit) "°F" else "°C"

    /** Swaps the unit in a text written with "°C", as the string resources are. */
    fun relabel(text: String): String = if (fahrenheit) text.replace("°C", "°F") else text

    /** Where Fahrenheit is the everyday unit. */
    private val FAHRENHEIT_REGIONS = setOf("US", "LR", "BS", "BZ", "KY", "PW", "FM", "MH")
}
