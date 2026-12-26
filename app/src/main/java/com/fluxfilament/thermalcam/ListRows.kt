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

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.roundToInt

/*
 * Pieces of the choice lists built in code, shared by the screens that build them
 * (languages in MainActivity, presets and materials in EmissivityScreen).
 */

/** The round choice mark of the lists, filled when [selected]. */
internal fun Context.radio(selected: Boolean): View = FrameLayout(this).apply {
    setBackgroundResource(if (selected) R.drawable.bg_radio_on else R.drawable.bg_radio)
    val dot = (8 * resources.displayMetrics.density).roundToInt()
    addView(
        View(context).apply {
            if (selected) setBackgroundResource(R.drawable.bg_radio_dot)
        },
        FrameLayout.LayoutParams(dot, dot, Gravity.CENTER),
    )
}

/** The one-pixel line between rows. */
internal fun Context.separator(): View = View(this).apply {
    setBackgroundColor(getColor(R.color.ff_border))
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        (1 * resources.displayMetrics.density).roundToInt(),
    )
}

/** The theme's own touch feedback, for views built in code. */
internal fun Context.rippleBackground(): Drawable? {
    val value = TypedValue()
    if (!theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)) return null
    return getDrawable(value.resourceId)
}
