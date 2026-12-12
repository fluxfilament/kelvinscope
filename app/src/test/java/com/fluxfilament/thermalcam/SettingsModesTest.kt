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
import android.widget.Switch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The settings' modes follow one rule: a switch says whether a mode is on, and what
 * it is set to shows only while it is on and survives it being turned off. Settings
 * saved before the switches existed still come back as they were.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w400dp-h860dp-port-xhdpi")
class SettingsModesTest {

    private fun prefs() = RuntimeEnvironment.getApplication()
        .getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE)

    private fun start(): MainActivity {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.findViewById<View>(R.id.settingsButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        return a
    }

    private fun MainActivity.on(switch: Int) = findViewById<Switch>(switch).isChecked
    private fun MainActivity.shown(params: Int) = findViewById<View>(params).visibility == View.VISIBLE
    private fun MainActivity.tap(row: Int) {
        findViewById<View>(row).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** row, switch, parameters */
    private val modes = listOf(
        Triple(R.id.rowAreas, R.id.areasSwitch, R.id.areaParams),
        Triple(R.id.rowTimelapse, R.id.timelapseSwitch, R.id.timelapseParams),
        Triple(R.id.rowIsotherm, R.id.isothermSwitch, R.id.isothermParams),
        Triple(R.id.rowAlarm, R.id.alarmSwitch, R.id.alarmParams),
        Triple(R.id.rowMoisture, R.id.moistureSwitch, R.id.moistureParams),
        Triple(R.id.rowInsulation, R.id.insulationSwitch, R.id.insulationParams),
    )

    @Test
    fun aFreshInstallHasEveryModeOffAndFolded() {
        val a = start()
        for ((_, switch, params) in modes) {
            assertFalse(a.on(switch))
            assertFalse(a.shown(params))
        }
    }

    @Test
    fun oldSettingsComeBackOnAsTheyWere() {
        prefs().edit()
            .putInt("areaCount", 3)
            .putInt("isothermC", 35)
            .putString("alarmMode", "MIN_BELOW")
            .putInt("moistureLimit", 80)
            .putInt("insulationIndex", 60)
            .commit()
        val a = start()
        for ((_, switch, params) in modes.filter { it.first != R.id.rowTimelapse }) {
            assertTrue(a.on(switch))
            assertTrue(a.shown(params))
        }
        val p = prefs()
        assertEquals(3, p.getInt("areaCount", 0))
        assertEquals(35, p.getInt("isothermC", 0))
    }

    @Test
    fun oldSettingsThatWereOffStayOff() {
        prefs().edit()
            .putInt("areaCount", 0)
            .putString("alarmMode", "OFF")
            .putInt("moistureLimit", 0)
            .putInt("insulationIndex", 0)
            .commit()
        val a = start()
        for ((_, switch, _) in modes) assertFalse(a.on(switch))
    }

    @Test
    fun offAndOnAgainKeepsWhatAModeWasSetTo() {
        prefs().edit()
            .putInt("areaCount", 3)
            .putInt("isothermC", 35)
            .putString("isothermMode", "BELOW")
            .putString("alarmMode", "MIN_BELOW")
            .putInt("alarmC", 5)
            .putInt("moistureLimit", 80)
            .putInt("insulationIndex", 60)
            .commit()
        val a = start()
        for ((row, switch, params) in modes.filter { it.first != R.id.rowTimelapse }) {
            a.tap(row)
            assertFalse(a.on(switch))
            assertFalse(a.shown(params))
        }
        val p = prefs()
        // Off, yet still set as before.
        assertEquals(3, p.getInt("areaCount", 0))
        assertEquals(35, p.getInt("isothermC", 0))
        assertEquals("BELOW", p.getString("isothermMode", null))
        assertEquals("MIN_BELOW", p.getString("alarmMode", null))
        assertEquals(5, p.getInt("alarmC", 0))
        assertEquals(80, p.getInt("moistureLimit", 0))
        assertEquals(60, p.getInt("insulationIndex", 0))

        // And it survives a restart: the switches now say "off" on their own.
        val b = start()
        for ((row, switch, params) in modes.filter { it.first != R.id.rowTimelapse }) {
            assertFalse(b.on(switch))
            b.tap(row)
            assertTrue(b.on(switch))
            assertTrue(b.shown(params))
        }
        assertEquals(35, prefs().getInt("isothermC", 0))
        assertEquals(80, prefs().getInt("moistureLimit", 0))
    }

    @Test
    fun aTimelapseRunsAtTheIntervalLastPicked() {
        prefs().edit().putLong("timelapseInterval", 30_000L).commit()
        val a = start()
        a.tap(R.id.rowTimelapse)
        assertTrue(a.on(R.id.timelapseSwitch))
        assertTrue(a.shown(R.id.timelapseParams))
        a.tap(R.id.rowTimelapse)
        assertFalse(a.on(R.id.timelapseSwitch))
        assertEquals(30_000L, prefs().getLong("timelapseInterval", 0))
    }

    @Test
    fun theSteppersMoveExactlyOneDegreeAndStopAtTheEnds() {
        prefs().edit().putInt("isothermC", 35).commit()
        val a = start()
        val seek = a.findViewById<SeekBar>(R.id.isothermSeek)
        val row = seek.parent as ViewGroup
        val minus = row.getChildAt(0)
        val plus = row.getChildAt(2)
        plus.performClick()
        assertEquals(36, prefs().getInt("isothermC", 0))
        minus.performClick()
        minus.performClick()
        assertEquals(34, prefs().getInt("isothermC", 0))
        seek.progress = seek.max
        plus.performClick()
        assertEquals(seek.max, seek.progress)
        seek.progress = 0
        minus.performClick()
        assertEquals(0, seek.progress)
    }

    @Test
    fun noShutterBeforeAFrame() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertFalse(a.findViewById<View>(R.id.shutterButton).isEnabled)
        assertFalse(a.findViewById<View>(R.id.lockButton).isEnabled)
        FakeCamera.attach(a, ScreenshotTest.scene())
        assertTrue(a.findViewById<View>(R.id.shutterButton).isEnabled)
        assertTrue(a.findViewById<View>(R.id.lockButton).isEnabled)
    }

    @Test
    fun noShutterOnceTheCameraIsUnplugged() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        FakeCamera.attach(a, ScreenshotTest.scene())
        FakeCamera.detach(a)
        // The last frame is still on screen, veiled, but it is not a picture to save.
        assertFalse(a.findViewById<View>(R.id.shutterButton).isEnabled)
        assertFalse(a.findViewById<View>(R.id.lockButton).isEnabled)
        FakeCamera.attach(a, ScreenshotTest.scene())
        assertTrue(a.findViewById<View>(R.id.shutterButton).isEnabled)
        assertTrue(a.findViewById<View>(R.id.lockButton).isEnabled)
    }

    @Test
    fun turningTheLineOnSaysItCanBeDraggedOnTheWayBack() {
        prefs().edit().putBoolean("hintDragSpot", true).putBoolean("hintDragArea", true).commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        FakeCamera.attach(a, ScreenshotTest.scene())
        val hint = a.findViewById<android.widget.TextView>(R.id.dragHint)
        assertEquals(View.GONE, hint.visibility)
        a.findViewById<View>(R.id.settingsButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        a.tap(R.id.rowLine)
        a.findViewById<View>(R.id.settingsBack).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, hint.visibility)
        assertEquals(a.getString(R.string.hint_drag_line), hint.text.toString())
    }

    @Test
    fun theDragHintIsSaidOnceAndThenNever() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val hint = a.findViewById<android.widget.TextView>(R.id.dragHint)
        assertEquals(View.GONE, hint.visibility)
        FakeCamera.attach(a, ScreenshotTest.scene())
        assertEquals(View.VISIBLE, hint.visibility)
        assertEquals(a.getString(R.string.hint_drag_spot), hint.text.toString())
        assertTrue(prefs().getBoolean("hintDragSpot", false))

        val b = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        FakeCamera.attach(b, ScreenshotTest.scene())
        assertEquals(View.GONE, b.findViewById<View>(R.id.dragHint).visibility)
    }
}
