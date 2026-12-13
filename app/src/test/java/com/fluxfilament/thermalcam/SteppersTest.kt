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
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The - and + beside sliders: drawn, not typed; on the alignment sliders too, a
 * tenth of a percent a step; and whatever sits under a slider stays under it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
class SteppersTest {

    private fun prefs() = RuntimeEnvironment.getApplication()
        .getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE)

    private fun start(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private fun MainActivity.tap(id: Int) {
        findViewById<View>(id).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun stepper(seek: SeekBar, index: Int) = (seek.parent as ViewGroup).getChildAt(index)

    @Test
    fun theStepButtonsAreDrawings() {
        val a = start()
        val seek = a.findViewById<SeekBar>(R.id.emissivitySeek)
        assertTrue(stepper(seek, 0) is ImageView)
        assertTrue(stepper(seek, 2) is ImageView)
    }

    @Test
    fun offsetStepsATenthOfAPercentAndBothSlidersFollow() {
        val a = start()
        a.tap(R.id.settingsButton)
        a.tap(R.id.rowFov)
        val fovAlign = a.findViewById<SeekBar>(R.id.fovAlignSeek)
        stepper(fovAlign, 2).performClick()
        assertEquals("Offset +3.5 %", a.findViewById<TextView>(R.id.fovAlignLabel).text.toString())
        assertEquals(0.035f, prefs().getFloat("parallax", 0f), 1e-6f)
        assertEquals(fovAlign.progress, a.findViewById<SeekBar>(R.id.alignSeek).progress)
        stepper(a.findViewById(R.id.fovShiftSeek), 0).performClick()
        assertEquals("Across −0.1 %", a.findViewById<TextView>(R.id.fovShiftLabel).text.toString())
        stepper(a.findViewById(R.id.fovSeek), 0).performClick()
        assertEquals(Compositor.DEFAULT_FOV_RATIO - 0.01f, prefs().getFloat("fovRatio", 0f), 1e-6f)
    }

    @Test
    fun theAlignmentRowsLineUp() {
        val a = start()
        a.tap(R.id.settingsButton)
        a.tap(R.id.rowFov)
        val align = a.findViewById<View>(R.id.fovAlignLabel)
        val shift = a.findViewById<View>(R.id.fovShiftLabel)
        assertEquals(align.width, shift.width)
    }

    @Test
    fun theEmissivityMarksSitUnderTheSlider() {
        val a = start()
        a.tap(R.id.settingsButton)
        a.tap(R.id.rowEmissivity)
        val seek = a.findViewById<SeekBar>(R.id.emissivitySeek)
        val row = seek.parent as View
        val marks = a.findViewById<View>(R.id.emissivityMarks)
        assertEquals(row.left + seek.left, marks.left)
        assertEquals(row.left + seek.right, marks.right)
    }

    /** Each preset's mark is centred on the thumb when the slider stands at it. */
    @Test
    fun theEmissivityMarksPointAtTheThumb() {
        val a = start()
        a.tap(R.id.settingsButton)
        a.tap(R.id.rowEmissivity)
        val seek = a.findViewById<SeekBar>(R.id.emissivitySeek)
        val marks = a.findViewById<ViewGroup>(R.id.emissivityMarks)
        val seekAt = IntArray(2).also(seek::getLocationInWindow)[0]
        val marksAt = IntArray(2).also(marks::getLocationInWindow)[0]
        val labels = (0 until marks.childCount).map { marks.getChildAt(it) as TextView }
        assertEquals(4, labels.size)
        for (label in labels) {
            seek.progress = (label.text.toString().toDouble() * 100).roundToInt()
            shadowOf(Looper.getMainLooper()).idle()
            val thumb = seekAt + seek.paddingLeft - seek.thumbOffset + seek.thumb.bounds.centerX()
            val mark = marksAt + label.left + label.width / 2
            assertTrue("${label.text}: mark at $mark, thumb at $thumb", abs(mark - thumb) <= 1)
        }
    }

    @Test
    fun theRangeSheetWritesItsFiguresOneWay() {
        val a = start()
        FakeCamera.attach(a, ScreenshotTest.scene())
        a.tap(R.id.rangeHighButton)
        assertEquals("−20°C", a.findViewById<TextView>(R.id.sheetMin).text.toString())
        assertEquals("150°C", a.findViewById<TextView>(R.id.sheetMax).text.toString())
        val value = a.findViewById<TextView>(R.id.sheetValue).text.toString()
        assertTrue(value, value.endsWith("°C") && !value.contains(' '))
    }

    @Test
    fun rotationIsSetWithTheCameraAlignment() {
        val a = start()
        val rotation = a.findViewById<View>(R.id.rotationOptions)
        val list = rotation.parent as ViewGroup
        val header = (0 until list.childCount).map { list.getChildAt(it) }
            .first { it is TextView && it.text.toString().equals(a.getString(R.string.section_alignment), ignoreCase = true) }
        val fov = a.findViewById<View>(R.id.rowFov)
        assertTrue(list.indexOfChild(header) < list.indexOfChild(rotation))
        assertTrue(list.indexOfChild(rotation) < list.indexOfChild(fov))
    }
}
