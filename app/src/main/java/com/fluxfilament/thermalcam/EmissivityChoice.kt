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

import kotlin.math.abs

/**
 * Which preset or material row on the emissivity screen carries the mark.
 *
 * Marking by value lit every row that shared one (circuit board and wood are both
 * 0.90, tape and the matte preset both 0.95), so the screen remembers what was
 * actually picked. Moving the slider by hand forgets it: from then on the value is
 * the user's own, even if it happens to equal some material's.
 */
object EmissivityChoice {

    /** Under half a slider step, so float round trips match and neighbours do not. */
    private const val TOLERANCE = 0.005

    /**
     * The key of the row to mark, or null for none.
     *
     * [choices] maps every row's key to its ε. A key the list no longer knows, or one
     * whose ε is not the current one, marks nothing rather than something wrong.
     */
    fun marked(key: String?, emissivity: Double, choices: Map<String, Double>): String? {
        val value = choices[key ?: return null] ?: return null
        return if (abs(value - emissivity) < TOLERANCE) key else null
    }

    /**
     * The key to start with after a launch. A fresh install sits on the default
     * preset; settings saved before keys existed have an ε but no key, and get no
     * mark rather than a guess.
     */
    fun restored(savedKey: String?, hasSavedEmissivity: Boolean, default: String): String? =
        savedKey ?: if (hasSavedEmissivity) null else default
}
