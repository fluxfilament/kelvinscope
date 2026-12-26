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
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the isotherm's thresholds land on the colour scale. The check is the same as
 * for the degree ticks: a mark sits where the palette really shows that temperature,
 * and a threshold off the scale is an arrow at the near end, not a line past it.
 */
class IsothermScaleTest {

    private val unit = Planck.DEVELOPMENT_UNIT

    private fun marks(
        iso: Isotherm?,
        loC: Double,
        hiC: Double,
        planck: Planck = unit,
        temp: TempUnit = TempUnit.CELSIUS,
    ): List<IsothermScale.Mark> = IsothermScale.marks(
        iso, planck, planck.celsiusToRaw(loC).toFloat(), planck.celsiusToRaw(hiC).toFloat(), temp,
    )

    /** What the palette shows at [fraction] of the way along the strip. */
    private fun celsiusAt(planck: Planck, loC: Double, hiC: Double, fraction: Float): Double {
        val lo = planck.celsiusToRaw(loC)
        val hi = planck.celsiusToRaw(hiC)
        return planck.countsToCelsius((lo + fraction * (hi - lo)) * 4)
    }

    @Test
    fun noIsothermNoMarks() {
        assertTrue(marks(null, 20.0, 40.0).isEmpty())
    }

    @Test
    fun aThresholdInsideTheWindowSitsWhereThePaletteShowsIt() {
        for ((lo, hi) in listOf(20.0 to 40.0, 0.0 to 100.0, -20.0 to 150.0, 29.0 to 31.0)) {
            for (planck in listOf(unit, unit.copy(emissivity = 0.30))) {
                val m = marks(Isotherm(IsothermMode.ABOVE, 30, 0), lo, hi, planck).single()
                assertNull("30 on $lo..$hi", m.off)
                assertEquals("30 on $lo..$hi", 30.0, celsiusAt(planck, lo, hi, m.fraction), 0.05)
                assertEquals(30, m.degrees)
            }
        }
    }

    @Test
    fun theSameThresholdMovesWithTheWindow() {
        val iso = Isotherm(IsothermMode.BELOW, 30, 0)
        val narrow = marks(iso, 25.0, 35.0).single().fraction
        val wide = marks(iso, 0.0, 100.0).single().fraction
        val shifted = marks(iso, 28.0, 60.0).single().fraction
        assertEquals(0.5f, narrow, 0.03f)
        assertTrue("wide $wide", wide < 0.4f)
        assertTrue("shifted $shifted", shifted < 0.15f)
    }

    @Test
    fun aThresholdAboveTheWindowIsAnArrowAtTheHotEnd() {
        val m = marks(Isotherm(IsothermMode.ABOVE, 80, 0), 20.0, 40.0).single()
        assertEquals(IsothermScale.Off.ABOVE, m.off)
        assertEquals(1f, m.fraction, 0f)
        assertEquals(80, m.degrees)
    }

    @Test
    fun aThresholdBelowTheWindowIsAnArrowAtTheColdEnd() {
        val m = marks(Isotherm(IsothermMode.BELOW, -10, 0), 20.0, 40.0).single()
        assertEquals(IsothermScale.Off.BELOW, m.off)
        assertEquals(0f, m.fraction, 0f)
        assertEquals(-10, m.degrees)
    }

    @Test
    fun aThresholdOnTheEndIsStillOnTheScale() {
        val m = marks(Isotherm(IsothermMode.ABOVE, 40, 0), 20.0, 40.0).single()
        assertNull(m.off)
        assertEquals(1f, m.fraction, 0.01f)
    }

    @Test
    fun betweenGivesTwoMarksLowFirstWhicheverWayTheyWereSet() {
        for (iso in listOf(Isotherm(IsothermMode.BETWEEN, 30, 35), Isotherm(IsothermMode.BETWEEN, 35, 30))) {
            val m = marks(iso, 20.0, 40.0)
            assertEquals(listOf(30, 35), m.map { it.degrees })
            assertTrue(m[0].fraction < m[1].fraction)
            assertTrue(m.all { it.off == null })
        }
    }

    @Test
    fun betweenStraddlingTheWindowGivesAnArrowAtEachEnd() {
        val m = marks(Isotherm(IsothermMode.BETWEEN, 0, 90), 20.0, 40.0)
        assertEquals(listOf(IsothermScale.Off.BELOW, IsothermScale.Off.ABOVE), m.map { it.off })
        assertEquals(listOf(0f, 1f), m.map { it.fraction })
    }

    @Test
    fun betweenWithOneEndOutsideMixesALineAndAnArrow() {
        val m = marks(Isotherm(IsothermMode.BETWEEN, 30, 90), 20.0, 40.0)
        assertNull(m[0].off)
        assertEquals(IsothermScale.Off.ABOVE, m[1].off)
    }

    @Test
    fun theLabelIsInTheUnitShown() {
        val m = marks(Isotherm(IsothermMode.ABOVE, 40, 0), 20.0, 60.0, temp = TempUnit.FAHRENHEIT).single()
        assertEquals(104, m.degrees)
        // The position is the same temperature whatever it is called.
        val c = marks(Isotherm(IsothermMode.ABOVE, 40, 0), 20.0, 60.0).single()
        assertEquals(c.fraction, m.fraction, 0f)
    }

    @Test
    fun anEmptyWindowGivesNothingRatherThanNaN() {
        val raw = unit.celsiusToRaw(30.0).toFloat()
        assertTrue(IsothermScale.marks(Isotherm(IsothermMode.ABOVE, 30, 0), unit, raw, raw, TempUnit.CELSIUS).isEmpty())
        assertTrue(IsothermScale.marks(Isotherm(IsothermMode.ABOVE, 30, 0), unit, 0f, 0f, TempUnit.CELSIUS).isEmpty())
    }

    @Test
    fun ticksTooCloseToAMarkAreDropped() {
        val m = listOf(IsothermScale.Mark(0.5f, null, 30))
        assertTrue(IsothermScale.crowds(0.52f, m, 0.06f))
        assertTrue(IsothermScale.crowds(0.45f, m, 0.06f))
        assertTrue(!IsothermScale.crowds(0.40f, m, 0.06f))
        // An arrow at the hot end takes its label room from the end inwards.
        val arrow = listOf(IsothermScale.Mark(1f, IsothermScale.Off.ABOVE, 80))
        assertTrue(IsothermScale.crowds(0.9f, arrow, 0.12f))
        assertTrue(!IsothermScale.crowds(0.8f, arrow, 0.12f))
    }
}
