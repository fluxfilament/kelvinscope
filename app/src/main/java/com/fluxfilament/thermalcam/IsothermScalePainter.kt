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

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface

/**
 * Draws [IsothermScale] marks onto a colour strip: a green line through the strip at a
 * threshold inside the window, an arrow against the end for one outside it, and the
 * threshold's value under it in place of the degree tick that would collide.
 *
 * Used by both the live scale and the card's, each with its own size of unit, so the
 * two look alike the way their ticks do.
 *
 * @param unit pixels per drawing unit: the screen's density, or the card's own unit.
 */
class IsothermScalePainter(
    private val unit: Float,
    labelColour: Int,
    typeface: Typeface,
    textSize: Float,
) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ThermalRenderer.ISOTHERM_COLOUR }

    /** A dark rim, so the green line still reads where the palette itself is light green. */
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = RIM
        style = Paint.Style.STROKE
        strokeWidth = unit
        strokeJoin = Paint.Join.ROUND
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = labelColour
        this.typeface = typeface
        this.textSize = textSize
    }
    private val arrow = Path()

    private fun text(mark: IsothermScale.Mark, temp: TempUnit) = "${mark.degrees}${temp.symbol}"

    /**
     * How much of a strip [width] pixels wide a threshold's label takes, as a fraction,
     * with a little air: the room [IsothermScale.crowds] keeps the ticks' labels out of.
     */
    fun labelRoom(marks: List<IsothermScale.Mark>, temp: TempUnit, width: Float): Float {
        if (marks.isEmpty() || width <= 0f) return 0f
        val widest = marks.maxOf { label.measureText(text(it, temp)) }
        return (widest + 6f * unit) / width
    }

    /** The lines and arrows, over a strip from [left] across [width], [barHeight] tall. */
    fun drawOnBar(canvas: Canvas, marks: List<IsothermScale.Mark>, left: Float, width: Float, barHeight: Float) {
        val half = unit
        for (mark in marks) {
            when (mark.off) {
                null -> {
                    val x = (left + mark.fraction * width).coerceIn(left + half, left + width - half)
                    // Down past the strip into the tick row, so the line leads the eye to
                    // the value written under it.
                    val bottom = barHeight + 6f * unit
                    canvas.drawRect(x - half, 0f, x + half, bottom, fill)
                    canvas.drawRect(x - half - unit / 2f, -unit / 2f, x + half + unit / 2f, bottom + unit / 2f, rim)
                }
                else -> {
                    val inset = 2f * unit
                    val depth = 7f * unit
                    val tip = if (mark.off == IsothermScale.Off.BELOW) left + inset else left + width - inset
                    val base = if (mark.off == IsothermScale.Off.BELOW) tip + depth else tip - depth
                    arrow.reset()
                    arrow.moveTo(tip, barHeight / 2f)
                    arrow.lineTo(base, inset)
                    arrow.lineTo(base, barHeight - inset)
                    arrow.close()
                    canvas.drawPath(arrow, fill)
                    canvas.drawPath(arrow, rim)
                }
            }
        }
    }

    /**
     * The values, on the tick labels' [baseline]: centred under a line, against the end
     * for an arrow, and pushed apart when the two ends of a band are close.
     */
    fun drawLabels(
        canvas: Canvas,
        marks: List<IsothermScale.Mark>,
        temp: TempUnit,
        left: Float,
        width: Float,
        baseline: Float,
    ) {
        if (marks.isEmpty()) return
        val texts = marks.map { text(it, temp) }
        val widths = texts.map { label.measureText(it) }
        val lefts = FloatArray(marks.size) { i ->
            val mark = marks[i]
            when (mark.off) {
                IsothermScale.Off.BELOW -> left
                IsothermScale.Off.ABOVE -> left + width - widths[i]
                null -> left + mark.fraction * width - widths[i] / 2f
            }
        }
        // Marks come low first. Two that overlap move apart by the same amount each.
        val gap = 4f * unit
        for (i in 1 until marks.size) {
            val overlap = lefts[i - 1] + widths[i - 1] + gap - lefts[i]
            if (overlap > 0f) {
                lefts[i - 1] -= overlap / 2f
                lefts[i] += overlap / 2f
            }
        }
        // Then back inside the strip, keeping their order.
        for (i in marks.indices) lefts[i] = lefts[i].coerceIn(left, left + width - widths[i])
        for (i in 1 until marks.size) lefts[i] = maxOf(lefts[i], lefts[i - 1] + widths[i - 1] + gap)
        for (i in marks.indices.reversed()) {
            lefts[i] = minOf(lefts[i], left + width - widths[i])
            if (i > 0) lefts[i - 1] = minOf(lefts[i - 1], lefts[i] - gap - widths[i - 1])
        }
        for (i in marks.indices) canvas.drawText(texts[i], lefts[i], baseline, label)
    }

    private companion object {
        const val RIM = 0xD9000000.toInt()
    }
}
