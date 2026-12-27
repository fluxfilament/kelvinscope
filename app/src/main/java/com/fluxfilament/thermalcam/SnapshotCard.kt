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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.format.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Everything a saved card needs to know, gathered while the shutter is pressed.
 *
 * A snapshot of the state rather than a handle on the live objects: the file is
 * written on a background thread, and the camera keeps running meanwhile.
 */
data class CardScene(
    /** The composed picture in sensor orientation, exactly as the live view is handed it. */
    val picture: Bitmap,
    val rotation: Int,
    val mirrored: Boolean,
    val spots: List<SpotLabel>,
    val palette: Palette,
    /** The contrast window in counts, or null before auto-gain has settled. */
    val window: ContrastRange?,
    val planck: Planck,
    val geometry: SledInfo?,
    val blend: Blend,
    /** Heat on the photo: the picture follows the isotherm, not [blend]. */
    val fused: Boolean = false,
    val rangeFixed: Boolean,
    val takenAt: Date,
    /** Max/Min markers, when they were on screen; empty otherwise. */
    val extremes: List<ExtremeLabel> = emptyList(),
    /** Measurement areas with their readings, as on screen. */
    val areas: List<AreaLabel> = emptyList(),
    /** The measuring line, when it was on. */
    val line: LineLabel? = null,
    /**
     * What the overlays painted, already worded - the isotherm's band, the damp
     * limit. A green or blue patch on a card says nothing without them.
     */
    val overlayNotes: List<String> = emptyList(),
    /** The unit the scale and the settings line are written in, as on screen. */
    val unit: TempUnit = TempUnit.CELSIUS,
    /** The user's own line about what the picture is of, already [SnapshotNote.clean]ed. */
    val note: String? = null,
    /** Where it was taken, already [SnapshotPlace.format]ted; null when off or unknown. */
    val place: String? = null,
    /** The isotherm the picture was painted with, marked on the scale; null when off. */
    val isotherm: Isotherm? = null,
)

/**
 * Draws the saved picture together with what it takes to read it: the colour scale,
 * the spot meters, and a line of the settings the numbers depend on.
 *
 * A bare thermal image is not evidence of anything. The same wall photographed twice
 * looks identical whether auto-gain spanned 24-34 C or a pinned window spanned
 * 0-100 C, and the emissivity that turned counts into those degrees is nowhere in the
 * file. Everything a reader would otherwise have to remember goes on the card.
 *
 * Drawn onto its own canvas rather than captured from the screen: a screenshot would
 * carry the phone's own size, its notch, whatever screen happened to be open, and it
 * would bake the interface chrome into a file that is meant to hold a measurement.
 *
 * [SnapshotSaver] still writes the untouched sensor picture beside it. This one is for
 * looking at and sending on; that one is the original.
 */
object SnapshotCard {

    /** The long side of the picture on the card, in pixels. */
    private const val PICTURE_LONG_SIDE = 960

    /**
     * How many drawing units fit across the picture's width on screen.
     *
     * The glyph sizes in [SpotGlyphs] are screen-density figures, tuned against a live
     * view roughly this many units wide. Dividing the card's picture by the same number
     * lands the crosshairs and readings at the size they look right at, instead of at
     * whatever the file's own pixel count would make them.
     */
    private const val UNITS_ACROSS = 345f

    /** The margin round the card, and a line of its text, in the same units. */
    private const val PAD = 20f
    private const val LINE_HEIGHT = 15f

    /** Set from the context at the start of each render; the card is drawn on one thread. */
    private var locale: Locale = Locale.ROOT

    /**
     * A drawn card, and the text under its picture in a form [withoutPlace] can redraw:
     * the number of lines it takes on the card, a line break, the text unbroken.
     */
    class Card(val bitmap: Bitmap, val caption: String)

    /** The PNG text keyword [Card.caption] is kept under, on cards that name a place. */
    const val CAPTION_KEY = "Caption"

    /**
     * The card [png] with [SnapshotPlace] gone from both the picture and the file, or
     * null when that cannot be done for certain - a card with no caption kept in it.
     * Drawn anew from the pixels, so nothing the old file carried comes along but the
     * note. [bare] is the sensor picture, which has no text drawn on it.
     */
    fun withoutPlace(context: Context, png: ByteArray, bare: Boolean): ByteArray? {
        val texts = PngText.read(png)
        val old = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val note = texts[PngText.COMMENT]
        if (bare) return SnapshotSaver.encode(old, note)
        val place = texts[SnapshotPlace.PNG_KEY] ?: return null
        val caption = texts[CAPTION_KEY] ?: return null
        val oldCount = caption.substringBefore('\n').toIntOrNull() ?: return null
        val tokens = caption.substringAfter('\n').split(SEPARATOR)
        val kept = tokens.filter { it != place }
        if (kept.size == tokens.size) return null

        // The card's width is the picture's and two margins; see draw.
        val pictureW = (old.width / (1f + 2 * PAD / UNITS_ACROSS)).roundToInt()
        val unit = pictureW / UNITS_ACROSS
        val paint = dataPaint(unit, Fonts.mono(context))
        val lines = wrap(kept.joinToString(SEPARATOR)) { paint.measureText(it) <= pictureW }
        val top = old.height - (PAD + LINE_HEIGHT * oldCount) * unit
        val card = Bitmap.createBitmap(
            old.width, (top + (LINE_HEIGHT * lines.size + PAD) * unit).roundToInt(), Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(card)
        canvas.drawColor(BACKGROUND)
        canvas.save()
        canvas.clipRect(0f, 0f, old.width.toFloat(), top)
        canvas.drawBitmap(old, 0f, 0f, null)
        canvas.restore()
        drawCaption(canvas, lines, top, unit, paint)
        return SnapshotSaver.encode(card, note)
    }

    fun render(context: Context, scene: CardScene): Bitmap = draw(context, scene).bitmap

    fun draw(context: Context, scene: CardScene): Card {
        val mono = Fonts.mono(context)
        locale = context.uiLocale()
        val src = scene.picture
        val turned = scene.rotation % 180 != 0
        val srcW = if (turned) src.height else src.width
        val srcH = if (turned) src.width else src.height
        val scale = PICTURE_LONG_SIDE.toFloat() / maxOf(srcW, srcH)
        val pictureW = (srcW * scale).roundToInt()
        val pictureH = (srcH * scale).roundToInt()

        val unit = pictureW / UNITS_ACROSS
        val pad = PAD * unit
        val gap = 14f * unit
        val barHeight = 14f * unit
        val tickArea = 20f * unit
        val lineHeight = LINE_HEIGHT * unit

        val data = dataTokens(context, scene)
        val dataPaint = dataPaint(unit, mono)
        val lines = wrap(data) { dataPaint.measureText(it) <= pictureW }

        val width = (pad * 2 + pictureW).roundToInt()
        val height = (
            pad + pictureH + gap + barHeight + tickArea + gap +
                lineHeight * lines.size + pad
            ).roundToInt()

        val card = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(card)
        canvas.drawColor(BACKGROUND)

        canvas.save()
        canvas.translate(pad, pad)
        drawPicture(canvas, scene, pictureW, pictureH, unit, mono)
        canvas.restore()

        canvas.save()
        canvas.translate(pad, pad + pictureH + gap)
        drawScale(canvas, scene, pictureW.toFloat(), barHeight, unit, mono)
        canvas.restore()

        drawCaption(canvas, lines, pad + pictureH + gap + barHeight + tickArea + gap, unit, dataPaint)
        return Card(card, "${lines.size}\n$data")
    }

    /** The picture of [scene] alone, turned as seen, with its tools and readings on it. */
    fun picture(context: Context, scene: CardScene): Bitmap {
        val turned = scene.rotation % 180 != 0
        val srcW = if (turned) scene.picture.height else scene.picture.width
        val srcH = if (turned) scene.picture.width else scene.picture.height
        val scale = PICTURE_LONG_SIDE.toFloat() / maxOf(srcW, srcH)
        val out = Bitmap.createBitmap((srcW * scale).roundToInt(), (srcH * scale).roundToInt(), Bitmap.Config.ARGB_8888)
        drawPicture(Canvas(out), scene, out.width, out.height, out.width / UNITS_ACROSS, Fonts.mono(context))
        return out
    }

    private fun dataPaint(unit: Float, mono: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MUTED
        textSize = 10.5f * unit
        typeface = mono
    }

    private fun drawCaption(canvas: Canvas, lines: List<String>, top: Float, unit: Float, paint: Paint) {
        var baseline = top + paint.textSize
        for (line in lines) {
            canvas.drawText(line, PAD * unit, baseline, paint)
            baseline += LINE_HEIGHT * unit
        }
    }

    /** The picture, in the well it sits in on screen, with the spot meters over it. */
    private fun drawPicture(
        canvas: Canvas,
        scene: CardScene,
        pictureW: Int,
        pictureH: Int,
        unit: Float,
        mono: Typeface,
    ) {
        val src = scene.picture
        val matrix = ViewTransform.matrixFor(
            srcW = src.width.toFloat(),
            srcH = src.height.toFloat(),
            viewW = pictureW.toFloat(),
            viewH = pictureH.toFloat(),
            rotation = scene.rotation,
            mirrored = scene.mirrored,
            into = Matrix(),
        )
        // Same nearest-neighbour blow-up as the live view: at 80x60 every pixel is a
        // measurement, and smoothing them would invent detail the sensor never saw.
        canvas.drawBitmap(src, matrix, Paint().apply { isFilterBitmap = false })

        val glyphs = SpotGlyphs(unit)
        // Held off the edge by a hair. On screen a label may run past the picture onto
        // the letterbox beside it, so butting up against the last column costs nothing;
        // here the picture's edge is the card's frame, and a reading that ends exactly
        // on it reads as cut off whether or not it is.
        val margin = 5f * unit
        val bounds = RectF(margin, margin, pictureW - margin, pictureH - margin)
        val point = FloatArray(2)
        // Frames and the line first, their reading blocks over them, markers and spots
        // on top. The blocks are laid out around the spots and markers - see
        // LabelPlacement - so they go in after those are measured, before drawn.
        val frames = ArrayList<Box>()
        if (scene.areas.isNotEmpty()) {
            val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * unit
                color = Color.WHITE
                pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f * unit, 4f * unit), 0f)
            }
            val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3.5f * unit
                color = 0x99000000.toInt()
            }
            val r = RectF()
            for (label in scene.areas) {
                val a = label.area
                r.set(a.left * src.width, a.top * src.height, a.right * src.width, a.bottom * src.height)
                matrix.mapRect(r)
                canvas.drawRect(r, shadow)
                canvas.drawRect(r, outline)
                frames += Box(r.left, r.top, r.right, r.bottom)
            }
        }
        val ends = scene.line?.let { line ->
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f * unit
                color = Color.WHITE
            }
            val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 4.5f * unit
                color = 0x99000000.toInt()
            }
            val e = floatArrayOf(
                line.start.u * src.width, line.start.v * src.height,
                line.end.u * src.width, line.end.v * src.height,
            )
            matrix.mapPoints(e)
            canvas.drawLine(e[0], e[1], e[2], e[3], shadow)
            canvas.drawLine(e[0], e[1], e[2], e[3], stroke)
            e
        }

        val taken = ArrayList<Box>()
        for (mark in scene.extremes) {
            point[0] = mark.u * src.width
            point[1] = mark.v * src.height
            matrix.mapPoints(point)
            taken += glyphs.extremeBoxes(point[0], point[1], mark.hot, mark.text, bounds)
        }
        for (spot in scene.spots) {
            point[0] = spot.u * src.width
            point[1] = spot.v * src.height
            matrix.mapPoints(point)
            taken += glyphs.labelBoxes(point[0], point[1], spot.number, spot.text, bounds)
        }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 11.5f * unit
            isFakeBoldText = true
            typeface = mono
        }
        val within = Box(bounds.left, bounds.top, bounds.right, bounds.bottom)
        val gap = 3f * unit
        if (scene.line != null && ends != null) {
            val lines = scene.line.text.split('\n')
            val box = LabelPlacement.lineBlock(
                ends[0], ends[1], ends[2], ends[3],
                glyphs.blockWidth(lines, text), glyphs.blockHeight(lines, text), gap, within, taken, frames,
            )
            glyphs.drawBlock(canvas, lines, text, box.left, box.top)
            taken += box
        }
        for ((i, label) in scene.areas.withIndex()) {
            val lines = ("A${label.number}\n" + label.text).split('\n')
            val box = LabelPlacement.areaBlock(
                frames[i], glyphs.blockWidth(lines, text), glyphs.blockHeight(lines, text), gap,
                within, taken, frames, ends,
            )
            glyphs.drawBlock(canvas, lines, text, box.left, box.top)
            taken += box
        }

        for (mark in scene.extremes) {
            point[0] = mark.u * src.width
            point[1] = mark.v * src.height
            matrix.mapPoints(point)
            glyphs.drawExtreme(canvas, point[0], point[1], mark.hot, mark.text, bounds)
        }
        for (spot in scene.spots) {
            point[0] = spot.u * src.width
            point[1] = spot.v * src.height
            matrix.mapPoints(point)
            glyphs.drawMarker(canvas, point[0], point[1])
            // No turning here, unlike on screen: a file has an up of its own, and the
            // reader's head is no longer attached to the phone that took it.
            glyphs.drawLabels(canvas, point[0], point[1], spot.number, spot.text, bounds)
        }

        canvas.drawRect(
            RectF(0f, 0f, pictureW.toFloat(), pictureH.toFloat()),
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = unit
                color = BORDER
            },
        )
    }

    /** The palette as a strip, the window's ends written out, and the degrees between. */
    private fun drawScale(
        canvas: Canvas,
        scene: CardScene,
        width: Float,
        barHeight: Float,
        unit: Float,
        mono: Typeface,
    ) {
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MUTED
            textSize = 10.5f * unit
            typeface = mono
        }
        val endPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT
            textSize = 12.5f * unit
            typeface = mono
        }

        val window = scene.window
        val loText: String
        val hiText: String
        if (window == null) {
            loText = EMPTY
            hiText = EMPTY
        } else {
            loText = degrees(scene.planck.rawToCelsius(window.lo.toInt()), scene.unit)
            hiText = degrees(scene.planck.rawToCelsius(window.hi.toInt()), scene.unit)
        }
        val loWidth = endPaint.measureText(loText)
        val hiWidth = endPaint.measureText(hiText)
        val inset = 8f * unit
        val barLeft = loWidth + inset
        val barRight = width - hiWidth - inset

        val endBaseline = barHeight / 2f + endPaint.textSize / 2f - 2f * unit
        canvas.drawText(loText, 0f, endBaseline, endPaint)
        canvas.drawText(hiText, width - hiWidth, endBaseline, endPaint)

        if (barRight <= barLeft) return
        val bar = RectF(barLeft, 0f, barRight, barHeight)
        val stops = IntArray(STOPS) { scene.palette.lut[it * 255 / (STOPS - 1)] }
        val radius = 2f * unit
        canvas.drawRoundRect(
            bar, radius, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    bar.left, 0f, bar.right, 0f, stops, null, Shader.TileMode.CLAMP,
                )
            },
        )
        canvas.drawRoundRect(
            bar, radius, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = unit
                color = BORDER
            },
        )

        if (window == null) return
        val tickPaint = Paint().apply { color = MUTED }
        val marks = IsothermScale.marks(scene.isotherm, scene.planck, window.lo, window.hi, scene.unit)
        val isotherm = IsothermScalePainter(unit, ThermalRenderer.ISOTHERM_COLOUR, mono, labelPaint.textSize)
        val room = isotherm.labelRoom(marks, scene.unit, bar.width())
        ScaleTicks.forEach(scene.planck, window.lo, window.hi, scene.unit) { fraction, degrees ->
            val x = bar.left + fraction * bar.width()
            canvas.drawRect(x, barHeight + 2f * unit, x + unit, barHeight + 6f * unit, tickPaint)
            if (IsothermScale.crowds(fraction, marks, room)) return@forEach
            val text = degrees.toString()
            val textWidth = labelPaint.measureText(text)
            val left = (x - textWidth / 2f).coerceIn(bar.left, bar.right - textWidth)
            canvas.drawText(text, left, barHeight + 17f * unit, labelPaint)
        }
        isotherm.drawOnBar(canvas, marks, bar.left, bar.width(), barHeight)
        isotherm.drawLabels(canvas, marks, scene.unit, bar.left, bar.width(), barHeight + 17f * unit)
    }

    /**
     * The settings the readings depend on, in one line: without them the degrees on
     * the card are a number without a method behind it.
     *
     * The Lepton's serial number is deliberately not among them. It identifies the
     * unit, and a card is made to be sent to people.
     */
    private fun dataTokens(context: Context, scene: CardScene): String {
        val tokens = mutableListOf<String>()
        // First: what the picture is of comes before how it was measured.
        scene.note?.let { tokens += it }
        tokens += DateFormat.format(DateFormat.getBestDateTimePattern(locale, "ddMMyyyyHHmm"), scene.takenAt).toString()
        // Where beside when.
        scene.place?.let { tokens += it }
        return (tokens + settings(context, scene)).joinToString(SEPARATOR)
    }

    /**
     * What the readings of [scene] depend on, and what was painted on it, in words. The
     * room default of the reflected temperature is left out unless [full].
     */
    fun settings(context: Context, scene: CardScene, full: Boolean = false): List<String> {
        val locale = context.uiLocale()
        val tokens = mutableListOf<String>()
        val info = scene.geometry
        tokens += when {
            info == null -> context.getString(R.string.geometry_unknown)
            info.versionLepton != null ->
                context.getString(R.string.geometry, info.width, info.height, info.versionLepton)
            else -> context.getString(R.string.geometry_short, info.width, info.height)
        }
        tokens += context.getString(
            R.string.emissivity_chip, String.format(locale, "%.2f", scene.planck.emissivity),
        )
        // A fused card says so in its overlay note; "IR only" beside it would contradict
        // the picture.
        if (!scene.fused) tokens += when {
            scene.blend.isThermal -> context.getString(R.string.card_blend_thermal)
            scene.blend.isVisibleOnly -> context.getString(R.string.card_blend_visible)
            else -> context.getString(R.string.card_blend_mix, scene.blend.visiblePercent)
        }
        // Only when moved off the room default: it is part of what the numbers mean.
        val reflectedC = (scene.planck.reflectedTemperature - 273.15).roundToInt()
        if (full || reflectedC != Materials.DEFAULT_REFLECTED_C) {
            tokens += context.getString(
                R.string.card_reflected, "${scene.unit.whole(reflectedC)} ${scene.unit.symbol}",
            )
        }
        if (!scene.planck.correction.isIdentity) {
            tokens += context.getString(R.string.card_correction, scene.planck.correction.label(locale, scene.unit))
        }
        tokens += scene.overlayNotes
        if (scene.rangeFixed) tokens += context.getString(R.string.card_range_fixed)
        if (scene.mirrored) tokens += context.getString(R.string.mirror_label)
        return tokens
    }

    /**
     * Breaks the data line at its separators so every line [fits], keeping whole
     * tokens together - a date split across two lines reads as two different dates.
     * A token wider than a line on its own (the overlay notes, which name the air
     * they were worked out for) is broken at its spaces, but never between a number
     * and its unit.
     */
    internal fun wrap(text: String, fits: (String) -> Boolean): List<String> {
        if (fits(text)) return listOf(text)
        return pack(text.split(SEPARATOR), SEPARATOR, fits)
            .flatMap { if (fits(it)) listOf(it) else pack(it.split(WORD_BREAK), " ", fits) }
    }

    private fun pack(parts: List<String>, glue: String, fits: (String) -> Boolean): List<String> {
        val lines = mutableListOf<String>()
        var current = ""
        for (part in parts) {
            val candidate = if (current.isEmpty()) part else "$current$glue$part"
            if (current.isNotEmpty() && !fits(candidate)) {
                lines += current
                current = part
            } else {
                current = candidate
            }
        }
        if (current.isNotEmpty()) lines += current
        return lines
    }

    private fun degrees(celsius: Double, unit: TempUnit): String =
        if (celsius.isNaN()) EMPTY else String.format(locale, "%.1f", unit.of(celsius)) + unit.symbol

    /** Stands in for a window auto-gain has not settled on yet. */
    private const val EMPTY = "—"
    private const val SEPARATOR = " · "

    /** A space, unless a unit follows it: "21 °C" and "80 %" stay on one line. */
    private val WORD_BREAK = Regex(" (?![°%])")
    private const val STOPS = 33

    // The F&F palette, matching res/values/colors.xml. Hard-coded rather than looked
    // up, because the card has one look whatever theme the app is showing.
    private const val BACKGROUND = 0xFF211B15.toInt()
    private const val TEXT = 0xFFEFE7D8.toInt()
    private const val MUTED = 0xFFA69A85.toInt()
    private const val BORDER = 0xFF453A2C.toInt()
}
