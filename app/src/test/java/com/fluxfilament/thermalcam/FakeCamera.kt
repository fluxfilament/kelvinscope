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

import android.os.Looper
import org.robolectric.Shadows.shadowOf

/**
 * A FLIR ONE that streams without being there, for pictures of the live screen.
 *
 * [MainActivity] decides whether to explain an empty picture from two things: whether
 * its [FlirOneCamera] is running and whether the sensor's geometry has arrived. This
 * sets the first by reflection - no USB device, no worker thread - and reports the
 * second, then hands frames in through the same listener calls the camera thread
 * would make. `main` gets no test hook, so the app on a phone is unchanged.
 *
 * The reflection names the private fields `MainActivity.camera`,
 * `FlirOneCamera.running` and the backing field of `FlirOneCamera.lastFrame`. A
 * rename fails here with NoSuchFieldException, naming the field, rather than quietly
 * bringing the "no camera" hint back.
 */
object FakeCamera {

    private fun camera(activity: MainActivity): FlirOneCamera =
        MainActivity::class.java.getDeclaredField("camera")
            .apply { isAccessible = true }
            .get(activity) as FlirOneCamera

    fun attach(activity: MainActivity, first: ThermalFrame) {
        val camera = camera(activity)
        FlirOneCamera::class.java.getDeclaredField("running")
            .apply { isAccessible = true }
            .setBoolean(camera, true)
        // The log screen keeps whatever the camera thread reported. The activity has
        // already logged that no camera is attached, so say plainly what replaced it.
        activity.onLog("Test camera: ${first.width}x${first.height} synthetic frames, no USB device.")
        activity.onGeometry(SledInfo(first.width, first.height, versionLepton = null, bigEndianThermal = false))
        activity.onLog("first frame status: ${first.status.raw}")
        frame(activity, first)
        // The real camera reports stats once frames are flowing; the range readouts
        // under the picture only fill in after a frame has set the contrast window.
        activity.onStats(
            FlirOneCamera.Stats(
                frames = 1_200,
                droppedFfc = 4,
                resyncs = 0,
                fps = 8.7,
                rawMin = first.min,
                rawMax = first.max,
                rawCenter = first.raw[first.raw.size / 2 + first.width / 2],
            )
        )
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * The camera unplugged: [FlirOneCamera.stop] clears `running` and the worker's
     * last word is [MainActivity.onStopped]. The last frame stays on screen, veiled.
     */
    fun detach(activity: MainActivity) {
        val camera = camera(activity)
        FlirOneCamera::class.java.getDeclaredField("running")
            .apply { isAccessible = true }
            .setBoolean(camera, false)
        activity.onStopped("stopped")
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * One frame, as the camera thread would deliver it, with its repaint run. The
     * camera keeps it as its last frame first, as the real one does: that is what
     * the shutter saves.
     */
    fun frame(activity: MainActivity, frame: ThermalFrame) {
        FlirOneCamera::class.java.getDeclaredField("lastFrame")
            .apply { isAccessible = true }
            .set(camera(activity), frame)
        activity.onFrame(frame)
        shadowOf(Looper.getMainLooper()).idle()
    }
}
