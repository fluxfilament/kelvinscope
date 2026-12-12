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
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/**
 * Draws one spot meter: the crosshair, the temperature beside it, and the number that
 * tells it from the other eight.
 *
 * Pulled out of [ThermalView] so a saved card can draw its spots with the same code
 * rather than a lookalike. The two draw at wildly different scales - screen density on
 * one side, a file's own pixels on the other - so the scale comes in as [unit], the
 * length everything here is measured in, instead of being read off the display.
 *
 * Text can be measured apart from the lines through [textUnit]: on screen the figures
 * follow the system font size and the crosshair does not. [numberSize] is the spot's
 * number in text units; the screen keeps it at Android's 12 sp floor, the card keeps
 * the size it was laid out with.
 */
class SpotGlyphs(
    private val unit: Float,
    textUnit: Float = unit,
    numberSize: Float = 11f,
) {

    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * unit
        color = Color.WHITE
    }
    private val markerShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f * unit
        color = Color.argb(160, 0, 0, 0)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * textUnit
        isFakeBoldText = true
    }
    private val textShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * unit
        color = Color.argb(200, 0, 0, 0)
        textSize = 13f * textUnit
        isFakeBoldText = true
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = numberSize * textUnit
        isFakeBoldText = true
    }
    private val numberShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * unit
        color = Color.argb(200, 0, 0, 0)
        textSize = numberSize * textUnit
        isFakeBoldText = true
    }

    /** Half the crosshair's ring, in the same units; the caller needs it to lay out around. */
    val radius: Float get() = 7f * unit

    /**
     * The crosshair at ([x], [y]).
     *
     * Kept apart from [drawLabels] because only the labels turn with the reader: a ring
     * with four ticks at right angles looks the same whichever way up it is, so turning
     * it would cost a save/restore to change nothing.
     */
    fun drawMarker(canvas: Canvas, x: Float, y: Float) {
        val r = radius
        for (paint in arrayOf(markerShadow, markerPaint)) {
            canvas.drawCircle(x, y, r, paint)
            canvas.drawLine(x - r * 1.7f, y, x - r * 0.5f, y, paint)
            canvas.drawLine(x + r * 0.5f, y, x + r * 1.7f, y, paint)
            canvas.drawLine(x, y - r * 1.7f, x, y - r * 0.5f, paint)
            canvas.drawLine(x, y + r * 0.5f, x, y + r * 1.7f, paint)
        }
    }

    /**
     * The reading and the number for the crosshair at ([x], [y]), kept inside [bounds].
     *
     * The reading gets the prime spot beside the crosshair, where the eye lands. The
     * number is only there to tell one spot from another, so it goes up and to the
     * left, out of the way of the figure that is actually being read. "Beside" and
     * "up" mean from the reader's side, so [bounds] is the area to stay within as seen
     * from there - which is not the same rectangle as the view's own once the phone is
     * turned.
     */
    fun drawLabels(canvas: Canvas, x: Float, y: Float, number: Int, reading: String, bounds: RectF) {
        val text = number.toString()
        val at = layOutLabels(x, y, text, reading, bounds)
        draw(canvas, reading, at[0], at[1], textPaint, textShadow)
        draw(canvas, text, at[2], at[3], numberPaint, numberShadow)
    }

    /**
     * What a spot takes up - crosshair, reading, number - for laying the blocks of
     * areas and the line out around it. Same arguments as [drawLabels].
     */
    fun labelBoxes(x: Float, y: Float, number: Int, reading: String, bounds: RectF): List<Box> {
        val text = number.toString()
        val at = layOutLabels(x, y, text, reading, bounds)
        val r = radius * 1.7f
        return listOf(
            Box(x - r, y - r, x + r, y + r),
            textBox(reading, at[0], at[1], textPaint),
            textBox(text, at[2], at[3], numberPaint),
        )
    }

    private val labelLayout = FloatArray(4)

    /** Reading's left and baseline, then the number's, as [drawLabels] places them. */
    private fun layOutLabels(x: Float, y: Float, number: String, reading: String, bounds: RectF): FloatArray {
        val r = radius
        val readingWidth = textPaint.measureText(reading)
        labelLayout[0] = if (x + r * 2f + readingWidth < bounds.right) x + r * 2f
        else x - r * 2f - readingWidth
        labelLayout[1] = (y + 5f * unit).coerceIn(
            bounds.top + textPaint.textSize,
            bounds.bottom - 4f * unit,
        )
        val numberWidth = numberPaint.measureText(number)
        labelLayout[2] = (x - r * 1.5f - numberWidth)
            .coerceIn(bounds.left, bounds.right - numberWidth)
        labelLayout[3] = (y - r * 1.5f).coerceAtLeast(bounds.top + numberPaint.textSize)
        return labelLayout
    }

    private fun textBox(text: String, left: Float, baseline: Float, paint: Paint) =
        Box(left, baseline + paint.ascent(), left + paint.measureText(text), baseline + paint.descent())

    private val hotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 70, 40) }
    private val coldFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(60, 170, 255) }
    private val triangleOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * unit
        color = Color.WHITE
    }
    private val triangle = android.graphics.Path()

    /**
     * A Max or Min marker: a small triangle, pointing up for the hottest place and
     * down for the coldest, with the figure beside it. Coloured and shaped unlike a
     * spot's crosshair, so nobody mistakes the one that moves by itself for one they
     * placed. Only the triangle's tip sits on the place; it is drawn upright to the
     * reader like the labels, so the caller turns the canvas first.
     */
    fun drawExtreme(canvas: Canvas, x: Float, y: Float, hot: Boolean, reading: String, bounds: RectF) {
        val s = 6f * unit
        triangle.reset()
        if (hot) {
            triangle.moveTo(x, y)
            triangle.lineTo(x - s, y - s * 1.6f)
            triangle.lineTo(x + s, y - s * 1.6f)
        } else {
            triangle.moveTo(x, y)
            triangle.lineTo(x - s, y + s * 1.6f)
            triangle.lineTo(x + s, y + s * 1.6f)
        }
        triangle.close()
        canvas.drawPath(triangle, if (hot) hotFill else coldFill)
        canvas.drawPath(triangle, triangleOutline)

        val at = layOutExtreme(x, y, hot, reading, bounds)
        draw(canvas, reading, at[0], at[1], textPaint, textShadow)
    }

    /** What a Max or Min marker takes up; same arguments as [drawExtreme]. */
    fun extremeBoxes(x: Float, y: Float, hot: Boolean, reading: String, bounds: RectF): List<Box> {
        val s = 6f * unit
        val at = layOutExtreme(x, y, hot, reading, bounds)
        return listOf(
            if (hot) Box(x - s, y - s * 1.6f, x + s, y) else Box(x - s, y, x + s, y + s * 1.6f),
            textBox(reading, at[0], at[1], textPaint),
        )
    }

    /** The reading's left and baseline beside a Max or Min marker. */
    private fun layOutExtreme(x: Float, y: Float, hot: Boolean, reading: String, bounds: RectF): FloatArray {
        val s = 6f * unit
        val width = textPaint.measureText(reading)
        labelLayout[0] = (if (x + s * 1.5f + width < bounds.right) x + s * 1.5f else x - s * 1.5f - width)
            .coerceIn(bounds.left, bounds.right - width)
        labelLayout[1] = (if (hot) y - s * 0.4f else y + s * 1.6f)
            .coerceIn(bounds.top + textPaint.textSize, bounds.bottom - 4f * unit)
        return labelLayout
    }

    /** Outline first, then the glyphs: legible over a light scene as well as a dark one. */
    private fun draw(canvas: Canvas, text: String, x: Float, y: Float, fill: Paint, outline: Paint) {
        canvas.drawText(text, x, y, outline)
        canvas.drawText(text, x, y, fill)
    }

    private val platePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(166, 0, 0, 0) }
    private val plateRect = RectF()
    private val platePad: Float get() = 4f * unit

    /** Width of [lines] in [paint] on their plate - see [drawBlock]. */
    fun blockWidth(lines: List<String>, paint: Paint): Float =
        lines.maxOf { paint.measureText(it) } + 2 * platePad

    /** Height of [lines] in [paint] on their plate - see [drawBlock]. */
    fun blockHeight(lines: List<String>, paint: Paint): Float =
        paint.textSize * (1 + (lines.size - 1) * LINE_SPACING) + paint.descent() + 2 * platePad

    /**
     * Lines of readings on a dark plate, top-left at ([left], [top]). For the blocks
     * of the areas and the line, placed by [LabelPlacement]: they can land on
     * anything - a bright picture, a dashed frame, a marker - and have to read over
     * all of it, which an outline round the letters alone did not manage.
     */
    fun drawBlock(canvas: Canvas, lines: List<String>, paint: Paint, left: Float, top: Float) {
        plateRect.set(left, top, left + blockWidth(lines, paint), top + blockHeight(lines, paint))
        canvas.drawRoundRect(plateRect, 3f * unit, 3f * unit, platePaint)
        var y = top + platePad + paint.textSize
        for (line in lines) {
            canvas.drawText(line, left + platePad, y, paint)
            y += paint.textSize * LINE_SPACING
        }
    }

    private companion object {
        const val LINE_SPACING = 1.15f
    }
}
