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

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One of the official app's four surface presets. */
class GlossPreset(
    id: String,
    val nameRes: Int,
    val examplesRes: Int,
    val emissivity: Double,
    val gloss: Float,
    val isDefault: Boolean = false,
) {
    /** Stored in the settings to remember which one was picked: never rename. */
    val key = "preset:$id"
}

/**
 * The emissivity screen: the slider, the four surface presets, the materials list
 * and the preset marks under the slider.
 *
 * Kept out of MainActivity, as [CalibrationScreen] is. The activity owns the
 * conversion: it reads the value through [emissivity] and hears every new one
 * through [pickEmissivity], which is where the window and the readouts follow. The
 * screen remembers which row was picked and saves both. The reflected temperature
 * on the same screen still lives in the activity.
 */
class EmissivityScreen(
    private val activity: Activity,
    private val prefs: SharedPreferences,
    /** The emissivity in use. */
    private val emissivity: () -> Double,
    /** Takes a new emissivity into the conversion; the screen refreshes itself after. */
    private val pickEmissivity: (Double) -> Unit,
    /** Gives a slider its - and + buttons, as everywhere else in the app. */
    steppable: (SeekBar, SeekBar.OnSeekBarChangeListener) -> Unit,
) {
    private val locale: Locale get() = activity.uiLocale()

    private val big: TextView = activity.findViewById(R.id.emissivityBig)
    private val surface: TextView = activity.findViewById(R.id.emissivitySurface)
    private val seek: SeekBar = activity.findViewById(R.id.emissivitySeek)
    private val marks: FrameLayout = activity.findViewById(R.id.emissivityMarks)
    private val presetRows: LinearLayout = activity.findViewById(R.id.presetRows)
    private val materialRows: LinearLayout = activity.findViewById(R.id.materialRows)

    /** The preset or material picked last, or null for a value of the user's own. */
    private var choice: String? = null

    /**
     * Wires up the emissivity slider and restores the last value used.
     *
     * It is remembered across launches deliberately: someone measuring the same
     * thing repeatedly should not silently fall back to 0.95 every time they reopen
     * the app, which would quietly change their readings between sessions.
     */
    init {
        seek.min = (Planck.MIN_EMISSIVITY * 100).roundToInt()
        val saved = prefs.getFloat(PREF_EMISSIVITY, emissivity().toFloat()).toDouble()
        choice = EmissivityChoice.restored(
            prefs.getString(PREF_EMISSIVITY_CHOICE, null),
            hasSavedEmissivity = prefs.contains(PREF_EMISSIVITY),
            default = PRESETS.first { it.isDefault }.key,
        )
        pickEmissivity(saved)
        seek.progress = (saved * 100).roundToInt()
        steppable(seek, object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                // A hand on the slider or the -/+ makes the value the user's own;
                // a picked row sets the slider too, but not from the user.
                if (fromUser) choice = null
                pickEmissivity(progress / 100.0)
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            /** Written only when the finger lifts - not on every pixel of the drag. */
            override fun onStopTrackingTouch(bar: SeekBar) = save()
        })
        refresh()
    }

    fun refresh() {
        val eps = emissivity()
        big.text = activity.getString(R.string.emissivity_big, dec(eps, 2))
        buildMaterialRows()
        val nearest = nearestPreset(eps)
        surface.text = if (nearest != null) {
            activity.getString(R.string.emissivity_surface, activity.getString(nearest.nameRes))
        } else {
            activity.getString(R.string.emissivity_own)
        }
        buildPresetRows()
        placeMarks()
    }

    private fun buildPresetRows() {
        presetRows.removeAllViews()
        for (preset in PRESETS) {
            presetRows.addView(presetRow(preset))
            presetRows.addView(activity.separator())
        }
    }

    private fun presetRow(preset: GlossPreset): View {
        val selected = preset.key == markedChoice()
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            background = context.rippleBackground()
            isSelected = selected
            tag = preset.key
            setOnClickListener { pick(preset.key, preset.emissivity) }
        }
        row.addView(activity.radio(selected), LinearLayout.LayoutParams(dp(20), dp(20)))
        row.addView(
            View(activity).apply { background = glossSwatch(preset.gloss) },
            LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(12) },
        )
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                TextView(context, null, 0, R.style.Ff_RowTitle)
                    .apply { setText(preset.nameRes) },
                LinearLayout.LayoutParams(MATCH, WRAP),
            )
            addView(
                TextView(context, null, 0, R.style.Ff_RowSub)
                    .apply { setText(preset.examplesRes) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(3) },
            )
            if (preset.isDefault) {
                addView(
                    TextView(context, null, 0, R.style.Ff_Stamp).apply {
                        setText(R.string.stamp_default)
                        setBackgroundResource(R.drawable.bg_stamp_done)
                        setTextColor(context.getColor(R.color.ff_accent))
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) },
                )
            }
        }
        row.addView(
            column,
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
        )
        row.addView(
            TextView(activity, null, 0, R.style.Ff_Mono).apply {
                text = dec(preset.emissivity, 2)
                textSize = 14f
                setTypeface(Fonts.mono(activity), Typeface.BOLD)
                if (selected) setTextColor(context.getColor(R.color.ff_accent))
            },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(12) },
        )
        return row
    }

    private fun buildMaterialRows() {
        materialRows.removeAllViews()
        val marked = markedChoice()
        for (material in Materials.ALL) {
            val selected = material.key == marked
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
                background = context.rippleBackground()
                isClickable = true
                isSelected = selected
                tag = material.key
                setOnClickListener { pick(material.key, material.emissivity) }
            }
            row.addView(activity.radio(selected), LinearLayout.LayoutParams(dp(20), dp(20)))
            row.addView(
                TextView(activity, null, 0, R.style.Ff_RowTitle).apply {
                    setText(material.nameRes)
                    textSize = 14.5f
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
            )
            row.addView(
                TextView(activity, null, 0, R.style.Ff_Mono).apply {
                    text = dec(material.emissivity, 2)
                    textSize = 14f
                    if (selected) setTextColor(context.getColor(R.color.ff_accent))
                },
            )
            materialRows.addView(row)
        }
    }

    private fun markedChoice(): String? =
        EmissivityChoice.marked(choice, emissivity(), CHOICES)

    private fun pick(key: String, value: Double) {
        choice = key
        seek.progress = (value * 100).roundToInt()
        // Wood after circuit board leaves the slider where it was and calls nothing.
        refresh()
        save()
    }

    private fun save() {
        prefs.edit()
            .putFloat(PREF_EMISSIVITY, emissivity().toFloat())
            .putString(PREF_EMISSIVITY_CHOICE, choice)
            .apply()
    }

    /**
     * Puts each preset's label where its value actually falls on the slider.
     *
     * Evenly spaced labels would be a lie about a scale whose presets are not evenly
     * spaced - 0.95, 0.80, 0.60, 0.30 bunch up at the top.
     */
    private fun placeMarks() {
        marks.post {
            marks.removeAllViews()
            val width = marks.width
            if (width == 0) return@post
            // The thumb's edges travel between the slider's end paddings, so its
            // centre stops half a thumb further in at each end (less any thumb
            // offset). The marks use the same span: with the paddings alone they sat
            // up to half a thumb off the thumb near the ends.
            val reach = seek.thumb.intrinsicWidth / 2 - seek.thumbOffset
            val start = seek.paddingStart + reach
            val span = width - start - seek.paddingEnd - reach
            val low = Planck.MIN_EMISSIVITY
            val range = Planck.MAX_EMISSIVITY - low
            for (preset in PRESETS) {
                val label = TextView(activity, null, 0, R.style.Ff_Mono).apply {
                    text = dec(preset.emissivity, 2)
                    textSize = 12f
                    setTextColor(context.getColor(R.color.ff_muted))
                }
                label.measure(0, 0)
                val centre = start + ((preset.emissivity - low) / range * span).roundToInt()
                marks.addView(
                    label,
                    FrameLayout.LayoutParams(WRAP, WRAP).apply {
                        marginStart = (centre - label.measuredWidth / 2)
                            .coerceIn(0, width - label.measuredWidth)
                    },
                )
            }
        }
    }

    /** A dull surface with a highlight on it, the highlight growing with the gloss. */
    private fun glossSwatch(gloss: Float): LayerDrawable {
        val base = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF6A5D4F.toInt(), 0xFF3A3129.toInt()),
        )
        val highlight = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.32f, 0.28f)
            gradientRadius = dp(16).toFloat()
            colors = intArrayOf(
                Color.argb((gloss * 255).roundToInt(), 255, 255, 255),
                Color.TRANSPARENT,
            )
        }
        return LayerDrawable(arrayOf(base, highlight))
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private fun dec(value: Double, digits: Int): String =
        if (value.isNaN()) activity.getString(R.string.stat_none)
        else String.format(locale, "%.${digits}f", value)

    companion object {
        const val PREF_EMISSIVITY = "emissivity"

        /** Which preset or material was picked; absent once the slider moved by hand. */
        const val PREF_EMISSIVITY_CHOICE = "emissivityChoice"

        /** How close to a preset counts as being on it. */
        const val PRESET_TOLERANCE = 0.025

        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        /**
         * The official app's own surface presets, which are a decent guide and worth
         * matching: someone used to that app should find the same four choices here.
         */
        val PRESETS = listOf(
            GlossPreset("matte", R.string.preset_matte, R.string.preset_matte_examples, 0.95, 0f, isDefault = true),
            GlossPreset("semi_matte", R.string.preset_semi_matte, R.string.preset_semi_matte_examples, 0.80, 0.22f),
            GlossPreset("semi_gloss", R.string.preset_semi_gloss, R.string.preset_semi_gloss_examples, 0.60, 0.50f),
            GlossPreset("gloss", R.string.preset_gloss, R.string.preset_gloss_examples, 0.30, 0.85f),
        )

        /** Every row on the screen that can carry the mark, by key. */
        private val CHOICES: Map<String, Double> by lazy {
            PRESETS.associate { it.key to it.emissivity } +
                Materials.ALL.associate { it.key to it.emissivity }
        }

        /** The preset [eps] is on, if any: the summary in the settings names it too. */
        fun nearestPreset(eps: Double): GlossPreset? = PRESETS
            .filter { abs(it.emissivity - eps) <= PRESET_TOLERANCE }
            .minByOrNull { abs(it.emissivity - eps) }
    }
}
