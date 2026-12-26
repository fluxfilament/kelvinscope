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

/*
 * What the temperature sliders cover, in whole °C, one step per degree. Shared by the
 * live settings and the snapshot screen, so a value set on one fits on the other.
 */

/** Both ends of the isotherm and the alarm start here. */
internal const val ISOTHERM_FROM_C = -20

/**
 * Ends of the pinned scale. Roughly the span this camera is specified for, widened a
 * little at the top: readings above it are increasingly meaningless, but a window that
 * cannot reach a soldering iron is more annoying than one that can be set somewhere
 * useless.
 */
internal const val RANGE_MIN_C = -20
internal const val RANGE_MAX_C = 150

/** The window never closes completely; below a degree everything saturates. */
internal const val MIN_SPAN_C = 1

/** The reflected temperature. */
internal const val REFLECTED_FROM_C = -40
