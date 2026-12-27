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
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * What the live screen lends a snapshot being opened. The snapshot takes copies:
 * nothing done to it reaches the live tools, and the camera goes on underneath.
 */
class LiveSetup(
    /** The live tools, for a snapshot saved without markup of its own. */
    val markup: SnapshotMarkup,
    val emissivity: Double,
    /** Limits of the damp and insulation overlays in °C, null while off, and their card notes. */
    val moistureLimitC: Double?,
    val insulationLimitC: Double?,
    val overlayNotes: List<String>,
    /** Every spot after the first shows its difference to spot 1. */
    val delta: Boolean,
    /** How shown pictures are turned, for a file that does not say. */
    val rotation: Int,
    val mirrored: Boolean,
    /** The layers' alignment, for a snapshot that does not hold its own. */
    val fovRatio: Float,
    val parallax: Float,
    val parallaxY: Float,
)

/**
 * A saved snapshot on a screen of its own: the picture with its tools, the palette,
 * the scale, emissivity and the isotherm, all working on the saved counts.
 *
 * Kept out of MainActivity, as [CalibrationScreen] and [EmissivityScreen] are, and
 * with a renderer, conversion and set of tools of its own. A snapshot with markup
 * opens the way it looked when it was taken; one without it borrows the live tools
 * and emissivity, which is how every snapshot used to open.
 *
 * "Save" keeps what was changed in the markup file, together with how the snapshot was
 * taken, so that can always be had back, and adds a card of what is on screen. The
 * counts are the measurement and are never written.
 */
class ReviewScreen(
    private val activity: Activity,
    /** The unit to show degrees in: the user's own now, not the snapshot's. */
    private val unit: () -> TempUnit,
    /** Gives a slider its - and + buttons, as everywhere else in the app. */
    private val steppable: (SeekBar, SeekBar.OnSeekBarChangeListener) -> Unit,
    private val store: GalleryStore,
    /** The snapshot's files have changed, perhaps after its screen was left. */
    private val written: () -> Unit,
    /** Goes back once nothing is left to ask about. */
    private val leave: () -> Unit,
) {
    private enum class Panel(val tab: Int, val view: Int) {
        TOOLS(R.id.reviewTabTools, R.id.reviewPanelTools),
        EMISSIVITY(R.id.reviewTabEmissivity, R.id.reviewPanelEmissivity),
        ISOTHERM(R.id.reviewTabIsotherm, R.id.reviewPanelIsotherm),
        SCALE(R.id.reviewTabScale, R.id.reviewPanelScale),
        PHOTO(R.id.reviewTabPhoto, R.id.reviewPanelPhoto),
    }

    private val locale: Locale get() = activity.uiLocale()

    private val picture: ThermalView = activity.findViewById(R.id.reviewPicture)
    private val info: TextView = activity.findViewById(R.id.reviewInfo)
    private val pickedRow: View = activity.findViewById(R.id.reviewPickedRow)
    private val pickedLabel: TextView = activity.findViewById(R.id.reviewPickedLabel)
    private val asShotButton: View = activity.findViewById(R.id.reviewAsShot)
    private val palettes: LinearLayout = activity.findViewById(R.id.reviewPalettes)
    private val scaleBar: ScaleBarView = activity.findViewById(R.id.reviewScaleBar)
    private val spotCount: TextView = activity.findViewById(R.id.reviewSpotCount)
    private val areaCount: TextView = activity.findViewById(R.id.reviewAreaCount)
    private val lineSwitch: Switch = activity.findViewById(R.id.reviewLineSwitch)
    private val extremesSwitch: Switch = activity.findViewById(R.id.reviewExtremesSwitch)
    private val emissivityLabel: TextView = activity.findViewById(R.id.reviewEmissivityLabel)
    private val emissivitySeek: SeekBar = activity.findViewById(R.id.reviewEmissivitySeek)
    private val reflectedLabel: TextView = activity.findViewById(R.id.reviewReflectedLabel)
    private val reflectedSeek: SeekBar = activity.findViewById(R.id.reviewReflectedSeek)
    private val savedValues: TextView = activity.findViewById(R.id.reviewSavedValues)
    private val isothermSwitch: Switch = activity.findViewById(R.id.reviewIsothermSwitch)
    private val isothermModes: LinearLayout = activity.findViewById(R.id.reviewIsothermModes)
    private val isothermRow: View = activity.findViewById(R.id.reviewIsothermRow)
    private val isothermLabel: TextView = activity.findViewById(R.id.reviewIsothermLabel)
    private val isothermSeek: SeekBar = activity.findViewById(R.id.reviewIsothermSeek)
    private val isothermRow2: View = activity.findViewById(R.id.reviewIsothermRow2)
    private val isothermLabel2: TextView = activity.findViewById(R.id.reviewIsothermLabel2)
    private val isothermSeek2: SeekBar = activity.findViewById(R.id.reviewIsothermSeek2)
    private val scaleSwitch: Switch = activity.findViewById(R.id.reviewScaleSwitch)
    private val lowLabel: TextView = activity.findViewById(R.id.reviewLowLabel)
    private val lowSeek: SeekBar = activity.findViewById(R.id.reviewLowSeek)
    private val highLabel: TextView = activity.findViewById(R.id.reviewHighLabel)
    private val highSeek: SeekBar = activity.findViewById(R.id.reviewHighSeek)

    private val photoNone: View = activity.findViewById(R.id.reviewPhotoNone)
    private val photoControls: View = activity.findViewById(R.id.reviewPhotoControls)
    private val fusionSwitch: Switch = activity.findViewById(R.id.reviewFusionSwitch)
    private val mixLabel: TextView = activity.findViewById(R.id.reviewMixLabel)
    private val mixSeek: SeekBar = activity.findViewById(R.id.reviewMixSeek)
    private val curtainLabel: TextView = activity.findViewById(R.id.reviewCurtainLabel)
    private val curtainSeek: SeekBar = activity.findViewById(R.id.reviewCurtainSeek)
    private val offsetLabel: TextView = activity.findViewById(R.id.reviewOffsetLabel)
    private val offsetSeek: SeekBar = activity.findViewById(R.id.reviewOffsetSeek)
    private val acrossLabel: TextView = activity.findViewById(R.id.reviewAcrossLabel)
    private val acrossSeek: SeekBar = activity.findViewById(R.id.reviewAcrossSeek)

    private val renderer = ThermalRenderer()
    private val compositor = Compositor()
    private val spots = SpotMeter()
    private val areas = MeasureAreas()
    private val line = LineProfile()

    private var snapshot: OpenedSnapshot? = null
    private var frame: ThermalFrame? = null
    private var live: LiveSetup? = null
    private var planck = Planck.DEVELOPMENT_UNIT
    private var rotation = 0
    private var mirrored = false
    private var showLine = false

    /** The spot or area the arrows move and "Delete" removes. */
    private var picked: Picked? = null
    private var showExtremes = false
    private var isotherm = Isotherm(IsothermMode.ABOVE, 40, 60)
    private var isothermOn = false

    /** Heat on the photo, asked for by the markup and possible: there is a photo. */
    private var fusion = false

    /** What the markup asked for, kept for saving also when there is no photo to do it. */
    private var fusionAsked = false

    /** The photo over the heat, as asked for; [hasPhoto] says whether there is one to show. */
    private var photo = PhotoMarkup(
        0, fov = Compositor.DEFAULT_FOV_RATIO, offset = Compositor.DEFAULT_PARALLAX, across = 0f,
    )
    private var hasPhoto = false

    private var note: String? = null

    /** The screen as last opened or saved, and as the snapshot was taken. */
    private var saved: SnapshotMarkup? = null
    private var shot: SnapshotMarkup? = null

    private var rangeFixed = false
    private var lowC = 0
    private var highC = 0

    /** The scale while it is not pinned: the window at the shot, or the frame's own. */
    private var autoWindow = ContrastRange(0f, 1f)

    /** The picture as last drawn, kept for tools that move over it without changing it. */
    private var composed: Bitmap? = null

    init {
        for (panel in Panel.entries) {
            activity.findViewById<View>(panel.tab).setOnClickListener { choose(panel) }
        }
        choose(Panel.TOOLS)
        activity.findViewById<View>(R.id.reviewCard).setOnClickListener { save() }
        info.setOnClickListener { editNote() }
        asShotButton.setOnClickListener { backToShot() }

        picture.onSpotMoved = { index, u, v -> spots.move(index, u, v); drawTools() }
        picture.onLineMoved = { which, u, v -> line.moveEnd(which, u, v); drawTools() }
        picture.onAreaMoved = { index, du, dv -> areas.move(index, du, dv); drawTools() }
        picture.onAreaResized = { index, u, v -> areas.resize(index, u, v); drawTools() }

        picture.onPicked = { tool, tapped ->
            pick(tool)
            // A drag may be made with any tab open; a tap has no other purpose.
            if (tool != null && tapped) {
                choose(Panel.TOOLS)
                pickedRow.post { pickedRow.requestRectangleOnScreen(Rect(0, 0, pickedRow.width, pickedRow.height)) }
            }
        }
        nudging(R.id.reviewPickedLeft, -1, 0)
        nudging(R.id.reviewPickedRight, 1, 0)
        nudging(R.id.reviewPickedUp, 0, -1)
        nudging(R.id.reviewPickedDown, 0, 1)

        fun onTap(id: Int, action: () -> Unit) = activity.findViewById<View>(id).setOnClickListener {
            action()
            bind()
            drawTools()
        }
        onTap(R.id.reviewPickedDelete) {
            picked?.let { if (it.area) areas.removeAt(it.index) else spots.removeAt(it.index) }
            pick(null)
        }
        onTap(R.id.reviewSpotMinus) { spots.remove() }
        onTap(R.id.reviewSpotPlus) { spots.add() }
        onTap(R.id.reviewAreaMinus) { areas.setCount(areas.count - 1) }
        onTap(R.id.reviewAreaPlus) { areas.setCount(areas.count + 1) }
        lineSwitch.setOnClickListener { showLine = lineSwitch.isChecked; drawTools() }
        extremesSwitch.setOnClickListener { showExtremes = extremesSwitch.isChecked; drawTools() }

        emissivitySeek.min = (Planck.MIN_EMISSIVITY * 100).roundToInt()
        slider(emissivitySeek) { planck = planck.copy(emissivity = it / 100.0) }
        slider(reflectedSeek) { planck = planck.copy(reflectedTemperature = REFLECTED_FROM_C + it + KELVIN) }

        isothermSwitch.setOnClickListener { isothermOn = isothermSwitch.isChecked; bind(); draw() }
        slider(isothermSeek) { isotherm = isotherm.copy(c = ISOTHERM_FROM_C + it) }
        slider(isothermSeek2) { isotherm = isotherm.copy(secondC = ISOTHERM_FROM_C + it) }

        scaleSwitch.setOnClickListener { rangeFixed = scaleSwitch.isChecked; bind(); draw() }
        // Moving an end is what pins the scale, as on the live screen, and one end
        // pushes the other rather than stopping dead under the finger.
        slider(lowSeek) {
            rangeFixed = true
            lowC = (RANGE_MIN_C + it).coerceAtMost(RANGE_MAX_C - MIN_SPAN_C)
            highC = highC.coerceAtLeast(lowC + MIN_SPAN_C)
        }
        slider(highSeek) {
            rangeFixed = true
            highC = (RANGE_MIN_C + it).coerceAtLeast(RANGE_MIN_C + MIN_SPAN_C)
            lowC = lowC.coerceAtMost(highC - MIN_SPAN_C)
        }

        fusionSwitch.setOnClickListener {
            fusionAsked = fusionSwitch.isChecked
            fusion = fusionAsked && hasPhoto
            bind()
            draw()
        }
        slider(mixSeek) { photo = photo.copy(mix = it) }
        slider(curtainSeek) { photo = photo.copy(curtain = it) }
        slider(offsetSeek) { photo = photo.copy(offset = (it - ALIGN_STEPS) / PER_MILLE) }
        slider(acrossSeek) { photo = photo.copy(across = (it - ALIGN_STEPS) / PER_MILLE) }
    }

    /** Fills the screen with [opened]; the caller brings it to the front. */
    fun open(opened: OpenedSnapshot, setup: LiveSetup) {
        val counts = opened.counts
        val own = opened.markup
        val markup = own ?: setup.markup
        snapshot = opened
        live = setup
        frame = ThermalFrame(
            width = counts.width,
            height = counts.height,
            raw = counts.raw,
            min = counts.raw.min(),
            max = counts.raw.max(),
            status = FrameStatus("{}"),
            jpeg = opened.visible,
        )
        // Before any spot is placed: the defaults are laid out as the viewer sees them.
        rotation = counts.meta["rotation"]?.toIntOrNull() ?: setup.rotation
        mirrored = counts.meta["mirrored"]?.toBooleanStrictOrNull() ?: setup.mirrored
        spots.rotation = rotation
        spots.mirrored = mirrored
        hasPhoto = opened.visible?.let(::isPicture) ?: false

        // The state as taken is what the controls make of it, so it is read off them.
        shot = own?.asShot?.let { apply(it); current() }
        apply(markup)
        saved = current()
        if (shot == null) shot = saved

        choose(Panel.TOOLS)
        refresh()
    }

    /** Sets the tools, the conversion and the colours to [markup]. */
    private fun apply(markup: SnapshotMarkup) {
        val opened = snapshot ?: return
        val own = opened.markup != null
        // Without markup only the camera's side of the conversion is the file's: the
        // emissivity stays as set, for re-reading with another one is what that is for.
        planck = opened.planck.copy(
            emissivity = markup.emissivity ?: if (own) opened.planck.emissivity else live!!.emissivity,
            reflectedTemperature = markup.reflectedC?.let { it + KELVIN } ?: opened.planck.reflectedTemperature,
        )
        pick(null)
        note = if (own) markup.note else opened.counts.meta["note"]
        spots.restore(markup.spots)
        areas.restore(markup.areas)
        showLine = markup.line != null
        val (from, to) = markup.line ?: LineProfile().let { it.start to it.end }
        line.restore(from, to)
        showExtremes = markup.extremes

        isothermOn = markup.isotherm?.on ?: false
        markup.isotherm?.let { isotherm = Isotherm(it.mode, it.c, it.secondC) }
        fusionAsked = markup.isotherm?.fusion == true
        fusion = fusionAsked && hasPhoto
        photo = (markup.photo ?: aligned(opened)).let {
            // On the sliders' grid, so that moving one there and back is no change.
            it.copy(offset = perMille(it.offset), across = perMille(it.across))
        }

        renderer.palette = markup.palette
        val scale = markup.scale
        rangeFixed = scale?.fixed ?: false
        // The live window follows another scene; only the snapshot's own fits it.
        autoWindow = scale?.takeIf { own && !it.fixed }?.let { window(it.lowC, it.highC) }
            ?: ContrastRange(frame!!.min.toFloat(), frame!!.max.toFloat())
        if (scale != null && rangeFixed) {
            lowC = scale.lowC.roundToInt().coerceIn(RANGE_MIN_C, RANGE_MAX_C - MIN_SPAN_C)
            highC = scale.highC.roundToInt().coerceIn(lowC + MIN_SPAN_C, RANGE_MAX_C)
        } else {
            seedRange()
        }
    }

    private fun perMille(share: Float) = (share * PER_MILLE).roundToInt() / PER_MILLE

    /** Heat alone, lined up as the snapshot's own file says or else as on the live screen. */
    private fun aligned(opened: OpenedSnapshot): PhotoMarkup {
        val setup = live!!
        return opened.markup?.photo?.copy(mix = 0, curtain = 100)
            ?: PhotoMarkup(0, fov = setup.fovRatio, offset = setup.parallax, across = setup.parallaxY)
    }

    private fun isPicture(jpeg: ByteArray): Boolean {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, size)
        return size.outWidth > 0 && size.outHeight > 0
    }

    /** What is on the screen now, in the form it is saved in. */
    private fun current(): SnapshotMarkup {
        fun hundredths(raw: Float) = Math.round(planck.rawToCelsius(raw.roundToInt()) * 100) / 100.0
        return SnapshotMarkup(
            spots = spots.positions(),
            areas = areas.positions(),
            line = if (showLine) line.start to line.end else null,
            extremes = showExtremes,
            isotherm = IsothermMarkup(isothermOn, isotherm.mode, isotherm.c, isotherm.secondC, fusionAsked),
            palette = renderer.palette,
            scale = if (rangeFixed) {
                ScaleMarkup(true, lowC.toDouble(), highC.toDouble())
            } else {
                ScaleMarkup(false, hundredths(autoWindow.lo), hundredths(autoWindow.hi))
            },
            photo = photo,
            note = note,
            emissivity = planck.emissivity,
            reflectedC = reflectedC(planck),
        )
    }

    /** Asks about unsaved changes; false when there are none and the screen can go. */
    fun handleBack(): Boolean {
        if (snapshot == null || current() == saved) return false
        AlertDialog.Builder(activity)
            .setTitle(R.string.review_unsaved)
            .setPositiveButton(R.string.note_save) { _, _ -> save(thenLeave = true) }
            .setNegativeButton(R.string.review_discard) { _, _ -> saved = current(); leave() }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
        return true
    }

    private fun backToShot() {
        apply(shot ?: return)
        refresh()
    }

    private fun editNote() {
        if (snapshot == null) return
        val field = EditText(activity).apply {
            id = R.id.reviewNoteField
            setText(note)
            setSelection(text.length)
            setHint(R.string.note_hint)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(SnapshotNote.MAX_LENGTH))
        }
        val frame = FrameLayout(activity).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(field)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.note_title)
            .setView(frame)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                note = SnapshotNote.clean(field.text.toString())
                bind()
            }
            .show()
    }

    private fun pick(tool: Picked?) {
        picked = tool
        picture.picked = tool
        pickedRow.visibility = if (tool == null) View.GONE else View.VISIBLE
        if (tool != null) {
            val name = if (tool.area) R.string.review_picked_area else R.string.review_picked_spot
            pickedLabel.text = activity.getString(name, tool.index + 1)
        }
    }

    /** Moves the picked tool by one pixel of the sensor, in the direction the viewer sees. */
    private fun nudge(right: Int, down: Int) {
        val tool = picked ?: return
        val frame = frame ?: return
        val (columns, rows) = ViewTransform.toSensor(right, down, rotation, mirrored)
        if (tool.area) {
            areas.move(tool.index, columns.toFloat() / frame.width, rows.toFloat() / frame.height)
        } else {
            // From pixel to pixel, by their centres: every press is another reading.
            val spot = spots.positions()[tool.index]
            fun next(at: Float, size: Int, by: Int): Float {
                val pixel = (at * size).toInt().coerceIn(0, size - 1)
                return if (by == 0) at else ((pixel + by).coerceIn(0, size - 1) + 0.5f) / size
            }
            spots.move(tool.index, next(spot.u, frame.width, columns), next(spot.v, frame.height, rows))
        }
        drawTools()
    }

    /** An arrow: a tap is one step, holding repeats, like - and + beside a slider. */
    private fun nudging(id: Int, right: Int, down: Int) {
        val arrow = activity.findViewById<View>(id)
        arrow.setOnClickListener { nudge(right, down) }
        arrow.setOnLongClickListener {
            it.post(object : Runnable {
                override fun run() {
                    if (!arrow.isPressed || picked == null) return
                    nudge(right, down)
                    arrow.postDelayed(this, NUDGE_REPEAT_MS)
                }
            })
            true
        }
    }

    /** Lets go of the snapshot once its screen is left. */
    fun close() {
        snapshot = null
        frame = null
        composed = null
    }

    /** Redraws everything, e.g. after the temperature unit changed. */
    fun refresh() {
        if (frame == null) return
        bind()
        draw()
    }

    /** How far the labels are turned back so they stay upright for the reader. */
    fun turnLabels(degrees: Int) {
        picture.labelRotation = degrees
    }

    // --- drawing --------------------------------------------------------------------

    private fun window(lowC: Double, highC: Double): ContrastRange? {
        val lo = planck.celsiusToRaw(lowC)
        val hi = planck.celsiusToRaw(highC)
        return if (lo.isNaN() || hi.isNaN() || hi <= lo) null else ContrastRange(lo.toFloat(), hi.toFloat())
    }

    private fun currentWindow(): ContrastRange =
        (if (rangeFixed) window(lowC.toDouble(), highC.toDouble()) else null) ?: autoWindow

    private fun shownIsotherm(): Isotherm? = if (isothermOn) isotherm else null

    /** The overlays the live screen paints, for a snapshot that has no markup of its own. */
    private fun borrowed(): LiveSetup? = live?.takeIf { snapshot?.markup == null }

    private fun below(limitC: Double?): IsothermBand? =
        limitC?.let(planck::celsiusToRaw)?.takeIf { !it.isNaN() }?.let { IsothermBand(null, it.toFloat()) }

    /** Colours the picture anew and everything that goes with it. */
    private fun draw() {
        val frame = frame ?: return
        val band = shownIsotherm()?.rawBand(planck::celsiusToRaw)
        renderer.fixedRange = currentWindow()
        renderer.isotherm = band
        renderer.moisture = below(borrowed()?.moistureLimitC)
        renderer.insulation = below(borrowed()?.insulationLimitC)
        renderer.fusion = fusion
        compositor.fovRatio = photo.fov
        compositor.parallax = photo.offset
        compositor.parallaxY = photo.across
        var thermal = renderer.snapshot(frame)
        var fused: Bitmap? = null
        if (fusion && band != null) {
            // The compositor draws into one bitmap of its own, and only here.
            fused = compositor.composeFusion(frame, renderer.maskCopy(frame, thermal, band))
            if (fused == null) {
                // A photo that does not decode: the band is painted green instead.
                fusion = false
                renderer.fusion = false
                thermal = renderer.snapshot(frame)
            }
        }
        val covered = fused ?: compositor.compose(frame, thermal, blend())
        if (covered != null && photo.curtain < 100) {
            compositor.uncover(covered, thermal, ViewTransform.rightOf(photo.curtain / 100f, rotation, mirrored))
        }
        // A photo that says its size but does not decode: the card must not claim it either.
        if (covered == null && !blend().isThermal) hasPhoto = false
        composed = covered ?: thermal
        val window = currentWindow()
        scaleBar.show(renderer.palette, window.lo, window.hi, planck, unit(), shownIsotherm())
        drawTools()
    }

    /** Heat on the photo is up, and takes the place of the mix. */
    private fun fused(): Boolean = fusion && isothermOn

    private fun blend(): Blend =
        if (!hasPhoto || fused() || photo.curtain == 0) Blend.THERMAL else Blend.of(photo.mix)

    private fun readings() = Readings(activity, planck, unit(), locale)

    private fun lineLabel(frame: ThermalFrame, r: Readings): LineLabel? =
        if (showLine) r.line(frame, line.start, line.end) else null

    /** The tools and their numbers over the picture as it is. */
    private fun drawTools() {
        val frame = frame ?: return
        val r = readings()
        picture.unit = unit()
        picture.spots = r.spots(frame, spots.positions(), live?.delta ?: false)
        picture.areas = r.areas(frame, areas.positions())
        picture.line = lineLabel(frame, r)
        picture.extremes = if (showExtremes) r.extremes(frame) else emptyList()
        composed?.let { picture.setImage(it, rotation, mirrored) }
        asShotButton.visibility = if (current() == shot) View.GONE else View.VISIBLE
    }

    // --- controls -------------------------------------------------------------------

    private fun choose(chosen: Panel) {
        for (panel in Panel.entries) {
            val on = panel == chosen
            activity.findViewById<View>(panel.view).visibility = if (on) View.VISIBLE else View.GONE
            option(activity.findViewById(panel.tab), on)
        }
    }

    private fun option(view: TextView, on: Boolean) {
        view.isSelected = on
        view.setBackgroundResource(if (on) R.drawable.bg_opt_on else R.drawable.bg_opt)
        view.setTextColor(activity.getColor(if (on) R.color.ff_accent else R.color.ff_text))
    }

    private fun slider(seek: SeekBar, onChange: (Int) -> Unit) =
        steppable(seek, object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                // - and + move the slider first and then report the move themselves.
                if (!fromUser) return
                onChange(progress)
                bind()
                draw()
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })

    /** Starts the pinned ends from the automatic window, widened to whole degrees. */
    private fun seedRange() {
        val lo = planck.rawToCelsius(autoWindow.lo.roundToInt())
        val hi = planck.rawToCelsius(autoWindow.hi.roundToInt())
        val low = if (lo.isNaN()) RANGE_MIN_C else kotlin.math.floor(lo).toInt()
        val high = if (hi.isNaN()) RANGE_MAX_C else kotlin.math.ceil(hi).toInt()
        lowC = low.coerceIn(RANGE_MIN_C, RANGE_MAX_C - MIN_SPAN_C)
        highC = high.coerceIn(lowC + MIN_SPAN_C, RANGE_MAX_C)
    }

    /** Sets every control to the state it stands for. */
    private fun bind() {
        val r = readings()
        // The count's - may have taken the picked one away.
        picked?.let { if (it.index >= if (it.area) areas.count else spots.count) pick(null) }
        showInfo()
        asShotButton.visibility = if (current() == shot) View.GONE else View.VISIBLE
        spotCount.text = spots.count.toString()
        enable(R.id.reviewSpotMinus, spots.count > 0)
        enable(R.id.reviewSpotPlus, spots.count < SpotMeter.MAX)
        areaCount.text = areas.count.toString()
        enable(R.id.reviewAreaMinus, areas.count > 0)
        enable(R.id.reviewAreaPlus, areas.count < MeasureAreas.MAX)
        lineSwitch.isChecked = showLine
        extremesSwitch.isChecked = showExtremes

        val reflected = reflectedC(planck)
        emissivityLabel.text = activity.getString(R.string.emissivity_chip, r.number(planck.emissivity, 2))
        emissivitySeek.progress = (planck.emissivity * 100).roundToInt()
        reflectedLabel.text = activity.getString(R.string.card_reflected, r.whole(reflected))
        reflectedSeek.progress = reflected - REFLECTED_FROM_C
        snapshot?.planck?.let {
            savedValues.text = activity.getString(
                R.string.review_saved_values, r.number(it.emissivity, 2), r.whole(reflectedC(it)),
            ).replace(" °", "\u00A0°")
        }

        isothermSwitch.isChecked = isothermOn
        buildIsothermModes()
        val between = isotherm.mode == IsothermMode.BETWEEN
        isothermModes.visibility = if (isothermOn) View.VISIBLE else View.INVISIBLE
        isothermRow.visibility = if (isothermOn) View.VISIBLE else View.GONE
        isothermRow2.visibility = if (isothermOn && between) View.VISIBLE else View.GONE
        isothermLabel.text = r.whole(isotherm.c)
        isothermLabel2.text = r.whole(isotherm.secondC)
        isothermSeek.progress = isotherm.c - ISOTHERM_FROM_C
        isothermSeek2.progress = isotherm.secondC - ISOTHERM_FROM_C

        scaleSwitch.isChecked = rangeFixed
        lowLabel.text = r.whole(lowC)
        highLabel.text = r.whole(highC)
        lowSeek.progress = lowC - RANGE_MIN_C
        highSeek.progress = highC - RANGE_MIN_C
        buildPalettes()
        bindPhoto(r)
    }

    /** A label with a share in it. Where it has to break, the % stays with its number. */
    private fun share(label: Int, value: Any): String = activity.getString(label, value).replace(" %", "\u00A0%")

    /**
     * The four labels take the width of the widest text they can show, so the sliders
     * line up and stay put as the values change. With a long word or large type that
     * would leave no slider, so there they stop short and break after the word.
     */
    private fun alignPhotoLabels(r: Readings) {
        val widest = r.signedPercent(-Compositor.ALIGN_RANGE)
        val samples = listOf(
            share(R.string.mix_label, 100), share(R.string.review_curtain, 100),
            share(R.string.align_label, widest), share(R.string.shift_label, widest),
        )
        val limit = activity.resources.displayMetrics.widthPixels * LABEL_SHARE
        val width = ceil(samples.maxOf { mixLabel.paint.measureText(it) }).coerceAtMost(limit).toInt()
        for (label in listOf(mixLabel, offsetLabel, acrossLabel, curtainLabel)) label.width = width
    }

    private fun bindPhoto(r: Readings) {
        alignPhotoLabels(r)
        photoNone.visibility = if (hasPhoto) View.GONE else View.VISIBLE
        photoControls.visibility = if (hasPhoto) View.VISIBLE else View.GONE
        // It paints the isotherm's band, so without one there is nothing to switch.
        fusionSwitch.visibility = if (isothermOn) View.VISIBLE else View.GONE
        fusionSwitch.isChecked = fusionAsked
        mixLabel.text = share(R.string.mix_label, photo.mix)
        mixSeek.progress = photo.mix
        curtainLabel.text = share(R.string.review_curtain, photo.curtain)
        curtainSeek.progress = photo.curtain
        offsetLabel.text = share(R.string.align_label, r.signedPercent(photo.offset))
        offsetSeek.progress = (photo.offset * PER_MILLE).roundToInt() + ALIGN_STEPS
        acrossLabel.text = share(R.string.shift_label, r.signedPercent(photo.across))
        acrossSeek.progress = (photo.across * PER_MILLE).roundToInt() + ALIGN_STEPS
        val shown = fused() || photo.mix > 0
        enableRow(mixSeek, !fused())
        for (seek in listOf(curtainSeek, offsetSeek, acrossSeek)) enableRow(seek, shown)
    }

    /** A slider with its label and buttons, dimmed while it would change nothing. */
    private fun enableRow(seek: SeekBar, on: Boolean) {
        val row = seek.parent as ViewGroup
        (row.parent as View).alpha = if (on) 1f else 0.4f
        for (i in 0 until row.childCount) row.getChildAt(i).isEnabled = on
    }

    private fun reflectedC(p: Planck): Int = (p.reflectedTemperature - KELVIN).roundToInt()

    private fun enable(id: Int, on: Boolean) = activity.findViewById<View>(id).run {
        isEnabled = on
        alpha = if (on) 1f else 0.4f
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private fun buildIsothermModes() {
        isothermModes.removeAllViews()
        listOf(
            IsothermMode.ABOVE to R.string.isotherm_mode_above,
            IsothermMode.BELOW to R.string.isotherm_mode_below,
            IsothermMode.BETWEEN to R.string.isotherm_mode_between,
        ).forEachIndexed { index, (mode, label) ->
            val view = TextView(activity, null, 0, R.style.Ff_Mono).apply {
                setText(label)
                textSize = 12f
                maxLines = 1
                gravity = Gravity.CENTER
                minHeight = dp(40)
                isClickable = true
                setOnClickListener {
                    isotherm = isotherm.copy(mode = mode)
                    bind()
                    draw()
                }
            }
            option(view, mode == isotherm.mode)
            isothermModes.addView(
                view,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (index > 0) marginStart = dp(6) },
            )
        }
    }

    private fun buildPalettes() {
        palettes.removeAllViews()
        Palette.entries.forEachIndexed { index, palette ->
            val chip = FrameLayout(activity).apply {
                setBackgroundResource(if (palette == renderer.palette) R.drawable.bg_opt_on else R.drawable.bg_opt)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                contentDescription = activity.getString(R.string.palette_chip_description, palette.label)
                isSelected = palette == renderer.palette
                isClickable = true
                setOnClickListener {
                    renderer.palette = palette
                    bind()
                    draw()
                }
                addView(
                    View(activity).apply { background = strip(palette) },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
            palettes.addView(
                chip,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    .apply { if (index > 0) marginStart = dp(6) },
            )
        }
    }

    private fun strip(palette: Palette) = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        IntArray(16) { palette.lut[it * 255 / 15] },
    ).apply { cornerRadius = dp(1).toFloat() }

    // --- what the snapshot is, and further cards of it ---------------------------------

    private fun place(): String? {
        val s = snapshot ?: return null
        val (lat, lon) = s.markup?.place ?: run {
            val lat = s.counts.meta["latitude"]?.toDoubleOrNull() ?: return null
            val lon = s.counts.meta["longitude"]?.toDoubleOrNull() ?: return null
            lat to lon
        }
        return SnapshotPlace.format(lat, lon)
    }

    private fun showInfo() {
        val s = snapshot ?: return
        val date = s.takenAt?.let {
            DateFormat.format(DateFormat.getBestDateTimePattern(locale, "ddMMyyyyHHmm"), it).toString()
        }
        info.text = listOfNotNull(date ?: s.base, note).joinToString(" · ")
    }

    /** The markup to write, or null when what is on file already says it. */
    private fun edited(s: OpenedSnapshot): SnapshotMarkup? {
        val now = current()
        // An emissivity of its own means markup made here, for a snapshot that came without:
        // that is the first edit, not how it was taken.
        val before = s.markup?.let { m -> m.asShot ?: m.takeIf { it.emissivity == null } }
        return when {
            now == saved -> null
            // Taken back to how it was: nothing is left of the editing.
            before != null && now == shot -> before
            else -> now.copy(unit = unit(), place = s.markup?.place, asShot = before)
        }
    }

    /**
     * With [thenLeave] the screen goes only once everything is on file: a failed save
     * keeps the edits in front of the user, and the gallery finds the new card.
     */
    private fun save(thenLeave: Boolean = false) {
        val s = snapshot ?: return
        val frame = frame ?: return
        val picture = composed ?: return
        val r = readings()
        val iso = shownIsotherm()
        val fused = fusion && iso != null
        val scene = CardScene(
            // Its own copy: the compositor may draw the next one over it.
            picture = picture.copy(Bitmap.Config.ARGB_8888, false),
            rotation = rotation,
            mirrored = mirrored,
            spots = r.spots(frame, spots.positions(), live?.delta ?: false),
            palette = renderer.palette,
            window = currentWindow(),
            planck = planck,
            geometry = SledInfo(
                frame.width, frame.height, s.counts.meta["lepton"]?.takeIf { it.isNotEmpty() }, bigEndianThermal = false,
            ),
            blend = blend(),
            fused = fused,
            rangeFixed = rangeFixed,
            takenAt = s.takenAt ?: Date(),
            extremes = if (showExtremes) r.extremes(frame) else emptyList(),
            areas = r.areas(frame, areas.positions()),
            line = lineLabel(frame, r),
            overlayNotes = listOfNotNull(iso?.let { r.isothermNote(it, fused) }) +
                borrowed()?.overlayNotes.orEmpty(),
            unit = unit(),
            note = note,
            place = place(),
            isotherm = iso,
        )
        val card = SnapshotCard.draw(activity, scene)
        val name = SnapshotSaver.extraCardName(s.base, Date())
        val markup = edited(s)
        if (markup != null) {
            saved = current()
            snapshot = OpenedSnapshot(s.base, s.counts, s.planck, markup, s.visible)
        }
        val onScreen = snapshot
        thread(name = "flir-card") {
            val message = try {
                if (markup != null) SnapshotFiles.saveMarkup(activity, store, s.base, markup)
                val saved = SnapshotSaver.save(
                    activity, card.bitmap, name, note = scene.note, place = scene.place, caption = card.caption,
                )
                activity.runOnUiThread {
                    written()
                    // Not when the user has gone back meanwhile: that would be one screen too far.
                    if (thenLeave && snapshot === onScreen) leave()
                }
                activity.getString(R.string.saved_to, saved.displayPath)
            } catch (e: Exception) {
                Log.e("Kelvinscope", "card save failed", e)
                // Not on file: "Save" has to try again, and leaving has to ask.
                if (markup != null) activity.runOnUiThread { if (snapshot?.markup === markup) saved = null }
                activity.getString(R.string.save_failed, e.message ?: e.javaClass.simpleName)
            }
            activity.runOnUiThread { Toast.makeText(activity, message, Toast.LENGTH_LONG).show() }
        }
    }

    private companion object {
        const val KELVIN = 273.15

        private const val NUDGE_REPEAT_MS = 80L

        /** The most of the screen's width the labels before the photo's sliders may take. */
        private const val LABEL_SHARE = 0.4f

        /** The alignment sliders move in tenths of a percent, [ALIGN_STEPS] either way. */
        const val PER_MILLE = 1000f
        const val ALIGN_STEPS = (Compositor.ALIGN_RANGE * PER_MILLE).toInt()
    }
}
