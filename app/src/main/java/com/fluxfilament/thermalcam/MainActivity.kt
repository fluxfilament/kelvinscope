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

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.OrientationEventListener
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.Space
import android.widget.TextView
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The whole interface: a live view and the five screens behind it.
 *
 * Screens are views in one window rather than separate activities. The reason is the
 * camera: this activity owns the USB connection and the one-shot sledInformation
 * message that carries the sensor geometry, and handing the window to another activity
 * puts both at risk for no gain. It also means the field-of-view screen shows live
 * frames, which is the only way to line two lenses up.
 */
class MainActivity : Activity(), FlirOneCamera.Listener {

    /** Which screen is in front. Read on the camera thread to skip hidden work. */
    @Volatile
    private var screen = Screen.LIVE

    private enum class Screen { LIVE, SETTINGS, EMISSIVITY, FOV, CALIBRATION, LOG, LANGUAGE }

    /** Which end of the scale the sheet is editing, or null when it is closed. */
    private enum class SheetTarget { LOW, HIGH }

    private class GlossPreset(
        val nameRes: Int,
        val examplesRes: Int,
        val emissivity: Double,
        val gloss: Float,
        val isDefault: Boolean = false,
    )

    private companion object {
        const val TAG = "Kelvinscope"
        const val ACTION_USB_PERMISSION = "com.fluxfilament.thermalcam.USB_PERMISSION"
        const val MAX_LOG_LINES = 400
        const val PREFS = "flir-one-viewer"
        const val PREF_EMISSIVITY = "emissivity"
        const val PREF_FOV_RATIO = "fovRatio"
        const val PREF_PARALLAX = "parallax"
        const val PREF_PARALLAX_Y = "parallaxY"
        const val PREF_BLEND_MIX = "blendMix"
        const val PREF_ROTATION = "rotation"
        const val INTERFACE_TURN_MS = 250L
        const val PREF_SPOTS = "spots"
        const val PREF_MIRRORED = "mirrored"
        const val PREF_RANGE_FIXED = "rangeFixed"
        const val PREF_RANGE_LOW = "rangeLow"
        const val PREF_RANGE_HIGH = "rangeHigh"
        const val PREF_PALETTE = "palette"
        const val PREF_EXTREMES = "extremes"
        const val PREF_DELTA = "deltaToSpot1"
        const val PREF_ASK_NOTE = "askNote"
        const val PREF_PLACE = "place"
        const val PREF_LINE = "lineProfile"
        const val PREF_REFLECTED = "reflectedC"

        /** The reflected-temperature slider starts here, one step per degree. */
        const val REFLECTED_FROM_C = -40
        const val PREF_ISOTHERM = "isothermC"
        const val PREF_ISOTHERM_MODE = "isothermMode"
        const val PREF_ISOTHERM_2 = "isothermC2"
        const val PREF_FUSION = "isothermFusion"
        const val PREF_ALARM_MODE = "alarmMode"
        const val PREF_ALARM_C = "alarmC"
        const val PREF_MOISTURE_LIMIT = "moistureLimit"
        const val PREF_MOISTURE_AIR = "moistureAirC"
        const val PREF_MOISTURE_RH = "moistureRh"

        /** Air temperature slider from here, one degree a step; humidity from 10 %. */
        const val MOISTURE_AIR_FROM_C = -10
        const val MOISTURE_RH_FROM = 10
        const val PREF_INSULATION = "insulationIndex"
        const val PREF_INSULATION_OUT = "insulationOutsideC"
        const val INSULATION_OUT_FROM_C = -30
        const val PREF_THEME = "theme"
        const val PREF_AREAS = "areaCount"

        // Each mode's switch, apart from what it is set to (see ModeState). Absent in
        // settings saved before the switches, which ModeState.read still understands.
        const val PREF_ISOTHERM_ON = "isothermOn"
        const val PREF_ALARM_ON = "alarmOn"
        const val PREF_MOISTURE_ON = "moistureOn"
        const val PREF_INSULATION_ON = "insulationOn"
        const val PREF_AREAS_ON = "areasOn"
        const val PREF_TIMELAPSE_INTERVAL = "timelapseInterval"

        /** What each mode is set to the first time it is turned on. */
        const val DEFAULT_ISOTHERM_C = 40
        const val DEFAULT_MOISTURE_LIMIT = 100
        const val DEFAULT_INSULATION_INDEX = 70
        const val DEFAULT_AREAS = 1
        const val DEFAULT_TIMELAPSE_MS = 5000L
        const val REQUEST_COUNTS = 42
        const val REQUEST_CSV = 43
        const val REQUEST_PLACE = 44
        const val REVIEW_REFRESH_MS = 120L

        /** Which "you can drag it" hints have been shown, once each. */
        const val PREF_HINT_SPOT = "hintDragSpot"
        const val PREF_HINT_AREA = "hintDragArea"
        const val PREF_HINT_LINE = "hintDragLine"

        /** How long the hint stays, unless tapped away. */
        const val DRAG_HINT_MS = 5000L

        /** How fast a held - or + keeps stepping. */
        const val STEP_REPEAT_MS = 70L
        const val STATE_IN_SETTINGS = "inSettings"
        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"
        const val THEME_SYSTEM = "system"

        /** The isotherm slider: 0 is off, then one step per degree from here. */
        const val ISOTHERM_FROM_C = -20

        /** Alignment slider covers +/- this fraction of the visible frame's width. */
        const val ALIGN_RANGE = 0.10f

        /**
         * Ends of the fixed-contrast scale, in whole degrees. Roughly the span this
         * camera is specified for, widened a little at the top: readings above it are
         * increasingly meaningless, but a window that cannot reach a soldering iron is
         * more annoying than one that can be set somewhere useless.
         */
        const val RANGE_MIN_C = -20
        const val RANGE_MAX_C = 150

        /** The window never closes completely; below a degree everything saturates. */
        const val MIN_SPAN_C = 1

        /** Where the window sits before it has ever been set: indoor scenes. */
        const val DEFAULT_RANGE_LOW_C = 15
        const val DEFAULT_RANGE_HIGH_C = 40

        /**
         * How far past halfway the phone has to be turned before the labels follow.
         *
         * Rounding at exactly 45 degrees makes them flip back and forth while the
         * phone is held on a diagonal, which is far more distracting than being a
         * little late to turn.
         */
        const val ROTATION_HYSTERESIS = 60

        /** MIN/MAX readouts while the frame behind them is no longer live. */
        const val STALE_ALPHA = 0.4f

        /** The alarm's vibration: off, on, off, on, in milliseconds. */
        val ALARM_BUZZ_MS = longArrayOf(0, 250, 150, 250)

        /** How close to a preset counts as being on it. */
        const val PRESET_TOLERANCE = 0.025

        /** The note sheet's distance below the status bar, clear of the top bar's buttons. */
        private const val NOTE_TOP_DP = 64

        /** Gap between the sheet and the bottom of the window, over the bars below it. */
        const val SHEET_LIFT_DP = 240

        val MATCH: Int = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP: Int = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    /**
     * The official app's own surface presets, which are a decent guide and worth
     * matching: someone used to that app should find the same four choices here.
     */
    private val glossPresets = listOf(
        GlossPreset(R.string.preset_matte, R.string.preset_matte_examples, 0.95, 0f, isDefault = true),
        GlossPreset(R.string.preset_semi_matte, R.string.preset_semi_matte_examples, 0.80, 0.22f),
        GlossPreset(R.string.preset_semi_gloss, R.string.preset_semi_gloss_examples, 0.60, 0.50f),
        GlossPreset(R.string.preset_gloss, R.string.preset_gloss_examples, 0.30, 0.85f),
    )

    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    private lateinit var usbManager: UsbManager
    private lateinit var camera: FlirOneCamera
    private val renderer = ThermalRenderer()
    private val compositor = Compositor()

    /** Snapshots get their own, so composing a file cannot race the live view. */
    private val snapshotCompositor = Compositor()

    /** And so does the field-of-view preview: the decoder reuses one bitmap. */
    private val previewCompositor = Compositor()

    private lateinit var root: FrameLayout

    // live screen
    private lateinit var screenLive: View
    private lateinit var topBar: View
    private lateinit var stateStamp: TextView
    private lateinit var geometryView: TextView
    private lateinit var thermalView: ThermalView
    private lateinit var emptyHint: TextView

    /** Once per kind of thing on the picture: "drag it". */
    private lateinit var dragHint: TextView

    /** Set when the stream stopped by itself, cleared when it starts again. */
    @Volatile
    private var stoppedWithReason = false
    private lateinit var flashView: View
    private lateinit var mixRow: View
    private lateinit var mixLabel: TextView
    private lateinit var mixSeek: SeekBar
    private lateinit var alignRow: View
    private lateinit var alignLabel: TextView
    private lateinit var alignSeek: SeekBar
    private lateinit var scaleBar: ScaleBarView
    private lateinit var rangeLowValue: TextView
    private lateinit var rangeHighValue: TextView
    private lateinit var lockButton: ImageButton
    private lateinit var emissivityChip: TextView
    private lateinit var bottomBar: View
    private lateinit var blendTool: View
    private lateinit var blendIcon: ImageView
    private lateinit var blendLabel: TextView
    private lateinit var mirrorTool: View
    private lateinit var mirrorIcon: ImageView
    private lateinit var mirrorLabel: TextView
    private lateinit var spotMinusButton: ImageButton
    private lateinit var spotPlusButton: ImageButton
    private lateinit var spotCountValue: TextView

    // settings screen
    private lateinit var screenSettings: View
    private lateinit var settingsHeader: View
    private lateinit var paletteOptions: LinearLayout
    private lateinit var rotationOptions: LinearLayout
    private lateinit var emissivitySummary: TextView
    private lateinit var extremesSummary: TextView
    private lateinit var deltaSummary: TextView
    private lateinit var lineSummary: TextView
    private val lineProfile = LineProfile()

    /** The measuring line is on. Camera thread reads it. */
    @Volatile
    private var showLine = false

    /** Each spot from the second on also shows how far it is from spot 1. Camera thread reads it. */
    @Volatile
    private var showDelta = false
    private lateinit var spotLogSummary: TextView
    private lateinit var isothermSummary: TextView
    private lateinit var themeOptions: LinearLayout
    private lateinit var tempUnitOptions: LinearLayout

    /** The unit temperatures are shown in; everything kept stays in °C. Camera thread reads it. */
    @Volatile
    private var tempUnit = TempUnit.CELSIUS
    private lateinit var paletteStrip: LinearLayout
    private lateinit var areaOptions: LinearLayout
    private val measureAreas = MeasureAreas()

    /** The isotherm's switch, and the threshold it keeps while off. */
    private var isothermOn = false
    private var isothermAt = DEFAULT_ISOTHERM_C

    /** The isotherm threshold in degrees, or null when off. */
    private val isothermC: Int? get() = if (isothermOn) isothermAt else null
    private var isothermMode = IsothermMode.ABOVE

    /** The other end of the band, for [IsothermMode.BETWEEN]. */
    private var isothermC2 = 60
    private lateinit var isothermModes: LinearLayout
    private lateinit var isothermSeek2: SeekBar
    private lateinit var isothermShow: LinearLayout
    private lateinit var alarmSummary: TextView
    private lateinit var alarmModes: LinearLayout
    private lateinit var alarmSeek: SeekBar
    private val alarm = TemperatureAlarm()

    /** The alarm's switch, and which end it watches while off; [alarm] gets OFF then. */
    private var alarmOn = false
    private var alarmChoice = TemperatureAlarm.Mode.MAX_ABOVE
    private lateinit var moistureSummary: TextView
    private lateinit var moistureModes: LinearLayout
    private lateinit var moistureInputs: View
    private lateinit var moistureAirLabel: TextView
    private lateinit var moistureRhLabel: TextView

    /** The damp check's switch, and its limit while off: 100 condensation, 80 mould. */
    private var moistureOn = false
    private var moistureChoice = DEFAULT_MOISTURE_LIMIT

    /** Surface humidity limit in percent: 0 off, 100 condensation, 80 mould. */
    private val moistureLimit: Int get() = if (moistureOn) moistureChoice else 0
    private var moistureAirC = 20
    private var moistureRh = 50
    private lateinit var insulationSummary: TextView
    private lateinit var insulationModes: LinearLayout
    private lateinit var insulationOutsideLabel: TextView
    private lateinit var insulationOutsideSeek: SeekBar

    /** The insulation check's switch, and its thermal index limit while off. */
    private var insulationOn = false
    private var insulationChoice = DEFAULT_INSULATION_INDEX

    /** Thermal index limit in percent, 0 when off. */
    private val insulationIndex: Int get() = if (insulationOn) insulationChoice else 0
    private lateinit var insulationAirLabel: TextView
    private lateinit var insulationAirSeek: SeekBar
    private var outsideC = -5

    /** Made on first use and kept: creating one per beep is slow and can fail. */
    private var tone: android.media.ToneGenerator? = null

    private lateinit var timelapseSummary: TextView
    private lateinit var timelapseOptions: LinearLayout

    /** The time-lapse being recorded, or null. Fed on the camera thread. */
    @Volatile
    private var timelapse: Timelapse? = null
    private var timelapseStartedAt: Date? = null

    /** The interval the next time-lapse runs at, kept while none is recording. */
    private var timelapseInterval = DEFAULT_TIMELAPSE_MS

    /** Measurement areas: the switch, and how many there are while it is on. */
    private var areasOn = false
    private var areasChoice = DEFAULT_AREAS

    /**
     * A frame has reached the screen since the camera last started, so there is
     * something to save. Cleared when the camera stops: the frame left on screen
     * then is only veiled, not live.
     */
    @Volatile
    private var sawFrame = false

    /** The log's recent run for the on-screen graph, and the last copy taken of it. */
    private val trendBuffer = TrendBuffer()

    @Volatile
    private var trendSnapshot: Array<FloatArray?>? = null

    /** The temperature log being recorded, or null. Fed on the camera thread. */
    @Volatile
    private var spotLog: SpotLog? = null
    private var spotLogStartedAt: Date? = null

    /** Max/Min markers on the live picture. Read on the camera thread. */
    @Volatile
    private var showExtremes = false
    private lateinit var fovSummary: TextView
    private lateinit var logSummary: TextView

    // language screen
    private lateinit var screenLanguage: View
    private lateinit var languageRows: LinearLayout
    private lateinit var languageSummary: TextView

    // emissivity screen
    private lateinit var screenEmissivity: View
    private lateinit var emissivityHeader: View
    private lateinit var emissivityBig: TextView
    private lateinit var emissivitySurface: TextView
    private lateinit var emissivitySeek: SeekBar
    private lateinit var emissivityMarks: FrameLayout
    private lateinit var presetRows: LinearLayout
    private lateinit var materialRows: LinearLayout
    private lateinit var reflectedValue: TextView
    private lateinit var reflectedSeek: SeekBar
    private lateinit var metalSwatch: View

    // field of view screen
    private lateinit var screenFov: View
    private lateinit var fovHeader: View
    private lateinit var splitPreview: SplitPreviewView
    private lateinit var thumbThermal: ImageView
    private lateinit var thumbVisible: ImageView
    private lateinit var cropRect: View
    private lateinit var fovValue: TextView
    private lateinit var fovSeek: SeekBar
    private lateinit var fovAlignLabel: TextView
    private lateinit var fovShiftLabel: TextView
    private lateinit var fovShiftSeek: SeekBar
    private lateinit var fovAlignSeek: SeekBar
    private lateinit var fovResThermal: TextView
    private lateinit var fovResVisible: TextView

    // calibration and log screens
    private lateinit var screenCalibration: View
    private lateinit var calibrationHeader: View
    private lateinit var screenLog: View
    private lateinit var logHeader: View
    private lateinit var logScroll: ScrollView
    private lateinit var logView: TextView
    private lateinit var statFrameValue: TextView
    private lateinit var statLeptonValue: TextView
    private lateinit var statStreamValue: TextView
    private lateinit var statFfcValue: TextView
    private lateinit var statResyncValue: TextView
    private lateinit var statSceneValue: TextView

    // scale sheet
    private lateinit var sheetLayer: View
    private lateinit var sheetRange: View
    private lateinit var sheetTitle: TextView
    private lateinit var sheetValue: TextView
    private lateinit var sheetStamp: TextView
    private lateinit var sheetHint: TextView
    private lateinit var sheetSeek: SeekBar
    private lateinit var sheetOther: TextView

    private val screenViews by lazy {
        mapOf(
            Screen.LIVE to screenLive,
            Screen.SETTINGS to screenSettings,
            Screen.EMISSIVITY to screenEmissivity,
            Screen.FOV to screenFov,
            Screen.CALIBRATION to screenCalibration,
            Screen.LOG to screenLog,
            Screen.LANGUAGE to screenLanguage,
        )
    }

    /** Where "back" goes, innermost last. */
    private val backStack = ArrayDeque<Screen>()

    private var sheetTarget: SheetTarget? = null

    // snapshot note
    private lateinit var noteLayer: View
    private lateinit var noteSheet: View
    private lateinit var noteText: EditText

    /**
     * A snapshot taken but not written yet, waiting for its note. Everything read from
     * the frame is already in it, so what is saved is what was on screen at the press,
     * however long the note takes to type.
     */
    private class PendingSnapshot(
        val name: String,
        val scene: CardScene,
        val original: Bitmap,
        val counts: (note: String?, place: Fix?) -> ByteArray,
        /** Everything drawn over the shot, without the note and place, which come later. */
        val markup: SnapshotMarkup,
        /** The visible photo as the camera sent it, or null when the frame had none. */
        val visible: ByteArray?,
    )

    private var pendingSnapshot: PendingSnapshot? = null

    /** Whether the shutter asks for a note; off, it saves at once, as before notes. */
    private var askNote = true

    /**
     * Whether snapshots carry where they were taken. Off by default, and while it is
     * off nothing asks the phone for a position or for the permission to.
     */
    private var placeOn = false

    private val placeFinder by lazy { PlaceFinder(this) }

    /** Mixing the visible layer costs a JPEG decode per frame, so it starts off. */
    private var blend = Blend.THERMAL

    /** The share the overlay comes back at when it is turned on; remembered. */
    private var mixPercent = Blend.DEFAULT_MIX

    /**
     * Mirrored by default: plugged into the phone the camera points back at whoever
     * is holding it, and an unmirrored front camera reads as wrong to everyone.
     */
    private var mirrored = true

    /**
     * Which way the picture has to be turned. A setting, not a constant: USB-C goes
     * in either way up, and flipping the dongle turns the sensor with it.
     */
    private var rotation = ViewTransform.DEFAULT_ROTATION

    private val spotMeter = SpotMeter()

    /**
     * How far the phone itself is turned, in degrees clockwise from upright.
     *
     * The window is locked to portrait so that it cannot fight the camera bolted to
     * it (the half turn in [windowTurn] happens inside it), which means turning the phone
     * sideways turns everything drawn in it - the spot readings included - and
     * leaves them sideways to the person reading them. The
     * accelerometer is the only thing left that still knows which way is up, and it
     * is used for this and nothing else: the picture stays where the camera put it.
     */
    private var deviceRotation = 0

    /**
     * How far the interface is turned inside the window: 0, or 180 when the phone is
     * upside down.
     *
     * Only the half turn, so the panels and the scale stay readable either way up;
     * a quarter turn would have to relay out a portrait screen sideways. It is done
     * by turning the root view rather than asking for reversePortrait: Samsung never
     * gives an app the upside-down rotation (mAllowAllRotations=false - the sensor
     * proposes ROTATION_180 and the window stays at 0), so the system route did
     * nothing on the phone this is built on. A turned interface drags the picture
     * along with it, against a scene that never moved, so the picture is turned back
     * by the same amount: [viewRotation] is what it is actually drawn with.
     */
    private var windowTurn = 0

    private val viewRotation: Int get() = (rotation + windowTurn) % 360

    private val orientationListener by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                // Reported when the phone is lying flat, where "up" has no meaning.
                if (degrees == ORIENTATION_UNKNOWN) return
                val snapped = snapRotation(degrees, deviceRotation)
                if (snapped == deviceRotation) return
                deviceRotation = snapped
                // Sideways keeps whichever way up the interface already was.
                when (snapped) {
                    0 -> turnInterface(0)
                    180 -> turnInterface(180)
                }
                updateLabelRotation()
            }
        }
    }

    /**
     * The fixed contrast window, held in degrees rather than in the counts the
     * renderer wants. Degrees are what the user set and what survives a change of
     * emissivity; the counts are re-derived from them whenever either moves.
     */
    private var rangeFixed = false
    private var rangeLowC = DEFAULT_RANGE_LOW_C
    private var rangeHighC = DEFAULT_RANGE_HIGH_C

    /** Numbers are written the way the interface reads them - see [uiLocale]. */
    private val locale: Locale get() = uiLocale()

    /**
     * Coefficients for the unit this was developed on, with the user's emissivity
     * applied on top. Readings from another camera will be off - see [Planck] for how
     * to read its own out of a saved JPEG.
     */
    @Volatile
    private var planck = Planck.DEVELOPMENT_UNIT

    /**
     * A saved snapshot being looked at again instead of the camera, or null for the
     * live view. Everything that works on a live frame - spots, areas, markers,
     * palettes, emissivity, the shutter - works on this one, which is the whole
     * point of keeping the counts: the picture can be measured afresh later.
     */
    @Volatile
    private var review: ThermalFrame? = null

    /** The live conversion, put back when the review ends. */
    private var planckBeforeReview: Planck? = null

    private lateinit var calibration: CalibrationScreen
    private lateinit var calibrationSummary: TextView

    private val logLines = ArrayDeque<String>()
    private val repaintPending = AtomicBoolean(false)

    private var geometry: SledInfo? = null
    private var lastStats: FlirOneCamera.Stats? = null

    /** Written from the camera thread, read on the UI thread. */
    @Volatile
    private var calibrating = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device: UsbDevice? = intent.usbDeviceExtra()
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        device?.let { camera.start(it) }
                        refreshTopBar()
                    } else {
                        onLog("USB permission denied by user for device: $device")
                        refreshTopBar()
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    stoppedWithReason = false
                    intent.usbDeviceExtra()?.let { requestPermissionOrStart(it) }
                    refreshTopBar()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    onLog("Camera detached.")
                    camera.stop()
                    refreshTopBar()
                }
            }
        }
    }

    /**
     * The theme setting, applied by overriding the night bit of the configuration
     * before any resource is read: values/ holds the dark colours, values-notnight/
     * the light ones. Dark stays the default whatever the phone is set to, as it has
     * been since the first version.
     */
    override fun attachBaseContext(newBase: Context) {
        val prefs = newBase.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val config = Configuration(newBase.resources.configuration)
        var changed = AppLanguage.applyTo(config, prefs)
        val night = when (prefs.getString(PREF_THEME, THEME_DARK)) {
            THEME_LIGHT -> Configuration.UI_MODE_NIGHT_NO
            THEME_SYSTEM -> null
            else -> Configuration.UI_MODE_NIGHT_YES
        }
        if (night != null) {
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            changed = true
        }
        super.attachBaseContext(if (changed) newBase.createConfigurationContext(config) else newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()
        setUpInsets()
        setUpBackHandling()

        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        camera = FlirOneCamera(usbManager, this)

        tempUnit = TempUnit.current(prefs, phoneLocale())
        renderer.palette = prefs.getString(PREF_PALETTE, null)
            ?.let { saved -> Palette.entries.firstOrNull { it.name == saved } }
            ?: Palette.IRON
        mirrored = prefs.getBoolean(PREF_MIRRORED, true)
        rotation = prefs.getInt(PREF_ROTATION, ViewTransform.DEFAULT_ROTATION)
        // Defaults are laid out as the viewer sees them, so the meter has to know
        // which way the picture is turned before it places any.
        spotMeter.rotation = rotation
        spotMeter.mirrored = mirrored
        spotMeter.setCount(prefs.getInt(PREF_SPOTS, 1))

        calibration = CalibrationScreen(this, prefs, { planck }, ::applyCorrection, ::applyConstants)
        calibration.savedConstants()?.let { planck = it.applyTo(planck) }
        planck = planck.copy(correction = calibration.savedCorrection())
        calibration.refreshAll()

        setUpLiveScreen()
        setUpNavigation()
        setUpEmissivity()
        setUpRange()
        setUpOverlayControls()
        buildPaletteOptions()
        buildPaletteStrip()
        buildRotationOptions()
        buildThemeOptions()
        buildTempUnitOptions()
        applyTempUnit()
        ModeState.read(flag(PREF_AREAS_ON), prefs.getInt(PREF_AREAS, 0), 0, DEFAULT_AREAS).let {
            areasOn = it.on
            areasChoice = it.choice
        }
        findViewById<View>(R.id.rowAreas).setOnClickListener {
            areasOn = !areasOn
            prefs.edit().putBoolean(PREF_AREAS_ON, areasOn).putInt(PREF_AREAS, areasChoice).apply()
            buildAreaOptions()
        }
        buildAreaOptions()
        buildPresetRows()
        buildMaterialRows()
        setUpReflected()
        metalSwatch.background = metalSwatchDrawable()

        updateBlendTool()
        updateMirrorTool()
        updateSpotCount()
        refreshTopBar()
        refreshLegend()
        refreshSummaries()
        refreshStats()

        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbReceiver, filter)
        }

        onLog("Kelvinscope - live view")
        findFlirDevice()?.let { requestPermissionOrStart(it) }
            ?: onLog(
                "Camera not attached. Plug in the FLIR One and re-open the app, or it " +
                        "should auto-launch via the USB_DEVICE_ATTACHED intent filter."
            )

        // Back where the theme was changed from, not dropped on the live view.
        if (savedInstanceState?.getBoolean(STATE_IN_SETTINGS) == true) go(Screen.SETTINGS)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_IN_SETTINGS, screen == Screen.SETTINGS)
    }

    private fun bindViews() {
        root = findViewById(R.id.root)

        screenLive = findViewById(R.id.screenLive)
        topBar = findViewById(R.id.topBar)
        stateStamp = findViewById(R.id.stateStamp)
        geometryView = findViewById(R.id.geometryView)
        thermalView = findViewById(R.id.thermalView)
        emptyHint = findViewById(R.id.emptyHint)
        dragHint = findViewById(R.id.dragHint)
        dragHint.setOnClickListener { dragHint.visibility = View.GONE }
        // In the no-access case the hint is also the way to ask again.
        emptyHint.setOnClickListener { findFlirDevice()?.let { requestPermissionOrStart(it) } }
        flashView = findViewById(R.id.flashView)
        mixRow = findViewById(R.id.mixRow)
        mixLabel = findViewById(R.id.mixLabel)
        mixSeek = findViewById(R.id.mixSeek)
        alignRow = findViewById(R.id.alignRow)
        alignLabel = findViewById(R.id.alignLabel)
        alignSeek = findViewById(R.id.alignSeek)
        scaleBar = findViewById(R.id.scaleBar)
        rangeLowValue = findViewById(R.id.rangeLowValue)
        rangeHighValue = findViewById(R.id.rangeHighValue)
        lockButton = findViewById(R.id.lockButton)
        emissivityChip = findViewById(R.id.emissivityChip)
        bottomBar = findViewById(R.id.bottomBar)
        blendTool = findViewById(R.id.blendTool)
        blendIcon = findViewById(R.id.blendIcon)
        blendLabel = findViewById(R.id.blendLabel)
        mirrorTool = findViewById(R.id.mirrorTool)
        mirrorIcon = findViewById(R.id.mirrorIcon)
        mirrorLabel = findViewById(R.id.mirrorLabel)
        spotMinusButton = findViewById(R.id.spotMinusButton)
        spotPlusButton = findViewById(R.id.spotPlusButton)
        spotCountValue = findViewById(R.id.spotCountValue)

        screenSettings = findViewById(R.id.screenSettings)
        settingsHeader = findViewById(R.id.settingsHeader)
        paletteOptions = findViewById(R.id.paletteOptions)
        rotationOptions = findViewById(R.id.rotationOptions)
        emissivitySummary = findViewById(R.id.emissivitySummary)
        extremesSummary = findViewById(R.id.extremesSummary)
        deltaSummary = findViewById(R.id.deltaSummary)
        lineSummary = findViewById(R.id.lineSummary)
        spotLogSummary = findViewById(R.id.spotLogSummary)
        timelapseSummary = findViewById(R.id.timelapseSummary)
        timelapseOptions = findViewById(R.id.timelapseOptions)
        isothermSummary = findViewById(R.id.isothermSummary)
        isothermModes = findViewById(R.id.isothermModes)
        isothermSeek2 = findViewById(R.id.isothermSeek2)
        isothermShow = findViewById(R.id.isothermShow)
        alarmSummary = findViewById(R.id.alarmSummary)
        alarmModes = findViewById(R.id.alarmModes)
        alarmSeek = findViewById(R.id.alarmSeek)
        moistureSummary = findViewById(R.id.moistureSummary)
        moistureModes = findViewById(R.id.moistureModes)
        moistureInputs = findViewById(R.id.moistureInputs)
        moistureAirLabel = findViewById(R.id.moistureAirLabel)
        moistureRhLabel = findViewById(R.id.moistureRhLabel)
        insulationSummary = findViewById(R.id.insulationSummary)
        insulationModes = findViewById(R.id.insulationModes)
        insulationOutsideLabel = findViewById(R.id.insulationOutsideLabel)
        insulationOutsideSeek = findViewById(R.id.insulationOutsideSeek)
        insulationAirLabel = findViewById(R.id.insulationAirLabel)
        insulationAirSeek = findViewById(R.id.insulationAirSeek)
        themeOptions = findViewById(R.id.themeOptions)
        tempUnitOptions = findViewById(R.id.tempUnitOptions)
        paletteStrip = findViewById(R.id.paletteStrip)
        areaOptions = findViewById(R.id.areaOptions)
        fovSummary = findViewById(R.id.fovSummary)
        logSummary = findViewById(R.id.logSummary)

        screenLanguage = findViewById(R.id.screenLanguage)
        languageRows = findViewById(R.id.languageRows)
        languageSummary = findViewById(R.id.languageSummary)
        screenEmissivity = findViewById(R.id.screenEmissivity)
        emissivityHeader = findViewById(R.id.emissivityHeader)
        emissivityBig = findViewById(R.id.emissivityBig)
        emissivitySurface = findViewById(R.id.emissivitySurface)
        emissivitySeek = findViewById(R.id.emissivitySeek)
        emissivityMarks = findViewById(R.id.emissivityMarks)
        presetRows = findViewById(R.id.presetRows)
        materialRows = findViewById(R.id.materialRows)
        reflectedValue = findViewById(R.id.reflectedValue)
        reflectedSeek = findViewById(R.id.reflectedSeek)
        metalSwatch = findViewById(R.id.metalSwatch)

        screenFov = findViewById(R.id.screenFov)
        fovHeader = findViewById(R.id.fovHeader)
        splitPreview = findViewById(R.id.splitPreview)
        thumbThermal = findViewById(R.id.thumbThermal)
        thumbVisible = findViewById(R.id.thumbVisible)
        cropRect = findViewById(R.id.cropRect)
        fovValue = findViewById(R.id.fovValue)
        fovSeek = findViewById(R.id.fovSeek)
        fovAlignLabel = findViewById(R.id.fovAlignLabel)
        fovShiftLabel = findViewById(R.id.fovShiftLabel)
        fovShiftSeek = findViewById(R.id.fovShiftSeek)
        fovAlignSeek = findViewById(R.id.fovAlignSeek)
        fovResThermal = findViewById(R.id.fovResThermal)
        fovResVisible = findViewById(R.id.fovResVisible)

        screenCalibration = findViewById(R.id.screenCalibration)
        calibrationSummary = findViewById(R.id.calibrationSummary)
        calibrationHeader = findViewById(R.id.calibrationHeader)
        screenLog = findViewById(R.id.screenLog)
        logHeader = findViewById(R.id.logHeader)
        logScroll = findViewById(R.id.logScroll)
        logView = findViewById(R.id.logView)
        statFrameValue = findViewById(R.id.statFrameValue)
        statLeptonValue = findViewById(R.id.statLeptonValue)
        statStreamValue = findViewById(R.id.statStreamValue)
        statFfcValue = findViewById(R.id.statFfcValue)
        statResyncValue = findViewById(R.id.statResyncValue)
        statSceneValue = findViewById(R.id.statSceneValue)

        sheetLayer = findViewById(R.id.sheetLayer)
        sheetRange = findViewById(R.id.sheetRange)
        sheetTitle = findViewById(R.id.sheetTitle)
        sheetValue = findViewById(R.id.sheetValue)
        sheetStamp = findViewById(R.id.sheetStamp)
        sheetHint = findViewById(R.id.sheetHint)
        sheetSeek = findViewById(R.id.sheetSeek)
        sheetOther = findViewById(R.id.sheetOther)
        noteLayer = findViewById(R.id.noteLayer)
        noteSheet = findViewById(R.id.noteSheet)
        noteText = findViewById(R.id.noteText)
    }

    // --- window edges -------------------------------------------------------------

    /**
     * Pushes the system bars' own space into the views that sit against them.
     *
     * The window is edge-to-edge, which is not optional from targetSdk 35 on. Before
     * this, the status line at the top of the screen was underneath the clock and
     * simply could not be read, and the button row at the bottom ran into the
     * home-gesture strip. Measured insets rather than the 32 dp the design was drawn
     * against: that figure is this phone's, and the next phone's will differ.
     */
    private fun setUpInsets() {
        root.setOnApplyWindowInsetsListener { _, insets ->
            var top: Int
            var bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                top = bars.top
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            if (windowTurn == 180) {
                val physicalTop = top
                top = bottom
                bottom = physicalTop
            }
            for (header in listOf(
                topBar, settingsHeader, emissivityHeader, fovHeader, calibrationHeader, logHeader,
            )) {
                header.setPadding(header.paddingLeft, top, header.paddingRight, header.paddingBottom)
            }
            bottomBar.setPadding(
                bottomBar.paddingLeft, bottomBar.paddingTop, bottomBar.paddingRight, bottom,
            )
            // The scrolling screens end above the gesture strip rather than under it.
            for (view in listOf(
                screenSettings, screenEmissivity, screenFov, screenCalibration, screenLog,
            )) {
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bottom)
            }
            (sheetRange.layoutParams as FrameLayout.LayoutParams).let {
                it.bottomMargin = dp(SHEET_LIFT_DP) + bottom
                sheetRange.layoutParams = it
            }
            (noteSheet.layoutParams as FrameLayout.LayoutParams).let {
                it.topMargin = dp(NOTE_TOP_DP) + top
                noteSheet.layoutParams = it
            }
            insets
        }
        // Status bar glyphs follow the theme: light on the dark one, dark on the
        // cream one. The night bit here is the one attachBaseContext chose, not
        // necessarily the system's.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val lightBackground = (resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_NO
            window.insetsController?.setSystemBarsAppearance(
                if (lightBackground) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
            )
        }
    }

    // --- navigation ---------------------------------------------------------------

    private fun setUpNavigation() {
        findViewById<View>(R.id.settingsButton).setOnClickListener { go(Screen.SETTINGS) }
        findViewById<View>(R.id.settingsBack).setOnClickListener { handleBack() }
        findViewById<View>(R.id.emissivityBack).setOnClickListener { handleBack() }
        findViewById<View>(R.id.fovBack).setOnClickListener { handleBack() }
        findViewById<View>(R.id.calibrationBack).setOnClickListener { handleBack() }
        findViewById<View>(R.id.logBack).setOnClickListener { handleBack() }
        findViewById<View>(R.id.languageBack).setOnClickListener { handleBack() }
        findViewById<View>(R.id.rowLanguage).setOnClickListener { go(Screen.LANGUAGE) }
        findViewById<View>(R.id.rowEmissivity).setOnClickListener { go(Screen.EMISSIVITY) }
        showExtremes = prefs.getBoolean(PREF_EXTREMES, false)
        refreshExtremesSummary()
        val savedIsotherm = if (prefs.contains(PREF_ISOTHERM)) prefs.getInt(PREF_ISOTHERM, 0) else null
        ModeState.read<Int>(flag(PREF_ISOTHERM_ON), savedIsotherm, null, DEFAULT_ISOTHERM_C).let {
            isothermOn = it.on
            isothermAt = it.choice
        }
        findViewById<SeekBar>(R.id.isothermSeek).apply {
            progress = isothermAt - ISOTHERM_FROM_C
            steppable(this, seekListener({ p ->
                isothermAt = ISOTHERM_FROM_C + p
                applyIsotherm()
            }, { prefs.edit().putInt(PREF_ISOTHERM, isothermAt).apply() }))
        }
        findViewById<View>(R.id.rowIsotherm).setOnClickListener {
            isothermOn = !isothermOn
            prefs.edit().putBoolean(PREF_ISOTHERM_ON, isothermOn).putInt(PREF_ISOTHERM, isothermAt).apply()
            applyIsotherm()
        }
        isothermMode = prefs.getString(PREF_ISOTHERM_MODE, null)
            ?.let { saved -> IsothermMode.entries.firstOrNull { it.name == saved } } ?: IsothermMode.ABOVE
        isothermC2 = prefs.getInt(PREF_ISOTHERM_2, 60)
        isothermSeek2.progress = isothermC2 - ISOTHERM_FROM_C
        steppable(isothermSeek2, seekListener({ p ->
            isothermC2 = ISOTHERM_FROM_C + p
            applyIsotherm()
        }, { prefs.edit().putInt(PREF_ISOTHERM_2, isothermC2).apply() }))
        renderer.fusion = prefs.getBoolean(PREF_FUSION, false)
        buildIsothermModes()
        applyIsotherm()
        val savedAlarm = prefs.getString(PREF_ALARM_MODE, null)
            ?.let { saved -> TemperatureAlarm.Mode.entries.firstOrNull { it.name == saved } }
        ModeState.read(flag(PREF_ALARM_ON), savedAlarm, TemperatureAlarm.Mode.OFF, TemperatureAlarm.Mode.MAX_ABOVE).let {
            alarmOn = it.on
            alarmChoice = it.choice
        }
        alarm.mode = if (alarmOn) alarmChoice else TemperatureAlarm.Mode.OFF
        findViewById<View>(R.id.rowAlarm).setOnClickListener {
            alarmOn = !alarmOn
            alarm.mode = if (alarmOn) alarmChoice else TemperatureAlarm.Mode.OFF
            prefs.edit().putBoolean(PREF_ALARM_ON, alarmOn).putString(PREF_ALARM_MODE, alarmChoice.name).apply()
            buildAlarmModes()
            refreshTopBar()
        }
        alarm.limitC = prefs.getInt(PREF_ALARM_C, 60).toDouble()
        alarmSeek.progress = alarm.limitC.toInt() - ISOTHERM_FROM_C
        steppable(alarmSeek, seekListener({ p ->
            alarm.limitC = (ISOTHERM_FROM_C + p).toDouble()
            refreshAlarmSummary()
        }, { prefs.edit().putInt(PREF_ALARM_C, alarm.limitC.toInt()).apply() }))
        buildAlarmModes()
        setUpMoisture()
        refreshSpotLogSummary()
        findViewById<View>(R.id.rowSpotLog).setOnClickListener { toggleSpotLog() }
        timelapseInterval = prefs.getLong(PREF_TIMELAPSE_INTERVAL, DEFAULT_TIMELAPSE_MS)
        findViewById<View>(R.id.rowTimelapse).setOnClickListener { toggleTimelapse() }
        buildTimelapseOptions()
        findViewById<View>(R.id.rowOpenSnapshot).setOnClickListener { pickCounts() }
        findViewById<View>(R.id.rowExportCsv).setOnClickListener { pickCounts(REQUEST_CSV) }
        showLine = prefs.getBoolean(PREF_LINE, false)
        refreshLineSummary()
        findViewById<View>(R.id.rowLine).setOnClickListener {
            showLine = !showLine
            prefs.edit().putBoolean(PREF_LINE, showLine).apply()
            refreshLineSummary()
        }
        showDelta = prefs.getBoolean(PREF_DELTA, false)
        refreshDeltaSummary()
        askNote = prefs.getBoolean(PREF_ASK_NOTE, true)
        findViewById<Switch>(R.id.askNoteSwitch).isChecked = askNote
        findViewById<View>(R.id.rowAskNote).setOnClickListener {
            askNote = !askNote
            prefs.edit().putBoolean(PREF_ASK_NOTE, askNote).apply()
            findViewById<Switch>(R.id.askNoteSwitch).isChecked = askNote
        }
        placeOn = prefs.getBoolean(PREF_PLACE, false)
        findViewById<Switch>(R.id.placeSwitch).isChecked = placeOn
        findViewById<View>(R.id.rowPlace).setOnClickListener { togglePlace() }
        findViewById<View>(R.id.rowDelta).setOnClickListener {
            showDelta = !showDelta
            prefs.edit().putBoolean(PREF_DELTA, showDelta).apply()
            refreshDeltaSummary()
        }
        findViewById<View>(R.id.rowExtremes).setOnClickListener {
            showExtremes = !showExtremes
            prefs.edit().putBoolean(PREF_EXTREMES, showExtremes).apply()
            refreshExtremesSummary()
        }
        findViewById<View>(R.id.rowFov).setOnClickListener { go(Screen.FOV) }
        findViewById<View>(R.id.rowCalibration).setOnClickListener { go(Screen.CALIBRATION) }
        findViewById<View>(R.id.rowLog).setOnClickListener { go(Screen.LOG) }
        // Straight from the picture to the one setting that changes what it measures.
        emissivityChip.setOnClickListener { go(Screen.EMISSIVITY) }
    }

    private fun go(target: Screen) {
        if (target == screen) return
        backStack.addLast(screen)
        show(target)
    }

    private fun show(target: Screen) {
        closeSheet()
        for ((key, view) in screenViews) {
            view.visibility = if (key == target) View.VISIBLE else View.GONE
        }
        screen = target
        if (target == Screen.LIVE) maybeHintDrag()
        when (target) {
            Screen.SETTINGS -> refreshSummaries()
            Screen.EMISSIVITY -> refreshEmissivityScreen()
            Screen.FOV -> refreshFovScreen()
            Screen.LOG -> refreshStats()
            Screen.CALIBRATION -> calibration.refreshAll()
            Screen.LANGUAGE -> buildLanguageRows()
            else -> Unit
        }
    }

    /** True when the press was consumed here rather than leaving the app. */
    private fun handleBack(): Boolean {
        if (noteLayer.visibility == View.VISIBLE) {
            finishSnapshot(null)
            return true
        }
        if (sheetLayer.visibility == View.VISIBLE) {
            closeSheet()
            return true
        }
        if (screen == Screen.LIVE && review != null) {
            endReview()
            return true
        }
        val previous = backStack.removeLastOrNull() ?: return false
        show(previous)
        return true
    }

    private fun setUpBackHandling() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { if (!handleBack()) finish() }
        }
    }

    /**
     * Pre-33 path; from 33 on the dispatcher callback above is what runs.
     *
     * Lint's GestureBackNavigation flags this override as if back gestures depended
     * on it. They do not: the manifest opts in to OnBackInvokedCallback and the
     * callback is registered on every version that has predictive back. Lint's
     * suggested fix, AndroidX's OnBackPressedDispatcher, would pull in a dependency
     * to do what the platform callback already does.
     */
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Superseded by OnBackInvokedCallback on API 33+, still needed below it")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!handleBack()) super.onBackPressed()
    }

    // --- live screen --------------------------------------------------------------

    private fun setUpLiveScreen() {
        findViewById<View>(R.id.shutterButton).setOnClickListener { saveSnapshot() }
        blendTool.setOnClickListener { toggleOverlay() }
        mirrorTool.setOnClickListener { toggleMirror() }
        spotMinusButton.setOnClickListener { if (spotMeter.remove()) updateSpotCount() }
        spotPlusButton.setOnClickListener { if (spotMeter.add()) updateSpotCount() }
        thermalView.onSpotMoved = { index, u, v -> spotMeter.move(index, u, v) }
        thermalView.onLineMoved = { which, u, v -> lineProfile.moveEnd(which, u, v) }
        thermalView.onAreaMoved = { index, du, dv -> measureAreas.move(index, du, dv) }
        thermalView.onAreaResized = { index, u, v -> measureAreas.resize(index, u, v) }
        findViewById<View>(R.id.rangeLowButton).setOnClickListener { openSheet(SheetTarget.LOW) }
        findViewById<View>(R.id.rangeHighButton).setOnClickListener { openSheet(SheetTarget.HIGH) }
        lockButton.setOnClickListener { toggleLock() }
    }

    private fun refreshTopBar() {
        val info = geometry
        val state: Int
        val stamp: Int
        val colour: Int
        when {
            alarm.active && review == null -> {
                state = R.string.state_alarm
                stamp = R.drawable.bg_stamp_done
                colour = R.color.ff_accent
            }
            review != null -> {
                state = R.string.state_review
                stamp = R.drawable.bg_stamp_done
                colour = R.color.ff_accent
            }
            calibrating -> {
                state = R.string.state_calibrating
                stamp = R.drawable.bg_stamp_done
                colour = R.color.ff_accent
            }
            !camera.isRunning() -> {
                state = when (emptyDiagnosis()) {
                    EmptyDiagnosis.NO_PERMISSION -> R.string.state_no_access
                    EmptyDiagnosis.STOPPED -> R.string.state_stopped
                    EmptyDiagnosis.WAITING -> R.string.state_waiting
                    else -> R.string.state_no_camera
                }
                stamp = R.drawable.bg_stamp_quiet
                colour = R.color.ff_muted
            }
            info == null -> {
                state = R.string.state_waiting
                stamp = R.drawable.bg_stamp_quiet
                colour = R.color.ff_muted
            }
            else -> {
                state = R.string.state_live
                stamp = R.drawable.bg_stamp_wip
                colour = R.color.ff_accent2
            }
        }
        stateStamp.setText(state)
        refreshEmptyHint()
        // Nothing to save and no window to pin without a live picture: before the
        // first frame, and once the camera is unplugged or stops.
        val hasFrame = review != null || (sawFrame && camera.isRunning())
        setEnabled(findViewById(R.id.shutterButton), hasFrame)
        setEnabled(lockButton, hasFrame)
        stateStamp.setBackgroundResource(stamp)
        stateStamp.setTextColor(getColor(colour))

        geometryView.text = when {
            info == null -> getString(R.string.geometry_unknown)
            info.versionLepton != null ->
                getString(R.string.geometry, info.width, info.height, info.versionLepton)
            else -> getString(R.string.geometry_short, info.width, info.height)
        }
    }

    /** The two figures beside the scale, and the scale itself. */
    private fun refreshLegend() {
        // Always, not only when there is a window: the value is what the readings mean,
        // and an empty chip is worse than one that says what it is set to.
        emissivityChip.text = getString(R.string.emissivity_chip, dec(planck.emissivity, 2))
        val window = currentWindow()
        if (window == null) {
            rangeLowValue.text = getString(R.string.stat_none)
            rangeHighValue.text = getString(R.string.stat_none)
            scaleBar.show(renderer.palette, 0f, 0f, planck, tempUnit)
            return
        }
        scaleBar.show(renderer.palette, window.lo, window.hi, planck, tempUnit)
        if (rangeFixed) {
            rangeLowValue.text = getString(R.string.degrees_short, tempUnit.whole(rangeLowC).toString())
            rangeHighValue.text = getString(R.string.degrees_short, tempUnit.whole(rangeHighC).toString())
        } else {
            val lo = planck.rawToCelsius(window.lo.roundToInt())
            val hi = planck.rawToCelsius(window.hi.roundToInt())
            rangeLowValue.text = getString(R.string.degrees_short, dec(tempUnit.of(lo)))
            rangeHighValue.text = getString(R.string.degrees_short, dec(tempUnit.of(hi)))
        }
    }

    /**
     * The contrast window as counts: what the user pinned, or what auto-gain is
     * currently showing. Null until the first frame has set the automatic bounds.
     */
    private fun currentWindow(): ContrastRange? {
        if (rangeFixed) {
            val lo = planck.celsiusToRaw(rangeLowC.toDouble())
            val hi = planck.celsiusToRaw(rangeHighC.toDouble())
            if (!lo.isNaN() && !hi.isNaN()) return ContrastRange(lo.toFloat(), hi.toFloat())
        }
        return renderer.autoRange
    }

    /**
     * The button only turns the overlay on and off; how much of the visible layer goes
     * in is the slider's business. Cycling through fixed shares on the button, as 0.1.x
     * did, stopped making sense once the share could be anything: after a drag nobody
     * could tell where the next tap would land.
     */
    private fun toggleOverlay() {
        blend = if (blend.isThermal) Blend.of(mixPercent) else Blend.THERMAL
        updateBlendTool()
    }

    private fun updateBlendTool() {
        val on = !blend.isThermal
        blendLabel.text = when {
            !on -> getString(R.string.blend_thermal)
            blend.isVisibleOnly -> getString(R.string.blend_visible)
            else -> getString(R.string.blend_mix, blend.visiblePercent)
        }
        mixLabel.text = getString(R.string.mix_label, mixPercent)
        tintTool(blendTool, blendIcon, blendLabel, on)
        val rows = if (on) View.VISIBLE else View.GONE
        mixRow.visibility = rows
        alignRow.visibility = rows
    }

    private fun toggleMirror() {
        mirrored = !mirrored
        spotMeter.mirrored = mirrored
        prefs.edit().putBoolean(PREF_MIRRORED, mirrored).apply()
        updateMirrorTool()
    }

    private fun updateMirrorTool() = tintTool(mirrorTool, mirrorIcon, mirrorLabel, mirrored)

    /** A tool that is doing something says so in the accent colour, frame included. */
    private fun tintTool(tool: View, icon: ImageView, label: TextView, on: Boolean) {
        tool.setBackgroundResource(if (on) R.drawable.bg_tool_on else R.drawable.bg_tool)
        val colour = getColor(if (on) R.color.ff_accent2 else R.color.ff_text)
        icon.imageTintList = ColorStateList.valueOf(colour)
        label.setTextColor(getColor(if (on) R.color.ff_accent2 else R.color.ff_muted))
    }

    /**
     * The first time a spot, an area or the line is on a live picture, says once
     * that it can be dragged. Nothing on screen shows that they move: the settings
     * used to say so in a sentence nobody reads on the way to the camera.
     */
    private fun maybeHintDrag() {
        if (screen != Screen.LIVE || !sawFrame || review != null) return
        if (emptyHint.visibility == View.VISIBLE) return
        val (key, text) = when {
            spotMeter.count > 0 && !prefs.getBoolean(PREF_HINT_SPOT, false) -> PREF_HINT_SPOT to R.string.hint_drag_spot
            measureAreas.count > 0 && !prefs.getBoolean(PREF_HINT_AREA, false) -> PREF_HINT_AREA to R.string.hint_drag_area
            showLine && !prefs.getBoolean(PREF_HINT_LINE, false) -> PREF_HINT_LINE to R.string.hint_drag_line
            else -> return
        }
        prefs.edit().putBoolean(key, true).apply()
        dragHint.setText(text)
        dragHint.visibility = View.VISIBLE
        dragHint.removeCallbacks(hideDragHint)
        dragHint.postDelayed(hideDragHint, DRAG_HINT_MS)
    }

    private val hideDragHint = Runnable { dragHint.visibility = View.GONE }

    private fun updateSpotCount() {
        prefs.edit().putInt(PREF_SPOTS, spotMeter.count).apply()
        if (::dragHint.isInitialized) maybeHintDrag()
        spotCountValue.text = spotMeter.count.toString()
        setEnabled(spotMinusButton, spotMeter.count > 0)
        setEnabled(spotPlusButton, spotMeter.count < 9)
    }

    private fun setEnabled(button: View, enabled: Boolean) {
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.4f
    }

    // --- the scale: automatic, or pinned to a temperature window -------------------

    private fun setUpRange() {
        rangeFixed = prefs.getBoolean(PREF_RANGE_FIXED, false)
        rangeLowC = prefs.getInt(PREF_RANGE_LOW, DEFAULT_RANGE_LOW_C)
        rangeHighC = prefs.getInt(PREF_RANGE_HIGH, DEFAULT_RANGE_HIGH_C)
        clampRange()
        applyRange()
        updateLockButton()

        findViewById<View>(R.id.sheetScrim).setOnClickListener { closeSheet() }
        findViewById<View>(R.id.sheetDone).setOnClickListener { closeSheet() }
        findViewById<View>(R.id.noteSave).setOnClickListener { finishSnapshot(typedNote()) }
        findViewById<View>(R.id.noteSkip).setOnClickListener { finishSnapshot(null) }
        // Tapping beside the sheet is a way of saying "no note", not of losing the shot.
        findViewById<View>(R.id.noteScrim).setOnClickListener { finishSnapshot(null) }
        noteText.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) {
                finishSnapshot(typedNote())
                true
            } else {
                false
            }
        }
        steppable(sheetSeek, object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                // Moving an end is what pins the scale: the user has just said which
                // temperature a colour should mean, and auto-gain would overrule them
                // on the next frame.
                rangeFixed = true
                val value = progress + RANGE_MIN_C
                if (sheetTarget == SheetTarget.HIGH) {
                    rangeHighC = value
                    // Push rather than block: a slider that stops dead under the finger
                    // reads as broken.
                    if (rangeHighC - rangeLowC < MIN_SPAN_C) rangeLowC = rangeHighC - MIN_SPAN_C
                } else {
                    rangeLowC = value
                    if (rangeHighC - rangeLowC < MIN_SPAN_C) rangeHighC = rangeLowC + MIN_SPAN_C
                }
                clampRange()
                applyRange()
                updateLockButton()
                updateSheet()
                refreshLegend()
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) = saveRange()
        })
    }

    /**
     * Opens the sheet on one end of the scale.
     *
     * While the scale is automatic, the window is first seeded from whatever auto-gain
     * is showing, widened to whole degrees - but not yet pinned. Dropping the user into
     * a window left over from a previous scene would blank the picture to one flat
     * colour at the exact moment they asked for control over it.
     */
    private fun openSheet(target: SheetTarget) {
        if (!rangeFixed) seedRange()
        sheetTarget = target
        sheetLayer.visibility = View.VISIBLE
        updateSheet()
    }

    private fun closeSheet() {
        sheetTarget = null
        sheetLayer.visibility = View.GONE
    }

    private fun updateSheet() {
        val high = sheetTarget == SheetTarget.HIGH
        val value = if (high) rangeHighC else rangeLowC
        sheetTitle.setText(if (high) R.string.sheet_high else R.string.sheet_low)
        // The unit against the figure: at this size a space reads as a gap. The small
        // figures under the slider are written the same way, so the sheet agrees with
        // itself, and below zero with a real minus.
        fun degrees(celsius: Int): String {
            val whole = tempUnit.whole(celsius)
            return (if (whole < 0) "−" else "") + abs(whole) + tempUnit.symbol
        }
        sheetValue.text = getString(R.string.sheet_celsius, degrees(value))
        findViewById<TextView>(R.id.sheetMin).text = degrees(RANGE_MIN_C)
        findViewById<TextView>(R.id.sheetMax).text = degrees(RANGE_MAX_C)
        sheetSeek.progress = value - RANGE_MIN_C
        sheetOther.text = if (high) {
            getString(R.string.sheet_other_low, degrees(rangeLowC))
        } else {
            getString(R.string.sheet_other_high, degrees(rangeHighC))
        }
        sheetStamp.visibility = if (rangeFixed) View.VISIBLE else View.GONE
        sheetHint.visibility = if (rangeFixed) View.GONE else View.VISIBLE
    }

    private fun toggleLock() {
        rangeFixed = !rangeFixed
        if (rangeFixed) seedRange() else closeSheet()
        saveRange()
        applyRange()
        updateLockButton()
        refreshLegend()
        if (sheetLayer.visibility == View.VISIBLE) updateSheet()
    }

    private fun updateLockButton() {
        lockButton.setImageResource(
            if (rangeFixed) R.drawable.ic_lock_closed else R.drawable.ic_lock_open
        )
        lockButton.setBackgroundResource(
            if (rangeFixed) R.drawable.bg_lock_on else R.drawable.bg_tool
        )
        lockButton.imageTintList = ColorStateList.valueOf(
            getColor(if (rangeFixed) R.color.ff_accent else R.color.ff_muted)
        )
        lockButton.contentDescription = getString(
            if (rangeFixed) R.string.lock_locked_description else R.string.lock_auto_description
        )
    }

    /** Takes the window auto-gain is showing, rounded outwards to whole degrees. */
    private fun seedRange() {
        val auto = renderer.autoRange ?: return
        val lo = planck.rawToCelsius(auto.lo.roundToInt())
        val hi = planck.rawToCelsius(auto.hi.roundToInt())
        if (lo.isNaN() || hi.isNaN()) return
        rangeLowC = floor(lo).toInt()
        rangeHighC = ceil(hi).toInt()
        clampRange()
    }

    /** Keeps the window inside the slider's reach and at least [MIN_SPAN_C] wide. */
    private fun clampRange() {
        rangeLowC = rangeLowC.coerceIn(RANGE_MIN_C, RANGE_MAX_C - MIN_SPAN_C)
        rangeHighC = rangeHighC.coerceIn(rangeLowC + MIN_SPAN_C, RANGE_MAX_C)
    }

    private fun saveRange() {
        prefs.edit()
            .putBoolean(PREF_RANGE_FIXED, rangeFixed)
            .putInt(PREF_RANGE_LOW, rangeLowC)
            .putInt(PREF_RANGE_HIGH, rangeHighC)
            .apply()
    }

    /** Pushes the window down to the renderer as counts. */
    private fun applyRange() {
        val lo = planck.celsiusToRaw(rangeLowC.toDouble())
        val hi = planck.celsiusToRaw(rangeHighC.toDouble())
        // Falling back to auto-gain on a window the equation cannot express beats
        // rendering against NaN, which would paint the whole frame one colour with
        // nothing on screen to say why.
        renderer.fixedRange =
            if (rangeFixed && !lo.isNaN() && !hi.isNaN()) {
                ContrastRange(lo.toFloat(), hi.toFloat())
            } else {
                null
            }
        if (::isothermSummary.isInitialized) applyIsotherm()
        if (::moistureSummary.isInitialized) applyMoisture()
    }

    // --- emissivity ---------------------------------------------------------------

    /**
     * Wires up the emissivity slider and restores the last value used.
     *
     * It is remembered across launches deliberately: someone measuring the same
     * thing repeatedly should not silently fall back to 0.95 every time they reopen
     * the app, which would quietly change their readings between sessions.
     */
    private fun setUpEmissivity() {
        emissivitySeek.min = (Planck.MIN_EMISSIVITY * 100).roundToInt()
        val saved = prefs.getFloat(PREF_EMISSIVITY, planck.emissivity.toFloat()).toDouble()
        applyEmissivity(saved)
        emissivitySeek.progress = (saved * 100).roundToInt()
        steppable(emissivitySeek, object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                applyEmissivity(progress / 100.0)
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            /** Written only when the finger lifts - not on every pixel of the drag. */
            override fun onStopTrackingTouch(bar: SeekBar) {
                prefs.edit().putFloat(PREF_EMISSIVITY, planck.emissivity.toFloat()).apply()
            }
        })
    }

    private fun applyEmissivity(value: Double) {
        val clamped = value.coerceIn(Planck.MIN_EMISSIVITY, Planck.MAX_EMISSIVITY)
        planck = planck.copy(emissivity = clamped)
        // A fixed window is stored in degrees, and emissivity just moved which counts
        // those degrees correspond to. Without this the picture would keep the old
        // window while the numbers beside it moved.
        applyRange()
        refreshLegend()
        refreshEmissivityScreen()
        refreshSummaries()
    }

    /** New constants move what every count means in degrees, as a correction does. */
    private fun applyConstants(constants: CameraConstants) {
        planck = constants.applyTo(planck)
        applyRange()
        refreshLegend()
        refreshSummaries()
    }

    @Deprecated("Activity has no result API of its own; this is still the way for it")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_COUNTS || requestCode == REQUEST_CSV) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                if (requestCode == REQUEST_COUNTS) openCounts(uri) else exportCsv(uri)
            }
            return
        }
        if (!calibration.onActivityResult(requestCode, resultCode, data)) {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    // --- place of a snapshot -----------------------------------------------------

    /**
     * Turning the place on asks for the permission, if it is not there yet; turning
     * it off just stops. The switch shows on at once and goes back off if the answer
     * is no.
     */
    private fun togglePlace() {
        if (placeOn) {
            setPlace(false)
            return
        }
        if (placeFinder.granted()) {
            setPlace(true)
            return
        }
        findViewById<Switch>(R.id.placeSwitch).isChecked = true
        // Both, as Android 12 and later require: the dialog then offers "precise" and
        // "approximate", and the answer decides.
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            REQUEST_PLACE,
        )
    }

    private fun setPlace(on: Boolean) {
        placeOn = on
        prefs.edit().putBoolean(PREF_PLACE, on).apply()
        findViewById<Switch>(R.id.placeSwitch).isChecked = on
        if (on) placeFinder.refresh() else placeFinder.stop()
    }

    /**
     * Only a precise location turns the place on. An approximate one is snapped to a
     * grid of a kilometre or more, and written with four decimals it would claim a
     * house it cannot tell apart from the next street.
     */
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode != REQUEST_PLACE) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
            return
        }
        val fine = permissions.indexOf(Manifest.permission.ACCESS_FINE_LOCATION)
        val granted = fine >= 0 && grantResults.getOrNull(fine) == PackageManager.PERMISSION_GRANTED
        setPlace(granted)
        if (!granted) toast(getString(R.string.place_denied))
    }

    // --- reviewing a saved snapshot ------------------------------------------------

    private fun pickCounts(request: Int = REQUEST_COUNTS) {
        // Any type: phones disagree on what to call a .pgm, and a filter on it would
        // hide the very files this is for.
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        @Suppress("DEPRECATION")
        startActivityForResult(intent, request)
    }

    private fun openCounts(uri: android.net.Uri) {
        thread(name = "flir-open") {
            val outcome = runCatching {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw java.io.IOException("empty")
                val decoded = RawCounts.decode(bytes)
                val saved = RawCounts.planckOf(decoded.meta)
                    ?: throw IllegalArgumentException("no conversion in the file")
                decoded to saved
            }
            runOnUiThread {
                outcome.fold(
                    onSuccess = { (decoded, saved) -> startReview(decoded, saved) },
                    onFailure = { e ->
                        toast(getString(R.string.review_failed, e.message ?: e.javaClass.simpleName))
                    },
                )
            }
        }
    }

    /** A saved snapshot as a table of degrees, next to the temperature logs. */
    private fun exportCsv(uri: android.net.Uri) {
        thread(name = "flir-csv") {
            val message = try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw java.io.IOException("empty")
                val csv = RawCounts.toCsv(RawCounts.decode(bytes))
                val picked = contentResolver.query(
                    uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null,
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                val name = (picked?.substringBeforeLast('.') ?: "snapshot") + ".csv"
                val saved = SnapshotSaver.saveBytes(this, csv.toByteArray(Charsets.UTF_8), name, "text/csv")
                getString(R.string.csv_saved, saved.displayPath)
            } catch (e: Exception) {
                Log.e(TAG, "csv export failed", e)
                getString(R.string.review_failed, e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                toast(message)
                onLog(message)
            }
        }
    }

    private fun startReview(decoded: RawCounts.Decoded, saved: Planck) {
        val frame = ThermalFrame(
            width = decoded.width,
            height = decoded.height,
            raw = decoded.raw,
            min = decoded.raw.min(),
            max = decoded.raw.max(),
            status = FrameStatus("{}"),
            jpeg = null,
        )
        if (planckBeforeReview == null) planckBeforeReview = planck
        // The file's camera and correction, with the emissivity as currently set:
        // re-reading with another emissivity is what the review is for, and the
        // slider stays the one control for it. The saved value is shown once.
        planck = saved.copy(emissivity = planck.emissivity)
        renderer.resetBounds()
        review = frame
        toast(getString(R.string.review_started, dec(saved.emissivity, 2)))
        backStack.clear()
        show(Screen.LIVE)
        refreshTopBar()
        refreshLegend()
        // A saved frame never arrives again by itself, so it is re-fed on a timer:
        // dragging a spot or moving the emissivity has to redraw the readings.
        thread(name = "flir-review") {
            while (review === frame) {
                onFrame(frame)
                Thread.sleep(REVIEW_REFRESH_MS)
            }
        }
    }

    private fun endReview() {
        review = null
        planckBeforeReview?.let { planck = it.copy(emissivity = planck.emissivity) }
        planckBeforeReview = null
        renderer.resetBounds()
        refreshTopBar()
        refreshLegend()
    }

    /** A correction moves what every count means in degrees, just as emissivity does. */
    private fun applyCorrection(correction: Correction) {
        planck = planck.copy(correction = correction)
        applyRange()
        refreshLegend()
        refreshSummaries()
    }

    private fun refreshEmissivityScreen() {
        val eps = planck.emissivity
        emissivityBig.text = getString(R.string.emissivity_big, dec(eps, 2))
        if (::materialRows.isInitialized) buildMaterialRows()
        val nearest = nearestPreset(eps)
        emissivitySurface.text = if (nearest != null) {
            getString(R.string.emissivity_surface, getString(nearest.nameRes))
        } else {
            getString(R.string.emissivity_own)
        }
        buildPresetRows()
        placeEmissivityMarks()
    }

    private fun nearestPreset(eps: Double): GlossPreset? = glossPresets
        .filter { abs(it.emissivity - eps) <= PRESET_TOLERANCE }
        .minByOrNull { abs(it.emissivity - eps) }

    private fun buildPresetRows() {
        presetRows.removeAllViews()
        for (preset in glossPresets) {
            presetRows.addView(presetRow(preset))
            presetRows.addView(separator())
        }
    }

    private fun presetRow(preset: GlossPreset): View {
        val selected = abs(preset.emissivity - planck.emissivity) < 0.005
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            background = rippleBackground()
            setOnClickListener { pickEmissivity(preset.emissivity) }
        }
        row.addView(radio(selected), LinearLayout.LayoutParams(dp(20), dp(20)))
        row.addView(
            View(this).apply { background = glossSwatch(preset.gloss) },
            LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(12) },
        )
        val column = LinearLayout(this).apply {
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
                        setTextColor(getColor(R.color.ff_accent))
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
            TextView(this, null, 0, R.style.Ff_Mono).apply {
                text = dec(preset.emissivity, 2)
                textSize = 14f
                setTypeface(Fonts.mono(this@MainActivity), Typeface.BOLD)
                if (selected) setTextColor(getColor(R.color.ff_accent))
            },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(12) },
        )
        return row
    }

    private fun buildMaterialRows() {
        materialRows.removeAllViews()
        for (material in Materials.ALL) {
            val selected = abs(material.emissivity - planck.emissivity) < 0.005
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
                background = rippleBackground()
                isClickable = true
                setOnClickListener { pickEmissivity(material.emissivity) }
            }
            row.addView(radio(selected), LinearLayout.LayoutParams(dp(20), dp(20)))
            row.addView(
                TextView(this, null, 0, R.style.Ff_RowTitle).apply {
                    setText(material.nameRes)
                    textSize = 14.5f
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
            )
            row.addView(
                TextView(this, null, 0, R.style.Ff_Mono).apply {
                    text = dec(material.emissivity, 2)
                    textSize = 14f
                    if (selected) setTextColor(getColor(R.color.ff_accent))
                },
            )
            materialRows.addView(row)
        }
    }

    /**
     * The reflected temperature: what the surface sees and mirrors back. Indoors that
     * is the room, which the 22 °C default stands for; outdoors facing the sky it can
     * be tens of degrees colder. It matters more the lower ε is.
     */
    private fun setUpReflected() {
        val saved = prefs.getInt(PREF_REFLECTED, Materials.DEFAULT_REFLECTED_C)
        planck = planck.copy(reflectedTemperature = saved + 273.15)
        reflectedSeek.progress = saved - REFLECTED_FROM_C
        updateReflectedLabel()
        steppable(reflectedSeek, seekListener({ p ->
            planck = planck.copy(reflectedTemperature = (REFLECTED_FROM_C + p) + 273.15)
            updateReflectedLabel()
            applyRange()
            refreshLegend()
        }, {
            prefs.edit().putInt(PREF_REFLECTED, reflectedC()).apply()
        }))
    }

    private fun reflectedC(): Int = (planck.reflectedTemperature - 273.15).roundToInt()

    private fun updateReflectedLabel() {
        reflectedValue.text = getString(R.string.reflected_value, wholeDegrees(reflectedC()))
    }

    private fun pickEmissivity(value: Double) {
        emissivitySeek.progress = (value * 100).roundToInt()
        prefs.edit().putFloat(PREF_EMISSIVITY, value.toFloat()).apply()
    }

    /**
     * Puts each preset's label where its value actually falls on the slider.
     *
     * Evenly spaced labels would be a lie about a scale whose presets are not evenly
     * spaced - 0.95, 0.80, 0.60, 0.30 bunch up at the top.
     */
    private fun placeEmissivityMarks() {
        emissivityMarks.post {
            emissivityMarks.removeAllViews()
            val width = emissivityMarks.width
            if (width == 0) return@post
            // The thumb's edges travel between the slider's end paddings, so its
            // centre stops half a thumb further in at each end (less any thumb
            // offset). The marks use the same span: with the paddings alone they sat
            // up to half a thumb off the thumb near the ends.
            val reach = emissivitySeek.thumb.intrinsicWidth / 2 - emissivitySeek.thumbOffset
            val start = emissivitySeek.paddingStart + reach
            val span = width - start - emissivitySeek.paddingEnd - reach
            val low = Planck.MIN_EMISSIVITY
            val range = Planck.MAX_EMISSIVITY - low
            for (preset in glossPresets) {
                val label = TextView(this, null, 0, R.style.Ff_Mono).apply {
                    text = dec(preset.emissivity, 2)
                    textSize = 12f
                    setTextColor(getColor(R.color.ff_muted))
                }
                label.measure(0, 0)
                val centre = start + ((preset.emissivity - low) / range * span).roundToInt()
                emissivityMarks.addView(
                    label,
                    FrameLayout.LayoutParams(WRAP, WRAP).apply {
                        marginStart = (centre - label.measuredWidth / 2)
                            .coerceIn(0, width - label.measuredWidth)
                    },
                )
            }
        }
    }

    // --- settings -----------------------------------------------------------------

    private fun buildPaletteOptions() {
        paletteOptions.removeAllViews()
        Palette.entries.chunked(2).forEachIndexed { rowIndex, chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEachIndexed { index, palette ->
                row.addView(
                    paletteOption(palette),
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                        if (index > 0) marginStart = dp(8)
                    },
                )
            }
            // An odd count would otherwise leave the last option double width.
            if (chunk.size == 1) {
                row.addView(
                    Space(this),
                    LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(8) },
                )
            }
            paletteOptions.addView(
                row,
                LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    if (rowIndex > 0) topMargin = dp(8)
                },
            )
        }
        // What the chosen palette is good at, so picking one is not guesswork.
        paletteOptions.addView(
            TextView(this, null, 0, R.style.Ff_Note).apply {
                text = getString(renderer.palette.hint)
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) },
        )
    }

    private fun paletteOption(palette: Palette): View {
        val selected = renderer.palette == palette
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            addView(
                View(context).apply { background = paletteStrip(palette) },
                LinearLayout.LayoutParams(MATCH, dp(8)),
            )
            addView(
                TextView(context, null, 0, R.style.Ff_Mono).apply {
                    text = palette.label.uppercase(locale)
                    textSize = 12f
                    letterSpacing = 0.06f
                    gravity = Gravity.CENTER
                    if (selected) setTextColor(getColor(R.color.ff_accent))
                },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(7) },
            )
            setOnClickListener { pickPalette(palette) }
        }
    }

    /** The strip of palettes over the scale bar on the live screen. */
    private fun buildPaletteStrip() {
        paletteStrip.removeAllViews()
        Palette.entries.forEachIndexed { index, palette ->
            val selected = renderer.palette == palette
            val chip = FrameLayout(this).apply {
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                contentDescription = getString(R.string.palette_chip_description, palette.label)
                isClickable = true
                setOnClickListener { pickPalette(palette) }
                addView(
                    View(context).apply { background = paletteStrip(palette) },
                    FrameLayout.LayoutParams(MATCH, MATCH),
                )
            }
            paletteStrip.addView(
                chip,
                LinearLayout.LayoutParams(0, MATCH, 1f).apply {
                    if (index > 0) marginStart = dp(6)
                },
            )
        }
    }

    private fun pickPalette(palette: Palette) {
        renderer.palette = palette
        prefs.edit().putString(PREF_PALETTE, palette.name).apply()
        buildPaletteOptions()
        buildPaletteStrip()
        refreshLegend()
    }

    private fun buildRotationOptions() {
        rotationOptions.removeAllViews()
        ViewTransform.ROTATIONS.forEachIndexed { index, degrees ->
            val selected = rotation == degrees
            val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                text = getString(R.string.rotation_option, degrees)
                textSize = 12f
                letterSpacing = 0.06f
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                if (selected) setTextColor(getColor(R.color.ff_accent))
                isClickable = true
                setOnClickListener { pickRotation(degrees) }
            }
            rotationOptions.addView(
                option,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    if (index > 0) marginStart = dp(8)
                },
            )
        }
    }

    private fun buildAreaOptions() {
        areaOptions.removeAllViews()
        measureAreas.setCount(if (areasOn) areasChoice else 0)
        showMode(R.id.areasSwitch, R.id.areaParams, areasOn)
        for (n in 1..MeasureAreas.MAX) {
            val selected = areasChoice == n
            val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                text = n.toString()
                textSize = 12f
                letterSpacing = 0.06f
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                if (selected) setTextColor(getColor(R.color.ff_accent))
                isClickable = true
                setOnClickListener {
                    areasChoice = n
                    prefs.edit().putInt(PREF_AREAS, n).apply()
                    buildAreaOptions()
                }
            }
            areaOptions.addView(
                option,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    if (n > 1) marginStart = dp(8)
                },
            )
        }
    }

    /** Each area's readings, worked out on the camera thread with the frame in hand. */
    private fun areaLabels(frame: ThermalFrame): List<AreaLabel> {
        val calibration = planck
        return measureAreas.positions().mapIndexed { index, area ->
            val st = MeasureAreas.stats(frame, area)
            AreaLabel(
                area, index + 1,
                getString(
                    R.string.area_readings,
                    reading(calibration.rawToCelsius(st.maxRaw)),
                    reading(calibration.rawToCelsius(st.meanRaw.roundToInt())),
                    reading(calibration.rawToCelsius(st.minRaw)),
                ),
            )
        }
    }

    private fun buildThemeOptions() {
        themeOptions.removeAllViews()
        val current = prefs.getString(PREF_THEME, THEME_DARK)
        listOf(
            THEME_DARK to R.string.theme_dark,
            THEME_LIGHT to R.string.theme_light,
            THEME_SYSTEM to R.string.theme_system,
        ).forEachIndexed { index, (mode, label) ->
            val selected = mode == current
            val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                setText(label)
                textSize = 12f
                letterSpacing = 0.06f
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                if (selected) setTextColor(getColor(R.color.ff_accent))
                isClickable = true
                setOnClickListener { pickTheme(mode) }
            }
            themeOptions.addView(
                option,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    if (index > 0) marginStart = dp(8)
                },
            )
        }
    }

    @android.annotation.SuppressLint("ApplySharedPref") // see the comment inside
    private fun pickTheme(mode: String) {
        if (mode == prefs.getString(PREF_THEME, THEME_DARK)) return
        // commit, not apply: recreate() reads it back in attachBaseContext at once.
        prefs.edit().putString(PREF_THEME, mode).commit()
        recreate()
    }

    /** System, °C, °F - laid out like the theme's options, under the language. */
    private fun buildTempUnitOptions() {
        tempUnitOptions.removeAllViews()
        val current = prefs.getString(TempUnit.PREF, TempUnit.SYSTEM)
        listOf(
            TempUnit.SYSTEM to getString(R.string.temp_unit_system, TempUnit.forLocale(phoneLocale()).symbol),
            TempUnit.CELSIUS.name to TempUnit.CELSIUS.symbol,
            TempUnit.FAHRENHEIT.name to TempUnit.FAHRENHEIT.symbol,
        ).forEachIndexed { index, (choice, label) ->
            val selected = choice == current || (index == 0 && TempUnit.picked(current) == null)
            val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                text = label
                textSize = 12f
                letterSpacing = 0.06f
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                if (selected) setTextColor(getColor(R.color.ff_accent))
                isClickable = true
                setOnClickListener { pickTempUnit(choice) }
            }
            tempUnitOptions.addView(
                option,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    if (index > 0) marginStart = dp(8)
                },
            )
        }
    }

    /** No recreate, unlike the theme: only figures change, and they are all redrawn here. */
    private fun pickTempUnit(choice: String) {
        prefs.edit().putString(TempUnit.PREF, choice).apply()
        tempUnit = TempUnit.current(prefs, phoneLocale())
        buildTempUnitOptions()
        applyTempUnit()
    }

    /** Rewrites every figure that is not redrawn with the next frame anyway. */
    private fun applyTempUnit() {
        thermalView.unit = tempUnit
        findViewById<TextView>(R.id.statSceneTitle).text = getString(R.string.stat_scene, tempUnit.symbol)
        refreshLegend()
        updateReflectedLabel()
        if (::isothermSummary.isInitialized) applyIsotherm()
        if (::moistureSummary.isInitialized) applyMoisture()
        if (::alarmSummary.isInitialized) refreshAlarmSummary()
        if (sheetTarget != null) updateSheet()
        refreshSummaries()
        refreshStats()
    }

    private fun pickRotation(degrees: Int) {
        rotation = degrees
        spotMeter.rotation = degrees
        prefs.edit().putInt(PREF_ROTATION, degrees).apply()
        buildRotationOptions()
    }

    private fun refreshSummaries() {
        languageSummary.text = languageName(AppLanguage.current(this, prefs))
        val eps = planck.emissivity
        val nearest = nearestPreset(eps)
        emissivitySummary.text = getString(
            R.string.emissivity_summary,
            dec(eps, 2),
            nearest?.let { getString(it.nameRes).lowercase(locale) }
                ?: getString(R.string.emissivity_custom),
        )
        calibrationSummary.text = planck.correction.let {
            if (it.isIdentity) getString(R.string.calib_summary_none) else it.label(locale, tempUnit)
        }
        fovSummary.text = getString(R.string.fov_summary, dec(compositor.fovRatio.toDouble(), 2))
        val stats = lastStats
        logSummary.text = if (stats == null) {
            getString(R.string.log_summary_idle)
        } else {
            getString(R.string.log_summary, dec(stats.fps.toDouble()), stats.droppedFfc, stats.resyncs)
        }
    }

    // --- field of view ------------------------------------------------------------

    /**
     * The alignment controls. All are remembered: the field-of-view crop and the
     * shift across are properties of this camera's optics that only need finding
     * once, and the parallax setting is usually left wherever the user's typical
     * working distance puts it.
     */
    private fun setUpOverlayControls() {
        compositor.fovRatio = prefs.getFloat(PREF_FOV_RATIO, Compositor.DEFAULT_FOV_RATIO)
        compositor.parallax = prefs.getFloat(PREF_PARALLAX, Compositor.DEFAULT_PARALLAX)
        compositor.parallaxY = prefs.getFloat(PREF_PARALLAX_Y, 0f)
        fovSeek.progress = (compositor.fovRatio * 100).roundToInt()
        alignSeek.progress = alignProgress()
        fovAlignSeek.progress = alignProgress()
        fovShiftSeek.progress = shiftProgress()
        // Labels in front of sliders take the width of the widest text they can show,
        // so the rows' - and + line up and do not shift as the value changes.
        val widest = percent(-ALIGN_RANGE.toDouble())
        sameWidth(listOf(getString(R.string.align_label, widest), getString(R.string.shift_label, widest)), fovAlignLabel, fovShiftLabel)
        sameWidth(listOf(getString(R.string.mix_label, 100), getString(R.string.align_label, widest)), mixLabel, alignLabel)
        updateFovLabels()

        steppable(fovSeek, seekListener({ progress ->
            compositor.fovRatio = progress / 100f
        }, { prefs.edit().putFloat(PREF_FOV_RATIO, compositor.fovRatio).apply() }))

        // The same Align on two screens: on the main one to follow the subject's
        // distance, and beside the field of view, because the first time a camera is
        // set up the two have to be found together.
        for (seek in listOf(alignSeek, fovAlignSeek)) {
            steppable(seek, seekListener({ progress ->
                compositor.parallax = (progress / 100f - 1f) * ALIGN_RANGE
            }, { prefs.edit().putFloat(PREF_PARALLAX, compositor.parallax).apply() },
                // On the comparison screen the line turns to show what this one moves.
                onStart = { if (seek === fovAlignSeek) splitPreview.showAxis(sensorX = true) }))
        }
        steppable(fovShiftSeek, seekListener({ progress ->
            compositor.parallaxY = (progress / 100f - 1f) * ALIGN_RANGE
        }, { prefs.edit().putFloat(PREF_PARALLAX_Y, compositor.parallaxY).apply() },
            onStart = { splitPreview.showAxis(sensorX = false) }))
        findViewById<View>(R.id.splitTurn).setOnClickListener {
            splitPreview.horizontal = !splitPreview.horizontal
        }

        mixPercent = prefs.getInt(PREF_BLEND_MIX, Blend.DEFAULT_MIX).coerceIn(Blend.MIN_MIX, 100)
        mixSeek.progress = mixPercent
        steppable(mixSeek, object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                mixPercent = progress
                if (!blend.isThermal) blend = Blend.of(progress)
                updateBlendTool()
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) {
                prefs.edit().putInt(PREF_BLEND_MIX, mixPercent).apply()
            }
        })

        // The two settings fixed for the camera; Align follows the subject, not this.
        findViewById<View>(R.id.fovReset).setOnClickListener {
            fovSeek.progress = (Compositor.DEFAULT_FOV_RATIO * 100).roundToInt()
            compositor.parallaxY = 0f
            fovShiftSeek.progress = shiftProgress()
            prefs.edit()
                .putFloat(PREF_FOV_RATIO, compositor.fovRatio)
                .putFloat(PREF_PARALLAX_Y, compositor.parallaxY)
                .apply()
        }
    }

    /** Whether a mode was saved with its own switch; null in settings from before them. */
    private fun flag(key: String): Boolean? = if (prefs.contains(key)) prefs.getBoolean(key, false) else null

    /** A mode's row: the switch shows [on], and what it is set to shows only while on. */
    private fun showMode(switchId: Int, paramsId: Int, on: Boolean) {
        findViewById<Switch>(switchId).isChecked = on
        findViewById<View>(paramsId).visibility = if (on) View.VISIBLE else View.GONE
    }

    /**
     * Gives [seek] its [listener] and puts - and + on either side of it. The
     * temperature sliders cover 170 degrees across a phone, about 2 dp a degree: too
     * fine to land on a value with a finger, and the alignment sliders move the layers
     * by a tenth of a percent a step. A tap moves one step, holding repeats, and both
     * reach the listener as the user's own move: started, moved, saved when they let go.
     *
     * The slider moves into a new row, so hiding it means hiding its parent. A slider
     * that shared a row with its label keeps its share of that row. Marks or labels
     * under a slider are inset by R.dimen.step_button in the layouts to stay under it.
     */
    private fun steppable(seek: SeekBar, listener: SeekBar.OnSeekBarChangeListener) {
        seek.setOnSeekBarChangeListener(listener)
        val parent = seek.parent as ViewGroup
        val index = parent.indexOfChild(seek)
        val params = seek.layoutParams
        parent.removeViewAt(index)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // A slider hidden in the layout hides its whole row from now on.
            visibility = seek.visibility
        }
        seek.visibility = View.VISIBLE
        val size = resources.getDimensionPixelSize(R.dimen.step_button)
        row.addView(stepButton(seek, listener, -1, R.drawable.ic_minus, R.string.step_down_description), LinearLayout.LayoutParams(size, size))
        row.addView(seek, LinearLayout.LayoutParams(0, params.height, 1f))
        row.addView(stepButton(seek, listener, 1, R.drawable.ic_plus, R.string.step_up_description), LinearLayout.LayoutParams(size, size))
        val rowParams = if (params is LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams(params.width, ViewGroup.LayoutParams.WRAP_CONTENT, params.weight)
        } else {
            ViewGroup.MarginLayoutParams(params.width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        if (params is ViewGroup.MarginLayoutParams) {
            rowParams.setMargins(params.leftMargin, params.topMargin, params.rightMargin, params.bottomMargin)
            // Not resolved into left and right until the first layout, which is later.
            rowParams.marginStart = params.marginStart
            rowParams.marginEnd = params.marginEnd
        }
        parent.addView(row, index, rowParams)
    }

    /** The same - and + drawings as the spot counter's, so a minus never reads as a hyphen. */
    private fun stepButton(
        seek: SeekBar,
        listener: SeekBar.OnSeekBarChangeListener,
        delta: Int,
        icon: Int,
        description: Int,
    ): View = ImageView(this).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = getString(description)
        setBackgroundResource(R.drawable.bg_opt)
        isClickable = true
        // Repeats for as long as the finger stays down, then saves once.
        val repeat = object : Runnable {
            override fun run() {
                if (!isPressed) {
                    listener.onStopTrackingTouch(seek)
                    return
                }
                step(seek, listener, delta)
                postDelayed(this, STEP_REPEAT_MS)
            }
        }
        setOnClickListener {
            listener.onStartTrackingTouch(seek)
            step(seek, listener, delta)
            listener.onStopTrackingTouch(seek)
        }
        setOnLongClickListener {
            listener.onStartTrackingTouch(seek)
            post(repeat)
            true
        }
    }

    private fun step(seek: SeekBar, listener: SeekBar.OnSeekBarChangeListener, delta: Int) {
        val next = (seek.progress + delta).coerceIn(seek.min, seek.max)
        if (next == seek.progress) return
        seek.progress = next
        // setProgress reports fromUser = false, which the range sheet ignores.
        listener.onProgressChanged(seek, next, true)
    }

    private fun seekListener(
        onChange: (Int) -> Unit,
        onCommit: () -> Unit,
        onStart: () -> Unit = {},
    ) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
            onChange(progress)
            updateFovLabels()
        }

        override fun onStartTrackingTouch(bar: SeekBar) = onStart()

        override fun onStopTrackingTouch(bar: SeekBar) = onCommit()
    }

    private fun sameWidth(samples: List<String>, vararg labels: TextView) {
        val first = labels.first()
        val widest = samples.maxOf { first.paint.measureText(it) }
        val width = ceil(widest).toInt() + first.paddingStart + first.paddingEnd
        for (label in labels) label.minWidth = maxOf(label.minWidth, width)
    }

    private fun updateFovLabels() {
        fovValue.text = dec(compositor.fovRatio.toDouble(), 2)
        val align = getString(R.string.align_label, percent(compositor.parallax.toDouble()))
        alignLabel.text = align
        fovAlignLabel.text = align
        fovShiftLabel.text = getString(R.string.shift_label, percent(compositor.parallaxY.toDouble()))
        fovShiftSeek.progress = shiftProgress()
        // Whichever of the two Align sliders moved, the other follows. Setting a
        // slider to the position it already has does nothing, so this does not loop.
        alignSeek.progress = alignProgress()
        fovAlignSeek.progress = alignProgress()
        placeCropRect()
        refreshSummaries()
    }

    private fun alignProgress(): Int =
        ((compositor.parallax / ALIGN_RANGE + 1f) * 100f).roundToInt()

    private fun shiftProgress(): Int =
        ((compositor.parallaxY / ALIGN_RANGE + 1f) * 100f).roundToInt()

    private fun refreshFovScreen() {
        // Both screens share one crop, so the preview has to start from the live ones.
        previewCompositor.fovRatio = compositor.fovRatio
        previewCompositor.parallax = compositor.parallax
        previewCompositor.parallaxY = compositor.parallaxY
        updateFovLabels()
    }

    /**
     * The dashed rectangle on the visible-light thumbnail: which part of the wider
     * frame the current crop keeps.
     *
     * Placed against the drawn image rather than the box around it - the thumbnail is
     * portrait and the frame is landscape, so there are bands above and below it.
     */
    private fun placeCropRect() {
        val frameWidth = thumbVisible.width
        val frameHeight = thumbVisible.height
        if (frameWidth == 0 || frameHeight == 0) return
        val bitmap = thumbVisible.drawable ?: return
        val scale = minOf(
            frameWidth.toFloat() / bitmap.intrinsicWidth,
            frameHeight.toFloat() / bitmap.intrinsicHeight,
        )
        val imageWidth = bitmap.intrinsicWidth * scale
        val imageHeight = bitmap.intrinsicHeight * scale
        val left = (frameWidth - imageWidth) / 2f
        val top = (frameHeight - imageHeight) / 2f
        val cropWidth = compositor.fovRatio * imageWidth
        val cropHeight = compositor.fovRatio * imageHeight
        // Parallax shifts along the sensor's own x axis, which is the axis the two
        // lenses are separated in - see Compositor.parallax; the shift across, along y.
        val centreX = left + (0.5f + compositor.parallax) * imageWidth
        val centreY = top + (0.5f + compositor.parallaxY) * imageHeight
        (cropRect.layoutParams as FrameLayout.LayoutParams).let {
            it.width = cropWidth.roundToInt().coerceAtLeast(1)
            it.height = cropHeight.roundToInt().coerceAtLeast(1)
            it.leftMargin = (centreX - cropWidth / 2f).roundToInt()
            it.topMargin = (centreY - cropHeight / 2f).roundToInt()
            cropRect.layoutParams = it
        }
    }

    /** Feeds the comparison screen, which needs the two layers apart, not blended. */
    private fun updateFovPreview(thermal: Bitmap) {
        previewCompositor.fovRatio = compositor.fovRatio
        previewCompositor.parallax = compositor.parallax
        previewCompositor.parallaxY = compositor.parallaxY
        val frame = camera.lastFrame
        val visible = frame?.let { previewCompositor.decodeVisible(it) }
        val placement = visible?.let {
            previewCompositor.visibleMatrix(it, thermal.width, thermal.height)
        }
        splitPreview.show(thermal, visible, placement, viewRotation, mirrored)
        thumbThermal.setImageBitmap(thermal)
        thumbVisible.setImageBitmap(visible)
        // Read off the frames themselves: a FLIR ONE Pro sends 160x120, and a fixed
        // "80x60" here once made a Pro owner suspect the overlay offset came from it.
        fovResThermal.text = getString(R.string.fov_res_thermal, thermal.width, thermal.height)
        fovResVisible.text = visible?.let {
            // Decoded at a fraction of its size; the label is about the camera.
            getString(
                R.string.fov_res_visible,
                it.width * Compositor.VISIBLE_SAMPLE, it.height * Compositor.VISIBLE_SAMPLE,
            )
        }
            ?: getString(R.string.fov_res_visible_none)
        placeCropRect()
    }

    // --- diagnostics --------------------------------------------------------------

    private fun refreshStats() {
        val info = geometry
        val stats = lastStats
        statFrameValue.text = info?.let { "${it.width}×${it.height}" }
            ?: getString(R.string.stat_none)
        statLeptonValue.text = info?.versionLepton ?: getString(R.string.stat_none)
        statStreamValue.text = stats?.let { getString(R.string.stat_fps, dec(it.fps.toDouble())) }
            ?: getString(R.string.stat_none)
        statFfcValue.text = stats?.droppedFfc?.toString() ?: getString(R.string.stat_none)
        statResyncValue.text = stats?.resyncs?.toString() ?: getString(R.string.stat_none)
        // The scene's own extremes, which the scale ends no longer show once the
        // window is pinned to a fixed temperature range.
        statSceneValue.text = if (stats != null && stats.rawMax > 0) {
            getString(
                R.string.stat_scene_range,
                dec(tempUnit.of(planck.rawToCelsius(stats.rawMin))),
                dec(tempUnit.of(planck.rawToCelsius(stats.rawMax))),
            )
        } else {
            getString(R.string.stat_none)
        }
    }

    // --- device plumbing ----------------------------------------------------------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            intent.usbDeviceExtra()?.let { requestPermissionOrStart(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        // Only while the view is actually being looked at - the accelerometer has no
        // business running behind another app.
        orientationListener.enable()
        if (placeOn) {
            // Taken back in the system settings while the app was away: the switch
            // says so rather than promising places that will not come.
            if (placeFinder.granted()) placeFinder.refresh() else setPlace(false)
        }
    }

    override fun onPause() {
        super.onPause()
        orientationListener.disable()
        // No receiver left on behind another app. Only stopped if it was ever made:
        // with the place off, the location service is not even looked up.
        if (placeOn) placeFinder.stop()
        // Leaving the app with the note still open: the shot is written without one
        // rather than lost if the system reclaims the activity in the background.
        if (pendingSnapshot != null) finishSnapshot(null)
    }

    private fun turnInterface(turn: Int) {
        if (turn == windowTurn) return
        windowTurn = turn
        root.animate().rotation(turn.toFloat()).setDuration(INTERFACE_TURN_MS).start()
        // The system bars stay where they are, so the paddings that clear them
        // have to swap ends along with the interface.
        root.requestApplyInsets()
    }

    /** The spot labels have to cancel the phone's turn less whatever the window already did. */
    private fun updateLabelRotation() {
        thermalView.labelRotation = (deviceRotation - windowTurn + 360) % 360
    }

    override fun onDestroy() {
        // A log still recording is saved rather than lost with the activity.
        if (spotLog != null) toggleSpotLog()
        stopTimelapse()
        tone?.release()
        tone = null
        super.onDestroy()
        camera.stop()
        unregisterReceiver(usbReceiver)
    }

    /**
     * Rounds the phone's angle to a right angle, holding on to the current one until
     * it is [ROTATION_HYSTERESIS] degrees away rather than switching at the halfway
     * mark.
     */
    private fun snapRotation(degrees: Int, current: Int): Int {
        val fromCurrent = abs(((degrees - current + 540) % 360) - 180)
        if (fromCurrent < ROTATION_HYSTERESIS) return current
        return ((degrees + 45) / 90 % 4) * 90
    }

    private fun emptyDiagnosis(): EmptyDiagnosis {
        val device = findFlirDevice()
        return EmptyDiagnosis.of(
            devicePresent = device != null,
            hasPermission = device != null && usbManager.hasPermission(device),
            running = camera.isRunning(),
            haveGeometry = geometry != null,
            stoppedWithReason = stoppedWithReason,
        )
    }

    /**
     * Says why the picture is empty, or hides itself once frames come in. A frame
     * left from before is veiled, and the range readouts faded, while it shows.
     */
    private fun refreshEmptyHint() {
        if (review != null) {
            emptyHint.visibility = View.GONE
            showStale(false)
            return
        }
        val diagnosis = emptyDiagnosis()
        showStale(diagnosis != EmptyDiagnosis.NONE)
        val text = when (diagnosis) {
            EmptyDiagnosis.NONE -> null
            EmptyDiagnosis.NOT_PLUGGED -> R.string.empty_not_plugged
            EmptyDiagnosis.NO_PERMISSION -> R.string.empty_no_permission
            EmptyDiagnosis.WAITING -> R.string.empty_waiting
            EmptyDiagnosis.STOPPED -> R.string.empty_stopped
        }
        emptyHint.visibility = if (text == null) View.GONE else View.VISIBLE
        emptyHint.isClickable = diagnosis == EmptyDiagnosis.NO_PERMISSION
        if (text != null) emptyHint.setText(text)
    }

    private fun showStale(stale: Boolean) {
        thermalView.stale = stale
        val alpha = if (stale) STALE_ALPHA else 1f
        rangeLowValue.alpha = alpha
        rangeHighValue.alpha = alpha
    }

    private fun findFlirDevice(): UsbDevice? =
        usbManager.deviceList.values.firstOrNull {
            it.vendorId == FlirProtocol.VENDOR_ID && it.productId == FlirProtocol.PRODUCT_ID
        }

    private fun requestPermissionOrStart(device: UsbDevice) {
        stoppedWithReason = false
        if (usbManager.hasPermission(device)) {
            camera.start(device)
            refreshTopBar()
            return
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            PendingIntent.FLAG_MUTABLE else 0
        val permissionIntent = PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_USB_PERMISSION).setPackage(packageName), flags
        )
        usbManager.requestPermission(device, permissionIntent)
    }

    // --- FlirOneCamera.Listener (called on the camera thread) ---------------------

    override fun onLog(message: String) {
        Log.d(TAG, message)
        runOnUiThread {
            logLines.addLast(message)
            while (logLines.size > MAX_LOG_LINES) logLines.removeFirst()
            logView.text = logLines.joinToString("\n")
            if (screen == Screen.LOG) logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    override fun onGeometry(info: SledInfo) {
        renderer.resetBounds()
        runOnUiThread {
            geometry = info
            refreshTopBar()
            refreshStats()
        }
    }

    override fun onFrame(frame: ThermalFrame) {
        val reviewing = review
        if (reviewing != null && frame !== reviewing) return
        if (!sawFrame) {
            sawFrame = true
            runOnUiThread {
                refreshTopBar()
                maybeHintDrag()
            }
        }
        // Colourising is CPU work on a small array; do it here rather than hopping to
        // the UI thread with raw counts, and coalesce repaints so a slow frame does
        // not queue up behind a backlog of invalidates.
        val thermal = renderer.render(frame)
        // No point mixing a visible layer into a picture nobody is looking at: the
        // comparison screen draws the two layers itself, and the rest show neither.
        val showing = screen
        val band = renderer.isotherm
        val bitmap = when {
            showing != Screen.LIVE -> thermal
            renderer.fusion && band != null ->
                compositor.composeFusion(frame, renderer.mask(frame, thermal, band)) ?: thermal
            else -> compositor.compose(frame, thermal, blend) ?: thermal
        }
        if (calibrating) {
            calibrating = false
            runOnUiThread { refreshTopBar() }
        }
        val labels = spotLabels(frame)
        // The log is a record of the camera over time; a re-read snapshot is not.
        if (reviewing == null) {
            feedSpotLog(frame)
            feedAlarm(frame)
            feedTimelapse(frame)
        }
        val marks = if (showExtremes && showing == Screen.LIVE) extremeLabels(frame) else emptyList()
        val areaMarks = if (showing == Screen.LIVE) areaLabels(frame) else emptyList()
        val lineMark = if (showing == Screen.LIVE) lineLabel(frame) else null
        val trendMark = if (showing == Screen.LIVE && spotLog != null && reviewing == null) trendSnapshot else null
        val zone = if (showing == Screen.CALIBRATION) calibration.zoneCelsius(frame) else Double.NaN
        if (repaintPending.compareAndSet(false, true)) {
            runOnUiThread {
                repaintPending.set(false)
                thermalView.spots = labels
                thermalView.extremes = marks
                thermalView.areas = areaMarks
                thermalView.line = lineMark
                thermalView.trend = trendMark
                thermalView.setImage(bitmap, viewRotation, mirrored)
                if (screen == Screen.FOV) updateFovPreview(thermal)
                if (screen == Screen.CALIBRATION) calibration.onFrame(thermal, viewRotation, mirrored, zone)
            }
        }
    }

    override fun onCalibrating(status: FrameStatus) {
        if (calibrating) return
        calibrating = true
        // The scene changes under a closed shutter, so the old contrast window is stale.
        renderer.resetBounds()
        runOnUiThread {
            refreshTopBar()
            calibration.onShutter()
        }
    }

    override fun onStats(stats: FlirOneCamera.Stats) {
        runOnUiThread {
            lastStats = stats
            refreshTopBar()
            refreshLegend()
            if (screen == Screen.LOG) refreshStats()
            if (screen == Screen.SETTINGS) refreshSummaries()
        }
    }

    override fun onStopped(reason: String) {
        runOnUiThread {
            sawFrame = false
            stoppedWithReason = findFlirDevice() != null
            lastStats = null
            refreshTopBar()
            refreshStats()
        }
    }

    /** Pushes the isotherm down as counts; called again whenever the conversion changes. */
    private fun applyIsotherm() {
        val c = isothermC
        val iso = c?.let { Isotherm(isothermMode, it, isothermC2) }
        renderer.isotherm = iso?.rawBand(planck::celsiusToRaw)
        showMode(R.id.isothermSwitch, R.id.isothermParams, isothermOn)
        // The upper end's row: the slider sits between its own - and + now.
        (isothermSeek2.parent as View).visibility =
            if (c != null && isothermMode == IsothermMode.BETWEEN) View.VISIBLE else View.GONE
        buildIsothermShow()
        isothermSummary.text = if (iso == null) {
            getString(R.string.isotherm_off)
        } else {
            val (lo, hi) = iso.celsiusBand()
            when (isothermMode) {
                IsothermMode.ABOVE -> getString(R.string.isotherm_on, wholeDegrees(lo))
                IsothermMode.BELOW -> getString(R.string.isotherm_on_below, wholeDegrees(hi))
                IsothermMode.BETWEEN -> getString(R.string.isotherm_on_between, wholeDegrees(lo), wholeDegrees(hi))
            }
        }
    }

    /** The overlays as a card names them. */
    private fun overlayNotes(): List<String> {
        val notes = mutableListOf<String>()
        isothermC?.let { c ->
            val (lo, hi) = Isotherm(isothermMode, c, isothermC2).celsiusBand()
            val band = when (isothermMode) {
                IsothermMode.ABOVE -> getString(R.string.card_iso_above, wholeDegrees(lo))
                IsothermMode.BELOW -> getString(R.string.card_iso_below, wholeDegrees(hi))
                IsothermMode.BETWEEN -> getString(R.string.card_iso_between, wholeDegrees(lo), wholeDegrees(hi))
            }
            // The same band, said without the green when it is shown as heat on the photo.
            notes += if (renderer.fusion) {
                val range = when (isothermMode) {
                    IsothermMode.ABOVE -> "> ${wholeDegrees(lo)}"
                    IsothermMode.BELOW -> "< ${wholeDegrees(hi)}"
                    IsothermMode.BETWEEN -> "${tempUnit.whole(lo!!)}…${wholeDegrees(hi)}"
                }
                getString(R.string.card_fusion, range)
            } else {
                band
            }
        }
        if (moistureLimit != 0) {
            val limitC = Humidity.surfaceLimit(moistureAirC.toDouble(), moistureRh.toDouble(), moistureLimit.toDouble())
            notes += getString(
                R.string.card_moisture, moistureLimit, degrees(limitC), wholeDegrees(moistureAirC), moistureRh,
            )
        }
        insulationLimitC()?.let { limitC ->
            notes += getString(
                R.string.card_insulation, insulationIndex, degrees(limitC),
                wholeDegrees(moistureAirC), wholeDegrees(outsideC),
            )
        }
        return notes
    }

    // --- condensation and mould risk --------------------------------------------

    private fun setUpMoisture() {
        ModeState.read(flag(PREF_MOISTURE_ON), prefs.getInt(PREF_MOISTURE_LIMIT, 0), 0, DEFAULT_MOISTURE_LIMIT).let {
            moistureOn = it.on
            moistureChoice = it.choice
        }
        moistureAirC = prefs.getInt(PREF_MOISTURE_AIR, 20)
        moistureRh = prefs.getInt(PREF_MOISTURE_RH, 50)
        // Room air has a slider in both checks; they move the same value.
        for (id in listOf(R.id.moistureAirSeek, R.id.insulationAirSeek)) {
            findViewById<SeekBar>(id).apply {
                progress = moistureAirC - MOISTURE_AIR_FROM_C
                steppable(this, seekListener({ p ->
                    moistureAirC = MOISTURE_AIR_FROM_C + p
                    applyMoisture()
                }, { prefs.edit().putInt(PREF_MOISTURE_AIR, moistureAirC).apply() }))
            }
        }
        findViewById<SeekBar>(R.id.moistureRhSeek).apply {
            progress = moistureRh - MOISTURE_RH_FROM
            steppable(this, seekListener({ p ->
                moistureRh = MOISTURE_RH_FROM + p
                applyMoisture()
            }, { prefs.edit().putInt(PREF_MOISTURE_RH, moistureRh).apply() }))
        }
        ModeState.read(flag(PREF_INSULATION_ON), prefs.getInt(PREF_INSULATION, 0), 0, DEFAULT_INSULATION_INDEX).let {
            insulationOn = it.on
            insulationChoice = it.choice
        }
        findViewById<View>(R.id.rowMoisture).setOnClickListener {
            moistureOn = !moistureOn
            prefs.edit().putBoolean(PREF_MOISTURE_ON, moistureOn).putInt(PREF_MOISTURE_LIMIT, moistureChoice).apply()
            buildMoistureModes()
        }
        findViewById<View>(R.id.rowInsulation).setOnClickListener {
            insulationOn = !insulationOn
            prefs.edit().putBoolean(PREF_INSULATION_ON, insulationOn).putInt(PREF_INSULATION, insulationChoice).apply()
            buildInsulationModes()
            applyMoisture()
        }
        outsideC = prefs.getInt(PREF_INSULATION_OUT, -5)
        insulationOutsideSeek.progress = outsideC - INSULATION_OUT_FROM_C
        steppable(insulationOutsideSeek, seekListener({ p ->
            outsideC = INSULATION_OUT_FROM_C + p
            applyMoisture()
        }, { prefs.edit().putInt(PREF_INSULATION_OUT, outsideC).apply() }))
        buildInsulationModes()
        buildMoistureModes()
    }

    private fun buildInsulationModes() {
        insulationModes.removeAllViews()
        listOf(60, 70, 80).forEachIndexed { index, limit ->
            val selected = limit == insulationChoice
            val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                text = "$limit %"
                textSize = 12f
                letterSpacing = 0.04f
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                if (selected) setTextColor(getColor(R.color.ff_accent))
                isClickable = true
                setOnClickListener {
                    insulationChoice = limit
                    prefs.edit().putInt(PREF_INSULATION, limit).apply()
                    buildInsulationModes()
                    applyMoisture()
                }
            }
            insulationModes.addView(
                option,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (index > 0) marginStart = dp(8) },
            )
        }
    }

    /** The wall-surface temperature under which the thermal index is below the limit. */
    private fun insulationLimitC(): Double? =
        if (insulationIndex == 0) null
        else Insulation.surfaceLimit(moistureAirC.toDouble(), outsideC.toDouble(), insulationIndex.toDouble())

    private fun buildMoistureModes() {
        moistureModes.removeAllViews()
        listOf(
            100 to R.string.moisture_mode_condensation,
            80 to R.string.moisture_mode_mould,
        ).forEachIndexed { index, (limit, label) ->
            val selected = limit == moistureChoice
            val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                setText(label)
                textSize = 12f
                letterSpacing = 0.04f
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                if (selected) setTextColor(getColor(R.color.ff_accent))
                isClickable = true
                setOnClickListener {
                    moistureChoice = limit
                    prefs.edit().putInt(PREF_MOISTURE_LIMIT, limit).apply()
                    buildMoistureModes()
                }
            }
            moistureModes.addView(
                option,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (index > 0) marginStart = dp(8) },
            )
        }
        applyMoisture()
    }

    private fun applyInsulation() {
        insulationOutsideLabel.text = getString(R.string.insulation_outside, wholeDegrees(outsideC))
        showMode(R.id.insulationSwitch, R.id.insulationParams, insulationOn)
        // Room air is set in the damp check while that is on; here only otherwise.
        insulationAirLabel.text = getString(R.string.moisture_air, wholeDegrees(moistureAirC))
        val airHere = if (moistureOn) View.GONE else View.VISIBLE
        insulationAirLabel.visibility = airHere
        (insulationAirSeek.parent as View).visibility = airHere
        if (insulationIndex == 0) {
            renderer.insulation = null
            insulationSummary.text = getString(R.string.insulation_off)
            return
        }
        val limitC = insulationLimitC()
        if (limitC == null) {
            renderer.insulation = null
            insulationSummary.text = getString(R.string.insulation_no_difference)
            return
        }
        val raw = planck.celsiusToRaw(limitC)
        renderer.insulation = if (raw.isNaN()) null else IsothermBand(null, raw.toFloat())
        insulationSummary.text = getString(R.string.insulation_on, insulationIndex, degrees(limitC))
    }

    /** Works out the limit surface temperature and hands it to the renderer as counts. */
    private fun applyMoisture() {
        moistureAirLabel.text = getString(R.string.moisture_air, wholeDegrees(moistureAirC))
        moistureRhLabel.text = getString(R.string.moisture_rh, moistureRh)
        showMode(R.id.moistureSwitch, R.id.moistureParams, moistureOn)
        // Either slider may have moved the shared value; the other follows.
        for (id in listOf(R.id.moistureAirSeek, R.id.insulationAirSeek)) {
            findViewById<SeekBar>(id).progress = moistureAirC - MOISTURE_AIR_FROM_C
        }
        applyInsulation()
        if (moistureLimit == 0) {
            renderer.moisture = null
            moistureSummary.text = getString(R.string.moisture_off)
            return
        }
        val air = moistureAirC.toDouble()
        val rh = moistureRh.toDouble()
        val dew = Humidity.dewPoint(air, rh)
        val limitC = Humidity.surfaceLimit(air, rh, moistureLimit.toDouble())
        val raw = planck.celsiusToRaw(limitC)
        renderer.moisture = if (raw.isNaN()) null else IsothermBand(null, raw.toFloat())
        moistureSummary.text = if (moistureLimit == 100) {
            getString(R.string.moisture_on_condensation, degrees(dew))
        } else {
            getString(R.string.moisture_on_mould, degrees(dew), degrees(limitC))
        }
    }

    private fun refreshAlarmSummary() {
        val limit = wholeDegrees(alarm.limitC.toInt())
        alarmSummary.text = when (alarm.mode) {
            TemperatureAlarm.Mode.OFF -> getString(R.string.alarm_off)
            TemperatureAlarm.Mode.MAX_ABOVE -> getString(R.string.alarm_on_max, limit)
            TemperatureAlarm.Mode.MIN_BELOW -> getString(R.string.alarm_on_min, limit)
        }
        showMode(R.id.alarmSwitch, R.id.alarmParams, alarmOn)
    }

    private fun buildAlarmModes() {
        alarmModes.removeAllViews()
        listOf(
            TemperatureAlarm.Mode.MAX_ABOVE to R.string.alarm_mode_max,
            TemperatureAlarm.Mode.MIN_BELOW to R.string.alarm_mode_min,
        ).forEachIndexed { index, (mode, label) ->
            val selected = mode == alarmChoice
            val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                setText(label)
                textSize = 12f
                letterSpacing = 0.06f
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                if (selected) setTextColor(getColor(R.color.ff_accent))
                isClickable = true
                setOnClickListener {
                    alarmChoice = mode
                    alarm.mode = if (alarmOn) mode else TemperatureAlarm.Mode.OFF
                    prefs.edit().putString(PREF_ALARM_MODE, mode.name).apply()
                    buildAlarmModes()
                    refreshTopBar()
                }
            }
            alarmModes.addView(
                option,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (index > 0) marginStart = dp(8) },
            )
        }
        refreshAlarmSummary()
    }

    /** One frame's worth of alarm: decided here on the camera thread, sounded on the UI one. */
    private fun feedAlarm(frame: ThermalFrame) {
        if (alarm.mode == TemperatureAlarm.Mode.OFF) return
        val wasActive = alarm.active
        val e = Extremes.of(frame)
        val calibration = planck
        val sound = alarm.update(
            calibration.rawToCelsius(e.hotRaw), calibration.rawToCelsius(e.coldRaw),
            System.currentTimeMillis(),
        )
        if (sound || wasActive != alarm.active) {
            runOnUiThread {
                if (sound) beep()
                refreshTopBar()
            }
        }
    }

    private fun beep() {
        val generator = tone ?: runCatching {
            android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 90)
        }.getOrNull()?.also { tone = it }
        generator?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 400)
        buzz()
    }

    /**
     * Two pulses with the alarm's usage, so neither the touch-feedback strength nor
     * its switch turns them down. A haptic tick was tried first: it needs no
     * permission, but it could not be felt with the camera in hand.
     */
    private fun buzz() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager)
                .defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
        }
        if (!vibrator.hasVibrator()) return
        val effect = android.os.VibrationEffect.createWaveform(ALARM_BUZZ_MS, -1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(
                effect,
                android.os.VibrationAttributes.createForUsage(
                    android.os.VibrationAttributes.USAGE_ALARM,
                ),
            )
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(
                effect,
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                    .build(),
            )
        }
    }

    private fun buildIsothermShow() {
        isothermShow.removeAllViews()
        listOf(false to R.string.isotherm_show_green, true to R.string.isotherm_show_fusion)
            .forEachIndexed { index, (fusion, label) ->
                val selected = fusion == renderer.fusion
                val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                    setText(label)
                    textSize = 12f
                    gravity = Gravity.CENTER
                    minHeight = dp(40)
                    setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                    if (selected) setTextColor(getColor(R.color.ff_accent))
                    isClickable = true
                    setOnClickListener {
                        renderer.fusion = fusion
                        prefs.edit().putBoolean(PREF_FUSION, fusion).apply()
                        buildIsothermShow()
                    }
                }
                isothermShow.addView(
                    option,
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (index > 0) marginStart = dp(8) },
                )
            }
        isothermShow.visibility = if (isothermC == null) View.GONE else View.VISIBLE
    }

    private fun buildIsothermModes() {
        isothermModes.removeAllViews()
        listOf(
            IsothermMode.ABOVE to R.string.isotherm_mode_above,
            IsothermMode.BELOW to R.string.isotherm_mode_below,
            IsothermMode.BETWEEN to R.string.isotherm_mode_between,
        ).forEachIndexed { index, (mode, label) ->
            val selected = mode == isothermMode
            val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                setText(label)
                textSize = 12f
                letterSpacing = 0.06f
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                if (selected) setTextColor(getColor(R.color.ff_accent))
                isClickable = true
                setOnClickListener {
                    isothermMode = mode
                    prefs.edit().putString(PREF_ISOTHERM_MODE, mode.name).apply()
                    buildIsothermModes()
                    applyIsotherm()
                }
            }
            isothermModes.addView(
                option,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (index > 0) marginStart = dp(8) },
            )
        }
    }

    private fun refreshSpotLogSummary() {
        val log = spotLog
        spotLogSummary.text = if (log == null) getString(R.string.spot_log_off)
        else resources.getQuantityString(R.plurals.spot_log_on, log.rows, log.rows)
        findViewById<Switch>(R.id.spotLogSwitch).isChecked = log != null
    }

    private fun toggleSpotLog() {
        val log = spotLog
        if (log == null) {
            val now = Date()
            spotLogStartedAt = now
            spotLog = SpotLog(now.time, unit = tempUnit)
            trendBuffer.clear()
            trendSnapshot = null
            toast(getString(R.string.spot_log_started))
            refreshSpotLogSummary()
            return
        }
        spotLog = null
        refreshSpotLogSummary()
        if (log.rows == 0) {
            toast(getString(R.string.spot_log_empty))
            return
        }
        val name = "spots-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
            .format(spotLogStartedAt ?: Date()) + ".csv"
        val bytes = log.csv().toByteArray(Charsets.UTF_8)
        thread(name = "flir-save-log") {
            val message = try {
                getString(R.string.spot_log_saved, SnapshotSaver.saveBytes(this, bytes, name, "text/csv").displayPath)
            } catch (e: Exception) {
                Log.e(TAG, "spot log save failed", e)
                getString(R.string.save_failed, e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                toast(message)
                onLog(message)
            }
        }
    }

    // --- time-lapse ------------------------------------------------------------

    private fun buildTimelapseOptions() {
        timelapseOptions.removeAllViews()
        showMode(R.id.timelapseSwitch, R.id.timelapseParams, timelapse != null)
        listOf(1000L, 5000L, 30_000L, 60_000L).forEachIndexed { index, interval ->
            val selected = interval == timelapseInterval
            val option = TextView(this, null, 0, R.style.Ff_Mono).apply {
                text = getString(R.string.timelapse_every, (interval / 1000).toInt())
                textSize = 12f
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setBackgroundResource(if (selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                if (selected) setTextColor(getColor(R.color.ff_accent))
                isClickable = true
                setOnClickListener { pickTimelapseInterval(interval) }
            }
            timelapseOptions.addView(
                option,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (index > 0) marginStart = dp(6) },
            )
        }
        refreshTimelapseSummary()
    }

    private fun refreshTimelapseSummary() {
        val t = timelapse
        timelapseSummary.text = when {
            t == null -> getString(R.string.timelapse_off)
            t.full -> getString(R.string.timelapse_full, t.count)
            else -> resources.getQuantityString(R.plurals.timelapse_on, t.count, (t.intervalMillis / 1000).toInt(), t.count)
        }
    }

    private fun toggleTimelapse() {
        if (timelapse == null) startTimelapse() else stopTimelapse()
        buildTimelapseOptions()
    }

    private fun startTimelapse() {
        timelapseStartedAt = Date()
        timelapse = Timelapse(timelapseInterval)
        toast(getString(R.string.timelapse_started))
    }

    /** Stops the run and saves it, if it got far enough to be worth a file. */
    private fun stopTimelapse() {
        val running = timelapse ?: return
        timelapse = null
        if (running.worthSaving) saveTimelapse(running)
        else toast(getString(R.string.timelapse_too_short))
    }

    /**
     * A new interval for the next run. One that is recording is saved and restarted
     * at it, as before the switch: frames at two intervals would make a false film.
     */
    private fun pickTimelapseInterval(interval: Long) {
        if (interval == timelapseInterval) return
        timelapseInterval = interval
        prefs.edit().putLong(PREF_TIMELAPSE_INTERVAL, interval).apply()
        if (timelapse != null) {
            stopTimelapse()
            startTimelapse()
        }
        buildTimelapseOptions()
    }

    private fun saveTimelapse(t: Timelapse) {
        val frames = t.frames()
        val base = "timelapse-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(timelapseStartedAt ?: Date())
        val palette = renderer.palette
        val rotation = viewRotation
        val mirror = mirrored
        val conversion = planck
        val lepton = geometry?.versionLepton ?: ""
        toast(getString(R.string.timelapse_saving, frames.size))
        thread(name = "flir-timelapse") {
            val message = try {
                val gif = Timelapse.gif(frames, palette, rotation, mirror)
                val saved = SnapshotSaver.saveBytes(this, gif, "$base.gif", "image/gif")
                // Every frame's counts too, beside it in a folder of their own.
                val stamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
                for ((n, f) in frames.withIndex()) {
                    val pgm = RawCounts.encode(
                        f.width, f.height, f.raw, conversion,
                        mapOf(
                            "taken_at" to stamp.format(Date(f.takenAt)),
                            "rotation" to rotation.toString(),
                            "mirrored" to mirror.toString(),
                            "lepton" to lepton,
                            "timelapse_frame" to n.toString(),
                        ),
                    )
                    SnapshotSaver.saveBytes(
                        this, pgm, String.format(Locale.US, "%s-%04d.pgm", base, n),
                        RawCounts.MIME, "raw/$base",
                    )
                }
                getString(R.string.timelapse_saved, saved.displayPath)
            } catch (e: Exception) {
                Log.e(TAG, "time-lapse save failed", e)
                getString(R.string.save_failed, e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                toast(message)
                onLog(message)
            }
        }
    }

    private fun feedTimelapse(frame: ThermalFrame) {
        val t = timelapse ?: return
        if (t.offer(System.currentTimeMillis(), frame) && screen == Screen.SETTINGS) {
            runOnUiThread { refreshTimelapseSummary() }
        }
    }

    /** One row of the temperature log, if one is due. Camera thread. */
    private fun feedSpotLog(frame: ThermalFrame) {
        val log = spotLog ?: return
        val calibration = planck
        val spots = spotMeter.positions().map { calibration.rawToCelsius(frame.rawAt(it.u, it.v)) }
        val e = Extremes.of(frame)
        val added = log.offer(
            System.currentTimeMillis(), spots,
            calibration.rawToCelsius(e.hotRaw), calibration.rawToCelsius(e.coldRaw),
            calibration.emissivity,
        )
        if (added) {
            trendBuffer.add(calibration.rawToCelsius(e.hotRaw), calibration.rawToCelsius(e.coldRaw), spots)
            // Copied once a row, not once a frame: the graph only changes that often.
            trendSnapshot = trendBuffer.snapshot()
        }
        if (added && screen == Screen.SETTINGS) runOnUiThread { refreshSpotLogSummary() }
    }

    private fun refreshExtremesSummary() {
        extremesSummary.text = getString(if (showExtremes) R.string.extremes_on else R.string.extremes_off)
        findViewById<Switch>(R.id.extremesSwitch).isChecked = showExtremes
    }

    private fun extremeLabels(frame: ThermalFrame): List<ExtremeLabel> {
        val e = Extremes.of(frame)
        val calibration = planck
        return listOf(
            ExtremeLabel(e.cold.u, e.cold.v, hot = false, reading(calibration.rawToCelsius(e.coldRaw))),
            ExtremeLabel(e.hot.u, e.hot.v, hot = true, reading(calibration.rawToCelsius(e.hotRaw))),
        )
    }

    /**
     * Reads each spot off the frame. Done on the camera thread with the frame in
     * hand, so the numbers on screen belong to the picture under them rather than to
     * whatever frame happened to be current when the UI got round to drawing.
     */
    private fun spotLabels(frame: ThermalFrame): List<SpotLabel> {
        val calibration = planck
        val spots = spotMeter.positions()
        val celsius = spots.map { calibration.rawToCelsius(frame.rawAt(it.u, it.v)) }
        return spots.mapIndexed { index, spot ->
            val reading = reading(celsius[index])
            // Spot 1 is the reference: "how much hotter is this contact than that one".
            val text = if (showDelta && index > 0) {
                val d = celsius[index] - celsius[0]
                reading + " Δ" + (if (d < 0) "−" else "+") + dec(tempUnit.difference(abs(d)))
            } else {
                reading
            }
            SpotLabel(spot.u, spot.v, index + 1, text)
        }
    }

    private fun refreshLineSummary() {
        lineSummary.text = getString(if (showLine) R.string.line_on else R.string.line_off)
        findViewById<Switch>(R.id.lineSwitch).isChecked = showLine
    }

    /** The line's readings and profile, worked out with the frame in hand. */
    private fun lineLabel(frame: ThermalFrame): LineLabel? {
        if (!showLine) return null
        val calibration = planck
        val a = lineProfile.start
        val b = lineProfile.end
        val r = LineProfile.sample(frame.raw, frame.width, frame.height, a, b)
        val profile = FloatArray(r.samples.size) { calibration.rawToCelsius(r.samples[it]).toFloat() }
        val maxC = calibration.rawToCelsius(r.maxRaw)
        val minC = calibration.rawToCelsius(r.minRaw)
        return LineLabel(
            a, b,
            // Three lines like an area's: in one, the block was too wide to sit
            // beside an upright line in a portrait picture.
            getString(
                R.string.area_readings,
                reading(maxC), reading(calibration.rawToCelsius(r.meanRaw.roundToInt())), reading(minC),
            ),
            profile,
            "${dec(tempUnit.of(maxC))}°",
            "${dec(tempUnit.of(minC))}°",
        )
    }

    private fun refreshDeltaSummary() {
        deltaSummary.text = getString(if (showDelta) R.string.delta_on else R.string.delta_off)
        findViewById<Switch>(R.id.deltaSwitch).isChecked = showDelta
    }

    // --- snapshots ----------------------------------------------------------------

    /**
     * Captures the frame currently on screen and writes it to the gallery.
     *
     * Two files under one name: the card a person can read, and the sensor's own
     * pixels behind it. See [SnapshotCard] for why a bare thermal image is not worth
     * keeping on its own.
     *
     * The files are written once the user has added a note or declined to - see
     * [finishSnapshot] - or at once when the note is turned off in the settings. Everything read from the frame is read here, at the press,
     * so the files match what the user was looking at when they pressed the button
     * and the compositor's reused buffer is never read from another thread (no second
     * snapshot can start while the note sheet covers the shutter). Only the PNG
     * encoding and the write go to the background - compressing on the UI thread
     * would stutter the live view at the exact moment the user is holding the
     * camera still.
     */
    private fun saveSnapshot() {
        val frame = review ?: camera.lastFrame
        if (frame == null) {
            toast(getString(R.string.nothing_to_save))
            return
        }
        flash()
        val takenAt = Date()
        val name = SnapshotSaver.nameFor(takenAt)

        // A separate compositor because the live one is being written by the camera
        // thread; it only has to carry the same alignment.
        val thermal = renderer.snapshot(frame)
        snapshotCompositor.fovRatio = compositor.fovRatio
        snapshotCompositor.parallax = compositor.parallax
        snapshotCompositor.parallaxY = compositor.parallaxY
        // Read once, so the picture and the card's label cannot disagree if the
        // slider moves in between.
        val blend = blend
        val band = renderer.isotherm
        val fused = if (renderer.fusion && band != null) {
            snapshotCompositor.composeFusion(frame, renderer.maskCopy(frame, thermal, band))
        } else {
            null
        }
        val composed = fused ?: snapshotCompositor.compose(frame, thermal, blend) ?: thermal

        val scene = CardScene(
            picture = composed,
            rotation = viewRotation,
            mirrored = mirrored,
            spots = spotLabels(frame),
            palette = renderer.palette,
            window = currentWindow(),
            planck = planck,
            geometry = geometry,
            blend = blend,
            fused = fused != null,
            rangeFixed = rangeFixed,
            takenAt = takenAt,
            extremes = if (showExtremes) extremeLabels(frame) else emptyList(),
            areas = areaLabels(frame),
            line = lineLabel(frame),
            overlayNotes = overlayNotes(),
            unit = tempUnit,
        )
        // The thermal layer alone, not the composed one: the original is there to be
        // measured from later, and a visible-light mix is a picture, not a measurement.
        // The card already carries the mix, at a size worth looking at.
        val original = ViewTransform.orient(thermal, viewRotation, mirrored)
        // The measurement itself, in sensor orientation, with how to read it.
        val raw = frame.raw.copyOf()
        val countsMeta = mapOf(
            "taken_at" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(takenAt),
            "rotation" to viewRotation.toString(),
            "mirrored" to mirrored.toString(),
            "lepton" to (geometry?.versionLepton ?: ""),
        )
        val width = frame.width
        val height = frame.height
        val conversion = planck
        val counts = { note: String?, place: Fix? ->
            var meta = countsMeta
            if (note != null) meta = meta + ("note" to note)
            if (place != null) meta = meta + SnapshotPlace.countsMeta(place)
            RawCounts.encode(width, height, raw, conversion, meta)
        }
        // The frame's JPEG is its own copy already (FlirOneCamera copies it out of
        // the read buffer), so it can be kept as it is.
        val visible = frame.jpeg?.takeIf { it.isNotEmpty() }
        pendingSnapshot = PendingSnapshot(name, scene, original, counts, markupNow(), visible)
        // A fix that comes while the note is being typed still makes it onto this
        // shot; the shot itself never waits for one.
        if (placeOn) placeFinder.refresh()
        if (askNote) openNote() else finishSnapshot(null)
    }

    /**
     * The tools, isotherm and colouring as they are now, for the snapshot's markup
     * file. The scale window is the one on screen: the pinned ends as set, or the
     * automatic ones of this frame, to a hundredth of a degree.
     */
    private fun markupNow(): SnapshotMarkup {
        val window = currentWindow()
        val scale = when {
            rangeFixed -> ScaleMarkup(true, rangeLowC.toDouble(), rangeHighC.toDouble())
            window != null -> ScaleMarkup(
                false,
                hundredths(planck.rawToCelsius(window.lo.roundToInt())),
                hundredths(planck.rawToCelsius(window.hi.roundToInt())),
            )
            else -> null
        }
        return SnapshotMarkup(
            spots = spotMeter.positions(),
            areas = measureAreas.positions(),
            line = if (showLine) lineProfile.start to lineProfile.end else null,
            extremes = showExtremes,
            isotherm = IsothermMarkup(isothermOn, isothermMode, isothermAt, isothermC2, renderer.fusion),
            palette = renderer.palette,
            scale = scale,
            unit = tempUnit,
        )
    }

    private fun hundredths(c: Double): Double = Math.round(c * 100) / 100.0

    private fun openNote() {
        noteText.setText("")
        noteLayer.visibility = View.VISIBLE
        noteText.requestFocus()
        // After the layer is laid out: a keyboard asked for by a view not yet shown
        // is quietly refused.
        noteText.post {
            getSystemService(InputMethodManager::class.java)?.showSoftInput(noteText, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun typedNote(): String? = SnapshotNote.clean(noteText.text?.toString())

    /**
     * Writes the snapshot waiting for its note, with [note] or without one. The card
     * is drawn here, on the UI thread like before, because the note is on it.
     */
    private fun finishSnapshot(note: String?) {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(noteText.windowToken, 0)
        noteText.clearFocus()
        noteLayer.visibility = View.GONE
        val pending = pendingSnapshot ?: return
        pendingSnapshot = null
        val name = pending.name
        val fix = if (placeOn) placeFinder.current() else null
        val place = fix?.let(SnapshotPlace::format)
        val card = SnapshotCard.render(this, pending.scene.copy(note = note, place = place))
        val original = pending.original
        val counts = pending.counts(note, fix)
        // The place as rounded on the card and in the counts, so all files agree.
        val placeDegrees = fix?.let(SnapshotPlace::countsMeta)
            ?.let { it.getValue("latitude").toDouble() to it.getValue("longitude").toDouble() }
        val markup = pending.markup.copy(note = note, place = placeDegrees)
        val visible = pending.visible

        thread(name = "flir-save") {
            val message = try {
                val saved = SnapshotSaver.save(this, card, name, note = note, place = place)
                SnapshotSaver.saveRaw(this, original, name, note, place)
                SnapshotSaver.saveCounts(this, counts, name)
                SnapshotSaver.saveMarkup(this, markup, name)
                visible?.let { SnapshotSaver.saveVisible(this, it, name) }
                getString(R.string.saved_to, saved.displayPath)
            } catch (e: Exception) {
                Log.e(TAG, "snapshot save failed", e)
                getString(R.string.save_failed, e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                toast(message)
                onLog(message)
            }
        }
    }

    /** A saved frame is otherwise indistinguishable from a missed tap. */
    private fun flash() {
        flashView.animate().cancel()
        flashView.alpha = 0.5f
        flashView.animate().alpha(0f).setDuration(160).start()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    // --- small helpers ------------------------------------------------------------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun dec(value: Double, digits: Int = 1): String =
        if (value.isNaN()) getString(R.string.stat_none)
        else String.format(locale, "%.${digits}f", value)

    /** A reading on the picture, unit hard against the figure: "21.5°C". */
    private fun reading(celsius: Double): String = dec(tempUnit.of(celsius)) + tempUnit.symbol

    /** A temperature in a sentence: "12.3 °C". */
    private fun degrees(celsius: Double): String = "${dec(tempUnit.of(celsius))} ${tempUnit.symbol}"

    /**
     * A whole-degree setting in a sentence: "40 °C", or "104 °F" for the same one.
     * The sliders still step in whole °C, so in Fahrenheit they move by one or two
     * degrees a step; what is shown is the setting rounded, never a different one.
     */
    private fun wholeDegrees(celsius: Int?): String =
        if (celsius == null) getString(R.string.stat_none) else "${tempUnit.whole(celsius)} ${tempUnit.symbol}"

    /**
     * The phone's own locale, whatever language the app was switched to: the
     * unit goes with where someone lives, not with the language they read in.
     */
    private fun phoneLocale(): Locale = Resources.getSystem().configuration.locales[0]

    /** A share of the frame's width, signed: "+3.4". The string adds the % sign. */
    private fun percent(fraction: Double): String =
        (if (fraction < 0) "−" else "+") + String.format(locale, "%.1f", abs(fraction) * 100)

    /** The round choice mark of the lists, filled when [selected]. */
    private fun radio(selected: Boolean): View = FrameLayout(this).apply {
        setBackgroundResource(if (selected) R.drawable.bg_radio_on else R.drawable.bg_radio)
        addView(
            View(context).apply {
                if (selected) setBackgroundResource(R.drawable.bg_radio_dot)
            },
            FrameLayout.LayoutParams(dp(8), dp(8), Gravity.CENTER),
        )
    }

    private fun languageName(tag: String?): String =
        if (tag == null) getString(R.string.language_system) else AppLanguage.nativeName(tag)

    /** The phone's language first, then each translation under its own name. */
    private fun buildLanguageRows() {
        languageRows.removeAllViews()
        val current = AppLanguage.current(this, prefs)
        for (tag in listOf(null) + AppLanguage.TAGS) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                isClickable = true
                background = rippleBackground()
                setOnClickListener { pickLanguage(tag) }
            }
            row.addView(radio(tag == current), LinearLayout.LayoutParams(dp(20), dp(20)))
            row.addView(
                TextView(this, null, 0, R.style.Ff_RowTitle).apply { text = languageName(tag) },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
            )
            languageRows.addView(row)
            languageRows.addView(separator())
        }
    }

    /**
     * Back on the settings first, so the activity the new language recreates comes
     * back there (see onSaveInstanceState), not on this list or the live view.
     */
    private fun pickLanguage(tag: String?) {
        handleBack()
        if (tag == AppLanguage.current(this, prefs)) return
        if (AppLanguage.pick(this, prefs, tag)) recreate()
    }

    private fun separator(): View = View(this).apply {
        setBackgroundColor(getColor(R.color.ff_border))
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(1))
    }

    /** The theme's own touch feedback, for views built in code. */
    private fun rippleBackground(): android.graphics.drawable.Drawable? {
        val value = android.util.TypedValue()
        if (!theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)) return null
        return getDrawable(value.resourceId)
    }

    private fun paletteStrip(palette: Palette): GradientDrawable {
        val colours = IntArray(16) { palette.lut[it * 255 / 15] }
        return GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colours).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(1).toFloat()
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

    private fun metalSwatchDrawable(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(
            0xFF4A5560.toInt(), 0xFFC9D1D8.toInt(), 0xFFF4F6F8.toInt(),
            0xFF8E9BA6.toInt(), 0xFF3F4A54.toInt(),
        ),
    )

    /** minSdk-26-safe replacement for the version-33-deprecated Intent.getParcelableExtra(String). */
    private fun Intent.usbDeviceExtra(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
}
