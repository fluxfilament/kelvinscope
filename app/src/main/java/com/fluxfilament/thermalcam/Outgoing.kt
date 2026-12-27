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
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri

/** Hands a file to another app, which may read that one file and nothing else. */
object Outgoing {

    fun send(activity: Activity, name: String, uri: Uri, type: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(type)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The grant goes with the clip; the chooser hands on only what is in it.
        send.clipData = ClipData.newRawUri(name, uri)
        activity.startActivity(Intent.createChooser(send, null))
    }

    /** False when nothing on the phone opens a [type]. */
    fun view(activity: Activity, name: String, uri: Uri, type: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        view.clipData = ClipData.newRawUri(name, uri)
        return try {
            activity.startActivity(view)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
