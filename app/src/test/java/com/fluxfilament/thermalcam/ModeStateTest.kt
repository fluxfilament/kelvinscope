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
import org.junit.Test

class ModeStateTest {

    @Test
    fun anOldIsothermThatWasSetComesBackOn() {
        assertEquals(ModeState(true, 35), ModeState.read<Int>(null, 35, null, 40))
    }

    @Test
    fun anOldIsothermThatWasOffComesBackOffAtTheDefault() {
        assertEquals(ModeState(false, 40), ModeState.read<Int>(null, null, null, 40))
    }

    @Test
    fun anOldAlarmKeptItsOffInTheMode() {
        val off = TemperatureAlarm.Mode.OFF
        val max = TemperatureAlarm.Mode.MAX_ABOVE
        val min = TemperatureAlarm.Mode.MIN_BELOW
        assertEquals(ModeState(false, max), ModeState.read(null, off, off, max))
        assertEquals(ModeState(true, min), ModeState.read(null, min, off, max))
        assertEquals(ModeState(false, max), ModeState.read(null, null, off, max))
    }

    @Test
    fun oldNumbersWithZeroForOff() {
        // Damp limit, insulation index, area count: 0 was "off".
        assertEquals(ModeState(false, 100), ModeState.read(null, 0, 0, 100))
        assertEquals(ModeState(true, 80), ModeState.read(null, 80, 0, 100))
        assertEquals(ModeState(true, 60), ModeState.read(null, 60, 0, 70))
        assertEquals(ModeState(true, 3), ModeState.read(null, 3, 0, 1))
        assertEquals(ModeState(false, 1), ModeState.read(null, 0, 0, 1))
    }

    @Test
    fun theSwitchWinsOnceItExists() {
        // Off, but still set to 80 for next time.
        assertEquals(ModeState(false, 80), ModeState.read(false, 80, 0, 100))
        assertEquals(ModeState(true, 80), ModeState.read(true, 80, 0, 100))
        // A stray off value under a switch still yields a usable choice.
        assertEquals(ModeState(true, 100), ModeState.read(true, 0, 0, 100))
    }
}
