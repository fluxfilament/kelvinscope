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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrendLabelsTest {

    private fun assertApart(ys: FloatArray, gap: Float) {
        val sorted = ys.sorted()
        for (i in 1 until sorted.size) {
            assertTrue("labels at ${ys.toList()} closer than $gap", sorted[i] - sorted[i - 1] >= gap - 1e-3f)
        }
    }

    @Test
    fun farApartLabelsStayWhereTheirLinesEnd() {
        val ys = TrendLabels.spread(floatArrayOf(10f, 40f, 70f), gap = 12f, top = 0f, bottom = 100f)
        assertArrayEquals(floatArrayOf(10f, 40f, 70f), ys, 0f)
    }

    @Test
    fun twoCloseLabelsMoveApartEvenlyAboutTheirMiddle() {
        val ys = TrendLabels.spread(floatArrayOf(50f, 54f), gap = 12f, top = 0f, bottom = 100f)
        assertArrayEquals(floatArrayOf(46f, 58f), ys, 1e-4f)
    }

    @Test
    fun orderIsKeptAndResultsComeBackInInputOrder() {
        // Spot 1 ends lowest on screen (largest y), spot 3 highest.
        val ys = TrendLabels.spread(floatArrayOf(52f, 50f, 48f), gap = 12f, top = 0f, bottom = 100f)
        assertApart(ys, 12f)
        assertTrue(ys[0] > ys[1] && ys[1] > ys[2])
        assertEquals(50f, ys[1], 1e-4f)
    }

    @Test
    fun threeLinesEndingOnTheSameValueGetThreeSeparateLabels() {
        val ys = TrendLabels.spread(floatArrayOf(30f, 30f, 30f), gap = 12f, top = 0f, bottom = 100f)
        assertApart(ys, 12f)
        assertEquals(30f, ys.average().toFloat(), 1e-4f)
    }

    @Test
    fun aClusterAtTheTopIsPushedDownNotOffTheGraph() {
        val ys = TrendLabels.spread(floatArrayOf(2f, 3f, 4f), gap = 12f, top = 6f, bottom = 100f)
        assertArrayEquals(floatArrayOf(6f, 18f, 30f), ys, 1e-4f)
    }

    @Test
    fun aClusterAtTheBottomIsPushedUp() {
        val ys = TrendLabels.spread(floatArrayOf(99f, 98f), gap = 12f, top = 0f, bottom = 94f)
        assertArrayEquals(floatArrayOf(94f, 82f), ys, 1e-4f)
    }

    @Test
    fun aPushedClusterThatReachesANeighbourTakesItAlong() {
        // 40 and 44 spread to 36/48, which then crowds 50; all three settle together.
        val ys = TrendLabels.spread(floatArrayOf(40f, 44f, 50f), gap = 12f, top = 0f, bottom = 100f)
        assertApart(ys, 12f)
        assertEquals((40f + 44f + 50f) / 3f, ys.average().toFloat(), 1e-4f)
    }

    @Test
    fun tooManyLabelsForTheHeightShareItEvenly() {
        val ys = TrendLabels.spread(floatArrayOf(50f, 50f, 50f, 50f, 50f), gap = 12f, top = 0f, bottom = 40f)
        assertArrayEquals(floatArrayOf(0f, 10f, 20f, 30f, 40f), ys.sortedArray(), 1e-4f)
        for (y in ys) assertTrue(y in 0f..40f)
    }

    @Test
    fun noneOrOneLabel() {
        assertEquals(0, TrendLabels.spread(FloatArray(0), 12f, 0f, 100f).size)
        assertArrayEquals(floatArrayOf(0f), TrendLabels.spread(floatArrayOf(-5f), 12f, 0f, 100f), 0f)
        assertArrayEquals(floatArrayOf(100f), TrendLabels.spread(floatArrayOf(200f), 12f, 0f, 100f), 0f)
    }

    @Test
    fun spotSeriesAreLabelledWithTheirSpotNumbers() {
        assertEquals(null, TrendLabels.labelFor(0))
        assertEquals(null, TrendLabels.labelFor(1))
        assertEquals("1", TrendLabels.labelFor(2))
        assertEquals("3", TrendLabels.labelFor(4))
        assertEquals("9", TrendLabels.labelFor(TrendBuffer.SERIES - 1))
    }

    @Test
    fun aLineIsLabelledWhereItsLastReadingIs() {
        assertEquals(3f, TrendLabels.lastValue(floatArrayOf(1f, 2f, 3f)))
        // A spot removed before the end: its line stops at 2, so does its label.
        assertEquals(2f, TrendLabels.lastValue(floatArrayOf(1f, 2f, Float.NaN, Float.NaN)))
        assertTrue(TrendLabels.lastValue(floatArrayOf(Float.NaN)).isNaN())
    }
}
