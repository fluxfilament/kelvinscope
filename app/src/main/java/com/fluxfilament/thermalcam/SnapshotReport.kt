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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.text.format.DateFormat
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Saved snapshots as one HTML file: the pictures, the visible photos and the readings
 * in tables, for someone without the app.
 *
 * Everything is inside the file and its own security policy forbids it to fetch
 * anything, so it reads the same offline, from a mail or years later. It is complete on
 * paper and with scripts off; the one script only shows the temperature under a pointer.
 *
 * Text comes from notes and titles people type, so all of it goes through [escape].
 */
class SnapshotReport(
    private val context: Context,
    private val unit: TempUnit,
    private val title: String,
    /** The coordinates are a street address: only when the user has said so. */
    private val withPlace: Boolean,
    /** The visible photos beside the thermal pictures; one mixed into a picture stays in it. */
    private val withPhotos: Boolean,
    private val version: String,
) {
    private val locale: Locale = context.uiLocale()

    /** One snapshot worked out: what the summary on top needs, and its own part of the page. */
    private class Part(val name: String, val taken: String, val max: String, val min: String, val html: String)

    /**
     * Writes the report on [count] snapshots, each read by [open] only when its turn
     * comes: a photo and a frame at a time are held, not all of them.
     */
    fun write(count: Int, out: Writer, open: (Int) -> OpenedSnapshot) {
        val parts = List(count) { part(it + 1, open(it)) }
        out.write("<!DOCTYPE html>\n<html lang=\"${escape(locale.toLanguageTag())}\">\n<head>\n<meta charset=\"utf-8\">\n")
        out.write(
            "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data:; " +
                "style-src 'unsafe-inline'; script-src 'unsafe-inline'\">\n",
        )
        out.write("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        out.write("<title>${escape(title)}</title>\n<style>$STYLE</style>\n</head>\n<body>\n<h1>${escape(title)}</h1>\n")
        if (parts.size > 1) out.write(summary(parts))
        for (part in parts) out.write(part.html)
        out.write("<footer><p>${text(R.string.report_method)}</p>")
        out.write("<p>${text(R.string.report_made, version, date(Date()))}</p></footer>\n")
        out.write("<script>$SCRIPT</script>\n</body>\n</html>\n")
    }

    private fun summary(parts: List<Part>): String = buildString {
        append("<table class=\"summary\"><thead><tr>")
        for (head in listOf(R.string.report_snapshot, R.string.report_taken, R.string.report_max, R.string.report_min)) {
            append("<th>${text(head)}</th>")
        }
        append("</tr></thead><tbody>\n")
        parts.forEachIndexed { i, p ->
            append("<tr><td><a href=\"#s${i + 1}\">${p.name}</a></td><td>${p.taken}</td><td>${p.max}</td><td>${p.min}</td></tr>\n")
        }
        append("</tbody></table>\n")
    }

    private fun part(number: Int, s: OpenedSnapshot): Part {
        val counts = s.counts
        val frame = ThermalFrame(
            counts.width, counts.height, counts.raw, counts.raw.min(), counts.raw.max(), FrameStatus("{}"), s.visible,
        )
        val markup = s.markup ?: SnapshotMarkup(note = counts.meta["note"])
        val planck = s.edited
        val rotation = counts.meta["rotation"]?.toIntOrNull() ?: ViewTransform.DEFAULT_ROTATION
        val mirrored = counts.meta["mirrored"]?.toBooleanStrictOrNull() ?: false
        val r = Readings(context, planck, unit, locale)
        val extremes = r.extremes(frame)
        val photo = markup.photo ?: PhotoMarkup(0, fov = Compositor.DEFAULT_FOV_RATIO, offset = Compositor.DEFAULT_PARALLAX, across = 0f)
        val compositor = Compositor()
        val photoPicture = photoPicture(compositor, frame, photo, rotation, mirrored)
        val scene = scene(s, frame, markup, planck, photo, compositor, photoPicture != null, rotation, mirrored, r, extremes)

        val name = "$number. " + (markup.note ?: context.getString(R.string.report_snapshot))
        val taken = s.takenAt?.let(::date) ?: context.getString(R.string.stat_none)
        val html = buildString {
            append("<section id=\"s$number\">\n<h2>${escape(name)}</h2>\n<p class=\"when\">${escape(taken)}")
            if (withPlace) s.place?.let { append(" · ${escape(it)}") }
            append("</p>\n")
            val turned = temperatures(frame, planck, rotation, mirrored)
            val photoBeside = photoPicture?.takeIf { withPhotos }
            // Where no photo is, the readings go beside the picture; on a phone, under it.
            append(if (photoBeside == null) "<div class=\"alone\">\n" else "<div>\n")
            append("<div class=\"shot\" data-w=\"${turned.width}\" data-t=\"${turned.text}\" ")
            append("data-unit=\"${unit.symbol}\" data-point=\"${String.format(locale, "%.1f", 0.0)[1]}\">\n<div class=\"pics\">\n")
            // Drawn blocks compress best as PNG; with a photo mixed in, that would be a megabyte.
            val plain = scene.blend.isThermal && !scene.fused
            figure(SnapshotCard.picture(context, scene), plain, R.string.report_heat, scale(scene, r))
            photoBeside?.let { figure(it, false, R.string.report_photo, "") }
            append("</div>\n<p class=\"hint\">${text(R.string.report_point)}</p>\n</div>\n<div class=\"readings\">\n")
            append(tables(frame, markup, planck, r, extremes))
            append("<p class=\"settings\">${escape(settings(scene, r).joinToString(" · "))}</p>\n</div>\n</div>\n</section>\n")
        }
        return Part(escape(name), escape(taken), extremes.first { it.hot }.text, extremes.first { !it.hot }.text, html)
    }

    private fun scene(
        s: OpenedSnapshot, frame: ThermalFrame, markup: SnapshotMarkup, planck: Planck, photo: PhotoMarkup,
        compositor: Compositor, hasPhoto: Boolean, rotation: Int, mirrored: Boolean, r: Readings, extremes: List<ExtremeLabel>,
    ): CardScene {
        val isotherm = markup.isotherm?.takeIf { it.on }?.let { Isotherm(it.mode, it.c, it.secondC) }
        val band = isotherm?.rawBand(planck::celsiusToRaw)
        val window = markup.scale?.let { SnapshotPainter.window(planck, it.lowC, it.highC) }
            ?: ContrastRange(frame.min.toFloat(), frame.max.toFloat())
        val renderer = ThermalRenderer().apply {
            palette = markup.palette
            fixedRange = window
            this.isotherm = band
        }
        val painted = SnapshotPainter.paint(
            renderer, compositor, frame, band, markup.isotherm?.fusion == true && hasPhoto, photo, hasPhoto, rotation, mirrored,
        )
        return CardScene(
            picture = painted.picture,
            rotation = rotation,
            mirrored = mirrored,
            spots = r.spots(frame, markup.spots, delta = false),
            palette = markup.palette,
            window = window,
            planck = planck,
            geometry = SledInfo(frame.width, frame.height, s.counts.meta["lepton"]?.takeIf { it.isNotEmpty() }, bigEndianThermal = false),
            blend = painted.blend,
            fused = painted.fused,
            rangeFixed = markup.scale?.fixed ?: false,
            takenAt = s.takenAt ?: Date(),
            extremes = if (markup.extremes) extremes else emptyList(),
            areas = r.areas(frame, markup.areas),
            line = markup.line?.let { (a, b) -> r.line(frame, a, b) },
            unit = unit,
            isotherm = isotherm,
        )
    }

    /** The part of the visible photo that the heat picture covers, turned and lined up like it. */
    private fun photoPicture(
        compositor: Compositor, frame: ThermalFrame, photo: PhotoMarkup, rotation: Int, mirrored: Boolean,
    ): Bitmap? {
        val vis = compositor.decodeVisible(frame) ?: return null
        compositor.fovRatio = photo.fov
        compositor.parallax = photo.offset
        compositor.parallaxY = photo.across
        val w = frame.width * PHOTO_SCALE
        val h = frame.height * PHOTO_SCALE
        val turned = rotation % 180 != 0
        val out = Bitmap.createBitmap(if (turned) h else w, if (turned) w else h, Bitmap.Config.ARGB_8888)
        val place = compositor.visibleMatrix(vis, w, h)
        place.postConcat(
            ViewTransform.matrixFor(
                w.toFloat(), h.toFloat(), out.width.toFloat(), out.height.toFloat(), rotation, mirrored, Matrix(),
            ),
        )
        Canvas(out).apply {
            drawColor(Color.BLACK)
            drawBitmap(vis, place, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return out
    }

    private class Temperatures(val width: Int, val text: String)

    /**
     * What a spot would read at every pixel, in tenths of a degree, row by row as seen;
     * "x" where the counts give no temperature.
     */
    private fun temperatures(frame: ThermalFrame, planck: Planck, rotation: Int, mirrored: Boolean): Temperatures {
        val means = IntArray(frame.raw.size) {
            frame.rawAt((it % frame.width + 0.5f) / frame.width, (it / frame.width + 0.5f) / frame.height)
        }
        val o = RawCounts.orient(means, frame.width, frame.height, rotation, mirrored)
        val text = o.raw.joinToString(" ") {
            val c = planck.rawToCelsius(it)
            if (c.isNaN()) "x" else (unit.of(c) * 10).roundToInt().toString()
        }
        return Temperatures(o.width, text)
    }

    private fun StringBuilder.figure(picture: Bitmap, lossless: Boolean, caption: Int, under: String) {
        val bytes = ByteArrayOutputStream()
        val format = if (lossless) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        picture.compress(format, JPEG_QUALITY, bytes)
        val type = if (lossless) "png" else "jpeg"
        append("<figure><figcaption>${text(caption)}</figcaption><div class=\"pic\"><img alt=\"${text(caption)}\" width=\"${picture.width}\" height=\"${picture.height}\" ")
        append("src=\"data:image/$type;base64,")
        append(Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP))
        append("\"><i></i></div>$under</figure>\n")
    }

    private fun scale(scene: CardScene, r: Readings): String {
        val window = scene.window ?: return ""
        val stops = (0..16).joinToString(",") { String.format(Locale.ROOT, "#%06x", scene.palette.lut[it * 255 / 16] and 0xFFFFFF) }
        val lo = r.reading(scene.planck.rawToCelsius(window.lo.toInt()))
        val hi = r.reading(scene.planck.rawToCelsius(window.hi.toInt()))
        return "<div class=\"scale\"><span>$lo</span><b style=\"background:linear-gradient(90deg,$stops)\"></b><span>$hi</span></div>"
    }

    private fun tables(
        frame: ThermalFrame, markup: SnapshotMarkup, planck: Planck, r: Readings, extremes: List<ExtremeLabel>,
    ): String = buildString {
        fun reading(raw: Int) = r.reading(planck.rawToCelsius(raw))
        fun heads(vararg names: Int) {
            append("<table><thead><tr><th></th>")
            for (name in names) append("<th>${text(name)}</th>")
            append("</tr></thead><tbody>\n")
        }
        fun row(name: String, vararg cells: String) {
            append("<tr><th>${escape(name)}</th>")
            for (cell in cells) append("<td>${escape(cell)}</td>")
            append("</tr>\n")
        }
        append("<div class=\"tables\">\n")
        if (markup.spots.isNotEmpty()) {
            val celsius = markup.spots.map { planck.rawToCelsius(frame.rawAt(it.u, it.v)) }
            val several = celsius.size > 1
            if (several) heads(R.string.report_temperature, R.string.report_difference) else heads(R.string.report_temperature)
            celsius.forEachIndexed { i, c ->
                val spot = context.getString(R.string.review_picked_spot, i + 1)
                val d = c - celsius[0]
                when {
                    !several -> row(spot, r.reading(c))
                    // Spot 1 is what the others are compared with, as on the picture.
                    i == 0 || d.isNaN() -> row(spot, r.reading(c), "")
                    else -> row(spot, r.reading(c), (if (d < 0) "−" else "+") + r.number(unit.difference(abs(d))) + unit.symbol)
                }
            }
            append("</tbody></table>\n")
        }
        heads(R.string.report_max, R.string.report_average, R.string.report_min)
        markup.areas.forEachIndexed { i, area ->
            val st = MeasureAreas.stats(frame, area)
            row(
                context.getString(R.string.review_picked_area, i + 1) + " (A${i + 1})",
                reading(st.maxRaw), reading(st.meanRaw.roundToInt()), reading(st.minRaw),
            )
        }
        markup.line?.let { (a, b) ->
            val l = LineProfile.sample(frame.raw, frame.width, frame.height, a, b)
            row(context.getString(R.string.row_line), reading(l.maxRaw), reading(l.meanRaw.roundToInt()), reading(l.minRaw))
        }
        row(
            context.getString(R.string.report_whole),
            extremes.first { it.hot }.text, reading(frame.raw.average().roundToInt()), extremes.first { !it.hot }.text,
        )
        append("</tbody></table>\n</div>\n")
    }

    /**
     * What the readings depend on and what was painted on the picture, in words: the
     * reader has never seen the app, so the card's shorthand would say nothing to them.
     */
    private fun settings(scene: CardScene, r: Readings): List<String> = buildList {
        val planck = scene.planck
        add(context.getString(R.string.report_emissivity, r.number(planck.emissivity, 2)))
        add(context.getString(R.string.report_reflected, r.whole((planck.reflectedTemperature - KELVIN).roundToInt())))
        if (!planck.correction.isIdentity) {
            add(context.getString(R.string.report_correction, planck.correction.label(locale, unit)))
        }
        scene.isotherm?.let {
            val (lo, hi) = it.celsiusBand()
            val band = when (it.mode) {
                IsothermMode.ABOVE -> context.getString(R.string.report_above, r.whole(lo))
                IsothermMode.BELOW -> context.getString(R.string.report_below, r.whole(hi))
                IsothermMode.BETWEEN -> context.getString(R.string.report_between, r.whole(lo), r.whole(hi))
            }
            add(context.getString(if (scene.fused) R.string.report_fusion else R.string.report_green, band))
        }
        if (!scene.fused && !scene.blend.isThermal) add(context.getString(R.string.report_mixed, scene.blend.visiblePercent))
        scene.geometry?.let { add(context.getString(R.string.report_sensor, it.width, it.height)) }
    }

    /** With the month as a word: 12/01 is two different days, depending on who reads it. */
    private fun date(at: Date): String {
        val order = if (locale.language == "en") Locale.UK else locale
        return SimpleDateFormat(DateFormat.getBestDateTimePattern(order, "dMMMyyyyHHmm"), order).format(at)
    }

    private fun text(id: Int, vararg args: Any): String = escape(context.getString(id, *args))

    companion object {
        const val EXTENSION = "html"
        const val MIME = "text/html"

        /** More would make a file few mail services take, and phones few pages of it. */
        const val MAX = 50

        private const val KELVIN = 273.15
        private const val JPEG_QUALITY = 88
        private const val PHOTO_SCALE = 10

        fun nameFor(at: Date): String =
            "kelvinscope-report-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(at) + "." + EXTENSION

        /** When the report called [name] was made; null when it is not one of ours. */
        fun madeAt(name: String): Date? {
            val stamp = NAME.matchEntire(name)?.groupValues?.get(1) ?: return null
            return OpenedSnapshot.takenAt(null, stamp)
        }

        /** Android adds " (1)" where a name is taken. */
        private val NAME = Regex("""kelvinscope-report-(\d{8}-\d{6})(?: \(\d+\))?\.html""")

        /** The title out of the [head] of a report's file, which begins with it. */
        fun titleIn(head: String): String? =
            head.substringAfter("<title>", "").substringBefore("</title>", "").ifEmpty { null }?.let(::unescape)

        /** Enough of the file for [titleIn], with the longest title anyone types. */
        const val HEAD = 8192

        private fun unescape(text: String): String = text.replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

        /** Safe between tags and inside a quoted attribute. */
        fun escape(text: String): String = buildString(text.length) {
            for (c in text) when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }

        private val STYLE = """
body{font:16px/1.45 system-ui,sans-serif;color:#211b15;background:#fff;max-width:960px;margin:0 auto;padding:24px 16px}
h1{font-size:26px;line-height:1.2;margin:0 0 20px}
h2{font-size:20px;line-height:1.25;margin:0;overflow-wrap:anywhere}
section{border-top:1px solid #d9d0c0;padding:24px 0}
.when,.settings,figcaption,footer{color:#6b6152;font-size:14px}
.when{margin:4px 0 14px}
.pics{display:flex;flex-wrap:wrap;gap:16px}
figure{margin:0;flex:1 1 280px;max-width:460px}
.pic{position:relative;line-height:0;cursor:crosshair;touch-action:pan-y;overflow:hidden}
.pic img{width:100%;height:auto}
.pic i{display:none;position:absolute;width:14px;height:14px;margin:-9px 0 0 -9px;border:2px solid #fff;border-radius:50%;box-shadow:0 0 0 2px #000,inset 0 0 0 1px #000;pointer-events:none}
figcaption{margin-bottom:6px}
.pic i::after{content:attr(data-v);position:absolute;left:20px;top:-6px;padding:4px 7px;font:600 15px/1 system-ui,sans-serif;color:#fff;background:#000c;border-radius:3px;white-space:nowrap}
.pic i.left::after{left:auto;right:20px}
.scale{display:flex;align-items:center;gap:8px;margin-top:8px;font-size:14px}
.scale b{flex:1;height:12px;border:1px solid #d9d0c0}
.hint{display:none;margin:10px 0 0;color:#6b6152;font-size:14px}
.js .hint{display:block}
.tables{display:flex;flex-wrap:wrap;gap:0 32px;align-items:flex-start}
.alone{display:flex;flex-wrap:wrap;gap:0 32px;align-items:flex-start}
.alone .shot{flex:1 1 280px;max-width:460px}
.alone .readings{flex:1 1 280px;padding-top:12px}
table{border-collapse:collapse;margin:14px 0;font-variant-numeric:tabular-nums}
th,td{text-align:right;padding:5px 12px 5px 0;border-bottom:1px solid #e8e1d4}
th:first-child,td:first-child{text-align:left}
thead th{font-size:13px;font-weight:600;color:#6b6152}
tbody th{font-weight:400}
a{color:#9a4a12}
@media print{body{max-width:none;padding:0;font-size:12px}section{break-inside:avoid}figure{flex-basis:0;max-width:300px}.alone .shot{flex:0 0 300px}.alone .readings{flex-basis:0}.pic i,.js .hint{display:none!important}*{print-color-adjust:exact;-webkit-print-color-adjust:exact}}
""".trim()

        private val SCRIPT = """
document.documentElement.classList.add('js');
document.querySelectorAll('.shot').forEach(function(s){
var t=s.dataset.t.split(' '),w=+s.dataset.w,h=t.length/w,p=s.querySelectorAll('.pic');
function at(v,n){return Math.max(0,Math.min(n-1,Math.floor(v*n)))}
p.forEach(function(f){
function show(e){
var r=f.getBoundingClientRect(),x=at((e.clientX-r.left)/r.width,w),y=at((e.clientY-r.top)/r.height,h),v=t[y*w+x];
p.forEach(function(q){var m=q.querySelector('i');m.style.left=(x+.5)/w*100+'%';m.style.top=(y+.5)/h*100+'%';m.className=x>w/2?'left':'';
m.dataset.v=v==='x'?'—':(v/10).toFixed(1).replace('.',s.dataset.point)+s.dataset.unit;m.style.display='block'})}
f.addEventListener('pointermove',show);f.addEventListener('pointerdown',show);
f.addEventListener('pointerleave',function(e){if(e.pointerType!=='mouse')return;
p.forEach(function(q){q.querySelector('i').style.display='none'})})})});
""".trim()
    }
}
