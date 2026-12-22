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

class EmissivityChoiceTest {

    private val choices = mapOf(
        "preset:matte" to 0.95,
        "material:tape" to 0.95,
        "material:pcb" to 0.90,
        "material:wood" to 0.90,
    )

    @Test
    fun onlyThePickedOneIsMarkedEvenWhenAnotherHasTheSameValue() {
        assertEquals("material:wood", EmissivityChoice.marked("material:wood", 0.90, choices))
        assertEquals("material:pcb", EmissivityChoice.marked("material:pcb", 0.90, choices))
        assertEquals("material:tape", EmissivityChoice.marked("material:tape", 0.95, choices))
        assertEquals("preset:matte", EmissivityChoice.marked("preset:matte", 0.95, choices))
    }

    @Test
    fun withoutAKeyNothingIsMarkedEvenIfTheValueMatches() {
        assertNull(EmissivityChoice.marked(null, 0.90, choices))
        assertNull(EmissivityChoice.marked(null, 0.95, choices))
    }

    @Test
    fun aKeyNoLongerKnownMarksNothing() {
        assertNull(EmissivityChoice.marked("material:unobtainium", 0.90, choices))
        assertNull(EmissivityChoice.marked("", 0.90, choices))
    }

    @Test
    fun aKeyWhoseValueNoLongerMatchesMarksNothing() {
        assertNull(EmissivityChoice.marked("material:wood", 0.91, choices))
        assertNull(EmissivityChoice.marked("material:wood", 0.95, choices))
    }

    @Test
    fun theSliderStepsInHundredthsSoFloatRoundTripsStillMatch() {
        // ε goes through a Float in the settings and through progress / 100.0.
        assertEquals("material:wood", EmissivityChoice.marked("material:wood", 0.9f.toDouble(), choices))
        assertEquals("material:wood", EmissivityChoice.marked("material:wood", 90 / 100.0, choices))
    }

    @Test
    fun aFreshInstallStartsOnTheDefaultPreset() {
        assertEquals("preset:matte", EmissivityChoice.restored(null, hasSavedEmissivity = false, default = "preset:matte"))
    }

    @Test
    fun settingsFromBeforeTheKeyRestoreToNoMark() {
        assertNull(EmissivityChoice.restored(null, hasSavedEmissivity = true, default = "preset:matte"))
    }

    @Test
    fun aSavedKeyIsRestored() {
        assertEquals("material:wood", EmissivityChoice.restored("material:wood", hasSavedEmissivity = true, default = "preset:matte"))
    }

    @Test
    fun everyMaterialHasItsOwnKey() {
        val keys = Materials.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }
}
