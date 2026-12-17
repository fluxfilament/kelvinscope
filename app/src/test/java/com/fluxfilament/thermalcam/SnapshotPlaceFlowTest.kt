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
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.widget.ScrollView
import android.widget.Switch
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The place of a snapshot: off by default and silent while off, asked for only when
 * switched on, written to the card and the files when a fix is in hand, and left
 * out - without waiting - when there is none.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi")
class SnapshotPlaceFlowTest {

    private val written = linkedMapOf<Uri, ByteArrayOutputStream>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val locations get() = shadowOf(app.getSystemService(LocationManager::class.java))

    @Before
    fun setUp() {
        app.getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE).edit()
            .putBoolean("hintDragSpot", true)
            .putBoolean("hintDragArea", true)
            .putBoolean("hintDragLine", true)
            // The note sheet has its own tests; here the shutter saves at once.
            .putBoolean("askNote", false)
            .commit()
        val resolver = shadowOf(app.contentResolver)
        for (collection in listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Downloads.EXTERNAL_CONTENT_URI)) {
            for (id in 1..20) {
                val uri = Uri.withAppendedPath(collection, id.toString())
                resolver.registerOutputStreamSupplier(uri) { ByteArrayOutputStream().also { written[uri] = it } }
            }
        }
        locations.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        locations.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
    }

    private fun start(): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        FakeCamera.attach(activity, ScreenshotTest.scene())
        shadowOf(Looper.getMainLooper()).idle()
        return activity
    }

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** A fix [ageMs] old on the monotonic clock, at the Berlin TV tower. */
    private fun remember(provider: String, ageMs: Long, lat: Double = 52.520_81, lon: Double = 13.409_42) {
        val location = Location(provider).apply {
            latitude = lat
            longitude = lon
            time = System.currentTimeMillis() - ageMs
            elapsedRealtimeNanos = TimeUnit.MILLISECONDS.toNanos(SystemClock.elapsedRealtime() - ageMs)
        }
        locations.setLastKnownLocation(provider, location)
    }

    private fun MainActivity.placeSwitch() = findViewById<Switch>(R.id.placeSwitch)

    private fun MainActivity.tapPlace() {
        findViewById<View>(R.id.settingsButton).performClick()
        findViewById<View>(R.id.rowPlace).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun MainActivity.shoot(): List<ByteArray> {
        @Suppress("DEPRECATION")
        onBackPressed() // out of the settings
        findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        return files()
    }

    private fun files(): List<ByteArray> {
        val deadline = System.currentTimeMillis() + 10_000
        while (ShadowToast.getTextOfLatestToast()?.startsWith("Снимок сохранён") != true &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val toast = ShadowToast.getTextOfLatestToast()
        assertNotNull("nothing was saved", toast)
        assertTrue("save failed: $toast", toast.startsWith("Снимок сохранён"))
        return written.values.map { it.toByteArray() }.filter { it.isNotEmpty() }
    }

    private fun List<ByteArray>.pngs() = filter { it.size > 8 && it[1] == 'P'.code.toByte() && it[2] == 'N'.code.toByte() }
    private fun List<ByteArray>.counts() = single { it[0] == 'P'.code.toByte() && it[1] == '5'.code.toByte() }

    @Test
    fun offByDefault() {
        val a = start()
        a.findViewById<View>(R.id.settingsButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(a.placeSwitch().isChecked)
    }

    @Test
    fun offNeverAsksForThePlaceEvenWithThePermission() {
        // Granted before (another install, a test of the switch): still nothing while off.
        grant()
        remember(LocationManager.GPS_PROVIDER, ageMs = 1_000)
        val a = start()
        a.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val files = files()
        a.findViewById<View>(R.id.settingsButton).performClick()
        @Suppress("DEPRECATION")
        a.onBackPressed()
        shadowOf(Looper.getMainLooper()).idle()

        assertNull("asked for a permission", shadowOf(a).lastRequestedPermission)
        assertTrue("asked for positions", locations.locationUpdateListeners.isEmpty())
        for (png in files.pngs()) assertNull(PngText.read(png)[SnapshotPlace.PNG_KEY])
        assertNull(RawCounts.decode(files.counts()).meta["latitude"])
    }

    @Test
    fun switchingOnAsksForPreciseAndApproximate() {
        val a = start()
        a.tapPlace()
        val request = shadowOf(a).lastRequestedPermission
        assertNotNull("no permission asked for", request)
        assertArrayEquals(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            request.requestedPermissions,
        )
        assertTrue("the switch should show on while the dialog is up", a.placeSwitch().isChecked)
    }

    @Test
    fun aRefusalTurnsTheSwitchBackOff() {
        val a = start()
        a.tapPlace()
        val request = shadowOf(a).lastRequestedPermission
        a.onRequestPermissionsResult(
            request.requestCode, request.requestedPermissions,
            intArrayOf(PackageManager.PERMISSION_DENIED, PackageManager.PERMISSION_DENIED),
        )
        assertFalse(a.placeSwitch().isChecked)
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("Без точного местоположения"))
        assertFalse("remembered as on", start().placeSwitch().isChecked)
    }

    @Test
    fun approximateOnlyCountsAsARefusal() {
        val a = start()
        a.tapPlace()
        val request = shadowOf(a).lastRequestedPermission
        a.onRequestPermissionsResult(
            request.requestCode, request.requestedPermissions,
            intArrayOf(PackageManager.PERMISSION_DENIED, PackageManager.PERMISSION_GRANTED),
        )
        assertFalse(a.placeSwitch().isChecked)
    }

    @Test
    fun aFreshFixGoesOnTheCardAndIntoTheFiles() {
        val a = start()
        a.tapPlace()
        grant()
        val request = shadowOf(a).lastRequestedPermission
        a.onRequestPermissionsResult(
            request.requestCode, request.requestedPermissions,
            intArrayOf(PackageManager.PERMISSION_GRANTED, PackageManager.PERMISSION_GRANTED),
        )
        assertTrue(a.placeSwitch().isChecked)
        remember(LocationManager.GPS_PROVIDER, ageMs = 2 * 60_000)

        val files = a.shoot()
        val pngs = files.pngs()
        assertEquals(2, pngs.size)
        for (png in pngs) assertEquals("52.5208, 13.4094", PngText.read(png)[SnapshotPlace.PNG_KEY])
        val meta = RawCounts.decode(files.counts()).meta
        assertEquals("52.5208", meta["latitude"])
        assertEquals("13.4094", meta["longitude"])
        File("build/screenshots").apply { mkdirs() }.resolve("card-place-ru.png").writeBytes(pngs.maxBy { it.size })
    }

    @Test
    fun aFixThatArrivesAfterTheRequestIsUsed() {
        grant()
        app.getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE).edit().putBoolean("place", true).commit()
        val a = start()
        // Switched on and in front: a request for the current position is running.
        assertFalse(locations.locationUpdateListeners.isEmpty())
        val location = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = 55.755_76
            longitude = 37.617_34
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        locations.simulateLocation(location)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("the receiver was left on", locations.locationUpdateListeners.isEmpty())

        a.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        for (png in files().pngs()) assertEquals("55.7558, 37.6173", PngText.read(png)[SnapshotPlace.PNG_KEY])
    }

    @Test
    fun noFixMeansNoPlaceAndNoWaiting() {
        grant()
        app.getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE).edit().putBoolean("place", true).commit()
        // Remembered from an hour ago: the previous address, perhaps.
        remember(LocationManager.NETWORK_PROVIDER, ageMs = 60 * 60_000)
        val a = start()
        a.findViewById<View>(R.id.shutterButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        // Saved while the request is still running: the shot did not wait for it.
        val files = files()
        assertFalse(locations.locationUpdateListeners.isEmpty())
        for (png in files.pngs()) assertNull(PngText.read(png)[SnapshotPlace.PNG_KEY])
        assertNull(RawCounts.decode(files.counts()).meta["latitude"])
    }

    @Test
    fun theRequestGivesUpAfterTenSeconds() {
        grant()
        app.getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE).edit().putBoolean("place", true).commit()
        start()
        assertFalse(locations.locationUpdateListeners.isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(SnapshotPlace.TIMEOUT_MS, TimeUnit.MILLISECONDS)
        assertTrue(locations.locationUpdateListeners.isEmpty())
    }

    @Test
    fun aPermissionTakenBackTurnsTheSwitchOff() {
        grant()
        app.getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE).edit().putBoolean("place", true).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertTrue(controller.get().placeSwitch().isChecked)
        controller.pause()
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        controller.resume()
        assertFalse(controller.get().placeSwitch().isChecked)
        assertTrue(locations.locationUpdateListeners.isEmpty())
    }

    @Test
    fun theSettingIsShownForTheEye() {
        grant()
        app.getSharedPreferences("flir-one-viewer", Context.MODE_PRIVATE).edit().putBoolean("place", true).commit()
        val a = start()
        a.findViewById<View>(R.id.settingsButton).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val row = a.findViewById<View>(R.id.rowPlace)
        var top = 0
        var v: View = row
        while (v.parent !is ScrollView) {
            top += v.top
            v = v.parent as View
        }
        (v.parent as ScrollView).scrollTo(0, top + v.top - 300)
        shadowOf(Looper.getMainLooper()).idle()
        val root = a.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        root.draw(android.graphics.Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }.resolve("settings-place-ru.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
