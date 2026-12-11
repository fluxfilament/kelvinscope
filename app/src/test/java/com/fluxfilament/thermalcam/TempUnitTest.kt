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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class TempUnitTest {

    private val f = TempUnit.FAHRENHEIT
    private val c = TempUnit.CELSIUS

    @Test
    fun fixedPointsConvert() {
        assertEquals(32.0, f.of(0.0), 1e-9)
        assertEquals(212.0, f.of(100.0), 1e-9)
        assertEquals(-40.0, f.of(-40.0), 1e-9)
        assertEquals(98.6, f.of(37.0), 1e-9)
        assertEquals(21.5, c.of(21.5), 1e-9)
    }

    @Test
    fun conversionRoundTrips() {
        for (celsius in listOf(-20.0, 0.0, 22.0, 36.6, 150.0)) {
            assertEquals(celsius, f.toCelsius(f.of(celsius)), 1e-9)
            assertEquals(celsius, c.toCelsius(c.of(celsius)), 1e-9)
        }
    }

    @Test
    fun aDifferenceHasNoOffset() {
        assertEquals(9.0, f.difference(5.0), 1e-9)
        assertEquals(5.0, c.difference(5.0), 1e-9)
    }

    @Test
    fun wholeSettingsRoundToTheNearestDegree() {
        assertEquals(104, f.whole(40))
        assertEquals(106, f.whole(41)) // 105.8
        assertEquals(-4, f.whole(-20))
        assertEquals(40, c.whole(40))
    }

    @Test
    fun theRegionDecidesWhenNothingElseDoes() {
        assertEquals(f, TempUnit.forLocale(Locale.US))
        assertEquals(f, TempUnit.forLocale(Locale.forLanguageTag("es-PR")))
        assertEquals(c, TempUnit.forLocale(Locale.UK))
        assertEquals(c, TempUnit.forLocale(Locale.forLanguageTag("ru-RU")))
        assertEquals(c, TempUnit.forLocale(Locale.forLanguageTag("ru")))
    }

    @Test
    fun androidRegionalPreferencesWin() {
        assertEquals(c, TempUnit.forLocale(Locale.forLanguageTag("en-US-u-mu-celsius")))
        assertEquals(f, TempUnit.forLocale(Locale.forLanguageTag("de-DE-u-mu-fahrenhe")))
    }

    @Test
    fun onlyAKnownChoiceIsAChoice() {
        assertEquals(f, TempUnit.picked("FAHRENHEIT"))
        assertEquals(c, TempUnit.picked("CELSIUS"))
        assertNull(TempUnit.picked(TempUnit.SYSTEM))
        assertNull(TempUnit.picked(null))
        assertNull(TempUnit.picked("kelvin"))
    }

    @Test
    fun aCorrectionReadsTheSameInEitherUnit() {
        val correction = Correction(gain = 1.03, offset = -1.6)
        val label = correction.label(Locale.US, f)
        assertEquals("×1.030 −3.8 °F", label)
        // The Fahrenheit formula lands where the Celsius one does.
        val shift = -3.84
        for (celsius in listOf(0.0, 25.0, 100.0)) {
            assertEquals(f.of(correction.apply(celsius)), 1.03 * f.of(celsius) + shift, 1e-9)
        }
        assertEquals("+2.9 °F", Correction(offset = 1.6).label(Locale.US, f))
        assertEquals("×1.030 −1.6 °C", correction.label(Locale.US))
    }
}
