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

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class TempUnitTest {

    @After
    fun reset() {
        TempUnit.fahrenheit = false
    }

    @Test
    fun celsiusPassesThrough() {
        TempUnit.fahrenheit = false
        assertEquals(21.5, TempUnit.of(21.5), 1e-9)
        assertEquals("21 °C", TempUnit.relabel("21 °C"))
    }

    @Test
    fun fahrenheitConverts() {
        TempUnit.fahrenheit = true
        assertEquals(32.0, TempUnit.of(0.0), 1e-9)
        assertEquals(212.0, TempUnit.of(100.0), 1e-9)
        assertEquals(-40.0, TempUnit.of(-40.0), 1e-9)
        assertEquals(9.0, TempUnit.delta(5.0), 1e-9)
        assertEquals(37.0, TempUnit.toCelsius(98.6), 1e-9)
        assertEquals(70, TempUnit.whole(21))
        assertEquals("70 °F", TempUnit.relabel("70 °C"))
        assertEquals("°F", TempUnit.symbol)
    }
}
