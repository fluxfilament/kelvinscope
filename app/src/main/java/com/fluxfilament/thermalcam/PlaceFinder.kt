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
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * Asks the phone where it is, through the platform's own [LocationManager]: no Play
 * Services, which an F-Droid phone may not have. Whatever providers are switched on
 * (GPS, network, the platform's fused one) are asked at once, and the first answer
 * is kept.
 *
 * Nothing happens unless the caller has checked that the user turned the place on:
 * this class only checks the permission, so a revoked one fails quietly instead of
 * throwing.
 */
class PlaceFinder(context: Context) {

    private val app = context.applicationContext
    private val manager = app.getSystemService(LocationManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    /** The newest fix this finder was handed. */
    private var latest: Fix? = null

    private val listeners = mutableListOf<LocationListener>()
    private val timeout = Runnable { stop() }

    fun granted(): Boolean =
        app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Whether a request for the current position is running. */
    val searching: Boolean get() = listeners.isNotEmpty()

    /**
     * Starts one request for the current position, for at most
     * [SnapshotPlace.TIMEOUT_MS], unless one is running or a fix less than
     * [FRESH_ENOUGH_MS] old is already in hand: the receiver is not kept on for
     * every press of the shutter.
     */
    @SuppressLint("MissingPermission") // checked by granted(); a revoke in between is caught
    fun refresh() {
        if (manager == null || !granted() || searching) return
        latest?.let { if (now() - it.elapsedMs < FRESH_ENOUGH_MS) return }
        val providers = try {
            manager.getProviders(true).filter { it != LocationManager.PASSIVE_PROVIDER }
        } catch (e: SecurityException) {
            return
        }
        for (provider in providers) {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    take(location)
                    stop()
                }
                // Needed below API 30, where these have no default bodies.
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
            }
            try {
                manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                listeners += listener
            } catch (e: Exception) {
                // SecurityException after a revoke, IllegalArgumentException for a
                // provider that went away: either way, this one gives no fix.
                Log.w(TAG, "no location from $provider", e)
            }
        }
        if (searching) main.postDelayed(timeout, SnapshotPlace.TIMEOUT_MS)
    }

    /** Stops a running request. A fix already in hand stays. */
    fun stop() {
        main.removeCallbacks(timeout)
        if (manager != null) for (listener in listeners) manager.removeUpdates(listener)
        listeners.clear()
    }

    /**
     * The fix for a snapshot taken now, or null for "no place": the newest of what
     * this finder was handed and what any provider still remembers, if it is at most
     * [SnapshotPlace.MAX_AGE_MS] old. Never waits.
     */
    @SuppressLint("MissingPermission") // checked by granted(); a revoke in between is caught
    fun current(): Fix? {
        if (manager == null || !granted()) return null
        val remembered = try {
            manager.getProviders(false).map { manager.getLastKnownLocation(it)?.let(::fixOf) }
        } catch (e: SecurityException) {
            emptyList()
        }
        return SnapshotPlace.pick(remembered + latest, now())
    }

    private fun take(location: Location) {
        val fix = fixOf(location)
        if (latest.let { it == null || fix.elapsedMs >= it.elapsedMs }) latest = fix
    }

    private fun now(): Long = SystemClock.elapsedRealtime()

    private fun fixOf(location: Location) =
        Fix(location.latitude, location.longitude, location.elapsedRealtimeNanos / 1_000_000)

    private companion object {
        const val TAG = "PlaceFinder"

        /** A fix this new is used as is, without asking the receiver again. */
        const val FRESH_ENOUGH_MS = 60_000L
    }
}
