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

import android.graphics.Bitmap

/**
 * The picture of a saved snapshot, coloured and with its photo over it as its markup
 * says. The snapshot screen and the report both draw through this, so a report shows
 * what the screen did.
 */
object SnapshotPainter {

    class Painted(
        /** In the sensor's orientation; the compositor's own bitmap when there is a photo in it. */
        val picture: Bitmap,
        /** Heat on the photo was drawn, and not only asked for. */
        val fused: Boolean,
        val blend: Blend,
        /** The photo says its size but does not decode. */
        val photoFailed: Boolean,
    )

    /** [renderer] comes with its palette, window and bands set. */
    fun paint(
        renderer: ThermalRenderer,
        compositor: Compositor,
        frame: ThermalFrame,
        band: IsothermBand?,
        fusion: Boolean,
        photo: PhotoMarkup,
        hasPhoto: Boolean,
        rotation: Int,
        mirrored: Boolean,
    ): Painted {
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
                renderer.fusion = false
                thermal = renderer.snapshot(frame)
            }
        }
        val blend = if (!hasPhoto || fused != null || photo.curtain == 0) Blend.THERMAL else Blend.of(photo.mix)
        val covered = fused ?: compositor.compose(frame, thermal, blend)
        if (covered != null && photo.curtain < 100) {
            compositor.uncover(covered, thermal, ViewTransform.rightOf(photo.curtain / 100f, rotation, mirrored))
        }
        return Painted(covered ?: thermal, fused != null, blend, covered == null && !blend.isThermal)
    }

    /** A scale's ends in counts, or null when they make no window. */
    fun window(planck: Planck, lowC: Double, highC: Double): ContrastRange? {
        val lo = planck.celsiusToRaw(lowC)
        val hi = planck.celsiusToRaw(highC)
        return if (lo.isNaN() || hi.isNaN() || hi <= lo) null else ContrastRange(lo.toFloat(), hi.toFloat())
    }
}
