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
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.Locale

/** How a place is written on a snapshot, and which fix - if any - is good enough for one. */
class SnapshotPlaceTest {

    private val saved = Locale.getDefault()

    @After
    fun restoreLocale() = Locale.setDefault(saved)

    private fun fix(lat: Double, lon: Double, at: Long) = Fix(lat, lon, at)

    @Test
    fun coordinatesHaveFourDecimals() =
        assertEquals("52.5200, 13.4050", SnapshotPlace.format(52.52, 13.405))

    @Test
    fun coordinatesAreRoundedNotCut() =
        assertEquals("55.7558, 37.6173", SnapshotPlace.format(55.755_76, 37.617_34))

    @Test
    fun southAndWestAreNegative() =
        assertEquals("-33.8688, -151.2093", SnapshotPlace.format(-33.868_82, -151.209_29))

    @Test
    fun aPointAlwaysSeparatesDecimalsWhateverTheLanguage() {
        // A comma here would make "52,5200, 13,4050": four numbers, not two.
        Locale.setDefault(Locale.forLanguageTag("ru-RU"))
        assertEquals("52.5200, 13.4050", SnapshotPlace.format(52.52, 13.405))
    }

    @Test
    fun noMinusZero() =
        assertEquals("0.0000, 0.0000", SnapshotPlace.format(-0.000_01, -0.000_04))

    @Test
    fun noFixesNoPlace() {
        assertNull(SnapshotPlace.pick(emptyList(), now = 1_000_000))
        assertNull(SnapshotPlace.pick(listOf(null, null), now = 1_000_000))
    }

    @Test
    fun aFixOlderThanTenMinutesIsNotUsed() {
        val now = 3_600_000L
        assertNull(SnapshotPlace.pick(listOf(fix(52.0, 13.0, now - SnapshotPlace.MAX_AGE_MS - 1)), now))
    }

    @Test
    fun aFixExactlyTenMinutesOldStillCounts() {
        val now = 3_600_000L
        val f = fix(52.0, 13.0, now - SnapshotPlace.MAX_AGE_MS)
        assertSame(f, SnapshotPlace.pick(listOf(f), now))
    }

    @Test
    fun theFreshestFixWins() {
        val now = 3_600_000L
        val old = fix(52.0, 13.0, now - 300_000)
        val fresh = fix(52.1, 13.1, now - 5_000)
        val stale = fix(52.2, 13.2, now - 900_000)
        assertSame(fresh, SnapshotPlace.pick(listOf(old, null, stale, fresh), now))
    }

    @Test
    fun aFixStampedSlightlyAheadOfTheClockCounts() {
        // Two clocks read a moment apart; a fix "from the future" is simply new.
        val now = 3_600_000L
        val f = fix(52.0, 13.0, now + 50)
        assertSame(f, SnapshotPlace.pick(listOf(f), now))
    }

    @Test
    fun impossibleCoordinatesAreNotAPlace() {
        val now = 3_600_000L
        for (bad in listOf(
            fix(Double.NaN, 13.0, now), fix(52.0, Double.POSITIVE_INFINITY, now),
            fix(91.0, 13.0, now), fix(52.0, -181.0, now),
            // What some receivers report before they know anything.
            fix(0.0, 0.0, now),
        )) {
            assertNull("$bad", SnapshotPlace.pick(listOf(bad), now))
        }
    }

    @Test
    fun aBadFixDoesNotHideAGoodOlderOne() {
        val now = 3_600_000L
        val good = fix(52.0, 13.0, now - 60_000)
        assertSame(good, SnapshotPlace.pick(listOf(fix(0.0, 0.0, now), good), now))
    }

    @Test
    fun theCountsFileGetsPlainNumbers() =
        assertEquals(
            mapOf("latitude" to "-33.8688", "longitude" to "151.2093"),
            SnapshotPlace.countsMeta(Fix(-33.868_82, 151.209_29, 0)),
        )
}
