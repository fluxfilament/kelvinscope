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

/**
 * A mode's switch, kept apart from what the mode is set to.
 *
 * Settings follow one rule (see the design notes): whether a mode is on is a switch
 * in its row, and what it is set to - a variant, a threshold - shows only while it is
 * on. Turning a mode off therefore forgets nothing: on again, it comes back as it was.
 */
data class ModeState<T>(val on: Boolean, val choice: T) {

    companion object {
        /**
         * Reads a mode saved either way. Since the switch, [flag] says whether it is
         * on and [stored] is never the off value. Before it ([flag] null), a missing
         * [stored] or one equal to [off] was how "off" was kept, and then the mode
         * comes back off, set to [default] for when it is next turned on.
         */
        fun <T> read(flag: Boolean?, stored: T?, off: T?, default: T): ModeState<T> {
            val choice = stored?.takeIf { it != off } ?: default
            val on = flag ?: (stored != null && stored != off)
            return ModeState(on, choice)
        }
    }
}
