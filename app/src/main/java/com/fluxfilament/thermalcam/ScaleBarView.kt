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
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil

/**
 * The colour scale under the picture: the palette as a strip, with the temperatures
 * its colours stand for marked along it.
 *
 * This is what turns colours into a reading. Without it a warm-looking patch could be
 * 30 C or 300 C, and the two would look identical whenever auto-gain had rescaled
 * itself between glances.
 *
 * Where the ticks fall is [ScaleTicks]' business, shared with the scale drawn into a
 * saved card.
 */
class ScaleBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density

    private var palette: Palette = Palette.IRON
    private var rawLo = 0f
    private var rawHi = 1f
    private var planck: Planck? = null
    private var unit = TempUnit.CELSIUS

    private val barRect = RectF()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = context.getColor(R.color.ff_border)
    }
    private val tickPaint = Paint().apply { color = context.getColor(R.color.ff_muted) }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.ff_muted)
        // In sp, so the figures follow the system font size; 12 is Android's floor.
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        typeface = Fonts.mono(context)
    }

    /** Rebuilt only when it would actually differ: a new shader per frame is waste. */
    private var gradientFor: Pair<Palette, Int>? = null

    fun show(palette: Palette, rawLo: Float, rawHi: Float, planck: Planck, unit: TempUnit) {
        this.palette = palette
        this.rawLo = rawLo
        this.rawHi = rawHi
        this.planck = planck
        this.unit = unit
        invalidate()
    }

    private val barHeight get() = 14f * density

    /** Where the labels' baseline sits: under the ticks, by however tall the font is. */
    private val labelBaseline get() = barHeight + 7f * density - labelPaint.ascent()

    /** Tall enough for the bar, the ticks and labels at whatever the font size is. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wanted = ceil(labelBaseline + labelPaint.descent()).toInt() + paddingTop + paddingBottom
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(maxOf(wanted, suggestedMinimumHeight), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        val barHeight = barHeight
        barRect.set(0f, 0f, width.toFloat(), barHeight)

        if (gradientFor != palette to width) {
            val stops = IntArray(STOPS) { palette.lut[it * 255 / (STOPS - 1)] }
            barPaint.shader = LinearGradient(
                0f, 0f, width.toFloat(), 0f, stops, null, Shader.TileMode.CLAMP,
            )
            gradientFor = palette to width
        }
        val radius = 2f * density
        canvas.drawRoundRect(barRect, radius, radius, barPaint)
        canvas.drawRoundRect(barRect, radius, radius, barBorder)

        val calibration = planck ?: return
        ScaleTicks.forEach(calibration, rawLo, rawHi, unit) { fraction, degrees ->
            val x = fraction * width
            canvas.drawRect(x, barHeight + 2f * density, x + 1f, barHeight + 6f * density, tickPaint)
            val text = degrees.toString()
            val textWidth = labelPaint.measureText(text)
            val left = (x - textWidth / 2f).coerceIn(0f, width - textWidth)
            canvas.drawText(text, left, labelBaseline, labelPaint)
        }
    }

    private companion object {
        const val STOPS = 33
    }
}
