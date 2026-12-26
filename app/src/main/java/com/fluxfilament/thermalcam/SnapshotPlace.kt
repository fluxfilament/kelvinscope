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

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * A position from the phone, reduced to what a snapshot needs.
 *
 * [elapsedMs] is when it was fixed on the monotonic clock (`elapsedRealtime`), not
 * the wall clock: a GPS time and a phone time can disagree by more than the age
 * limit, and changing the phone's clock must not make an old fix look new.
 */
data class Fix(val latitude: Double, val longitude: Double, val elapsedMs: Long)

/**
 * Where a snapshot was taken, when the user has turned that on.
 *
 * Off by default, and nothing here asks for a position: [PlaceFinder] does that,
 * and only while the switch is on. Most thermal pictures are taken indoors, where a
 * fix is slow or never comes, so a snapshot never waits for one: it takes the best
 * fix already in hand, or goes without a place.
 */
object SnapshotPlace {

    /** A fix older than this may be from the previous address. */
    const val MAX_AGE_MS = 10 * 60_000L

    /** How long one request for a current position is left running. */
    const val TIMEOUT_MS = 10_000L

    /** The PNG text keyword. Not a registered one; `exiftool` shows any. */
    const val PNG_KEY = "Location"

    /**
     * "52.5200, 13.4050": signed decimal degrees, latitude first, four decimals
     * (about 11 m - finer than a phone indoors can tell, coarser would blur two
     * houses). Always with a point: it is a coordinate to paste into a map, and a
     * decimal comma would make two numbers look like four.
     */
    fun format(latitude: Double, longitude: Double): String =
        "${degrees(latitude)}, ${degrees(longitude)}"

    fun format(fix: Fix): String = format(fix.latitude, fix.longitude)

    /** The same position for the counts file, one number per key. */
    fun countsMeta(fix: Fix): Map<String, String> =
        mapOf("latitude" to degrees(fix.latitude), "longitude" to degrees(fix.longitude))

    /**
     * The fix to put on a snapshot taken at [now] (monotonic, like [Fix.elapsedMs]):
     * the newest real one at most [MAX_AGE_MS] old, or null for "no place". Newest
     * rather than most accurate: someone walking between houses has moved further
     * than any receiver errs.
     */
    fun pick(fixes: List<Fix?>, now: Long): Fix? =
        fixes.filterNotNull()
            .filter { real(it) && now - it.elapsedMs <= MAX_AGE_MS }
            .maxByOrNull { it.elapsedMs }

    private fun real(fix: Fix): Boolean =
        fix.latitude.isFinite() && fix.longitude.isFinite() &&
            abs(fix.latitude) <= 90.0 && abs(fix.longitude) <= 180.0 &&
            // 0, 0 is open sea; receivers that know nothing yet report it.
            !(fix.latitude == 0.0 && fix.longitude == 0.0)

    private fun degrees(value: Double): String {
        // Rounded first, so -0.00001 becomes 0 rather than "-0.0000".
        val tenThousandths = (value * 10_000).roundToLong()
        return String.format(Locale.ROOT, "%.4f", tenThousandths / 10_000.0)
    }
}
