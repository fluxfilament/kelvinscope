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
import android.widget.SeekBar
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The emissivity screen marks the row that was picked, not every row with the same
 * value, and remembers it across launches until the slider is moved by hand.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
class EmissivityMarkTest {

    private fun prefs() = RuntimeEnvironment.getApplication()
        .getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun start(): MainActivity {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.findViewById<View>(R.id.settingsButton).performClick()
        idle()
        a.findViewById<View>(R.id.rowEmissivity).performClick()
        idle()
        return a
    }

    private fun MainActivity.rows(): List<View> =
        listOf(R.id.presetRows, R.id.materialRows).flatMap { id ->
            val group = findViewById<ViewGroup>(id)
            (0 until group.childCount).map { group.getChildAt(it) }.filter { it.tag is String }
        }

    private fun MainActivity.marked(): List<String> =
        rows().filter { it.isSelected }.map { it.tag as String }

    private fun MainActivity.pick(key: String) {
        rows().first { it.tag == key }.performClick()
        idle()
    }

    @Test
    fun pickingWoodMarksOnlyWoodNotCircuitBoard() {
        val a = start()
        a.pick("material:pcb")
        assertEquals(listOf("material:pcb"), a.marked())
        a.pick("material:wood")
        assertEquals(listOf("material:wood"), a.marked())
    }

    @Test
    fun pickingTapeDoesNotLightTheMattePreset() {
        val a = start()
        a.pick("material:tape")
        assertEquals(listOf("material:tape"), a.marked())
    }

    @Test
    fun thePickSurvivesARestart() {
        start().pick("material:wood")
        assertEquals(listOf("material:wood"), start().marked())
    }

    @Test
    fun movingTheSliderByHandMarksNothingEvenOnAMaterialsValue() {
        val a = start()
        a.pick("material:wood")
        // Down and back up with -/+ lands on 0.90 again, now as the user's own value.
        val plus = a.findViewById<SeekBar>(R.id.emissivitySeek).let { seek ->
            val row = seek.parent as ViewGroup
            row.getChildAt(0).performClick()
            idle()
            row.getChildAt(2)
        }
        plus.performClick()
        idle()
        assertEquals(90, a.findViewById<SeekBar>(R.id.emissivitySeek).progress)
        assertEquals(emptyList<String>(), a.marked())
        assertEquals(emptyList<String>(), start().marked())
    }

    @Test
    fun aFreshInstallMarksTheMattePreset() {
        assertEquals(listOf("preset:matte"), start().marked())
    }

    @Test
    fun settingsFromBeforeTheKeyMarkNothing() {
        prefs().edit().putFloat("emissivity", 0.90f).commit()
        val a = start()
        assertEquals(90, a.findViewById<SeekBar>(R.id.emissivitySeek).progress)
        assertEquals(emptyList<String>(), a.marked())
    }
}
