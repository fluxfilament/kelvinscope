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

/** The isotherm as it was set, on or off: the thresholds are kept either way. */
data class IsothermMarkup(
    val on: Boolean,
    val mode: IsothermMode,
    val c: Int,
    val secondC: Int,
    /** Shown as heat on the visible photo rather than painted green. */
    val fusion: Boolean,
)

/**
 * The visible photo over the heat, and how the two were lined up: [offset] follows the
 * subject's distance, so the one in the settings later is not this snapshot's.
 */
data class PhotoMarkup(
    /** The photo's share, 0 for heat alone and 100 for the photo alone. */
    val mix: Int,
    /** How much of the picture the photo covers, in percent from the viewer's left. */
    val curtain: Int = 100,
    /** As [Compositor.fovRatio], [Compositor.parallax] and [Compositor.parallaxY]. */
    val fov: Float,
    val offset: Float,
    val across: Float,
)

/** The scale window: its ends in °C, and whether they were pinned or followed the scene. */
data class ScaleMarkup(val fixed: Boolean, val lowC: Double, val highC: Double)

/**
 * What was drawn over a snapshot and how it was coloured, so a snapshot can later be
 * opened looking as it did when it was taken.
 *
 * Positions are in the sensor's frame, as [SpotMeter], [MeasureAreas] and
 * [LineProfile] hold them; every temperature is in °C, whatever [unit] showed.
 */
data class SnapshotMarkup(
    val spots: List<Spot> = emptyList(),
    val areas: List<Area> = emptyList(),
    /** The measuring line, start then end; null when it was off. */
    val line: Pair<Spot, Spot>? = null,
    val extremes: Boolean = false,
    val isotherm: IsothermMarkup? = null,
    val palette: Palette = Palette.IRON,
    val scale: ScaleMarkup? = null,
    /** Null in files from before it was kept. */
    val photo: PhotoMarkup? = null,
    val unit: TempUnit = TempUnit.CELSIUS,
    val note: String? = null,
    /** Latitude, longitude. */
    val place: Pair<Double, Double>? = null,
    /** Emissivity and reflected temperature when edited since; null for those in the counts file. */
    val emissivity: Double? = null,
    val reflectedC: Int? = null,
    /** What the snapshot was saved with, once it has been edited; never has one itself. */
    val asShot: SnapshotMarkup? = null,
) {

    /**
     * The markup as JSON, written beside the counts file.
     *
     * Written by hand rather than through `org.json`: the format is a dozen fields,
     * and a pure function can be tested on the JVM, where Android's `org.json` is a
     * stub. Floats are written with Kotlin's shortest round-tripping form, so what
     * is read back is exactly what was written.
     */
    fun encode(): String = body() + "\n"

    private fun body(): String {
        val out = StringBuilder()
        out.append("{\n")
        out.append("  \"format\": ").append(quote(FORMAT)).append(",\n")
        out.append("  \"version\": ").append(VERSION).append(",\n")
        out.append("  \"spots\": [")
        out.append(spots.joinToString(", ") { spot(it) })
        out.append("],\n")
        out.append("  \"areas\": [")
        out.append(
            areas.joinToString(", ") {
                "{\"left\": ${num(it.left)}, \"top\": ${num(it.top)}, \"right\": ${num(it.right)}, \"bottom\": ${num(it.bottom)}}"
            }
        )
        out.append("],\n")
        line?.let { (a, b) -> out.append("  \"line\": {\"start\": ${spot(a)}, \"end\": ${spot(b)}},\n") }
        out.append("  \"extremes\": ").append(extremes).append(",\n")
        isotherm?.let {
            out.append("  \"isotherm\": {\"on\": ${it.on}, \"mode\": ${quote(it.mode.name.lowercase())}, ")
            out.append("\"c\": ${it.c}, \"second_c\": ${it.secondC}, \"fusion\": ${it.fusion}},\n")
        }
        out.append("  \"palette\": ").append(quote(palette.name.lowercase())).append(",\n")
        scale?.takeIf { it.lowC.isFinite() && it.highC.isFinite() }?.let {
            out.append("  \"scale\": {\"fixed\": ${it.fixed}, \"low_c\": ${num(it.lowC)}, \"high_c\": ${num(it.highC)}},\n")
        }
        photo?.let {
            out.append("  \"photo\": {\"mix\": ${it.mix}, \"curtain\": ${it.curtain}, ")
            out.append("\"fov\": ${num(it.fov)}, \"offset\": ${num(it.offset)}, \"across\": ${num(it.across)}},\n")
        }
        note?.let { out.append("  \"note\": ").append(quote(it)).append(",\n") }
        place?.let { (lat, lon) ->
            out.append("  \"place\": {\"latitude\": ${num(lat)}, \"longitude\": ${num(lon)}},\n")
        }
        emissivity?.let { out.append("  \"emissivity\": ").append(num(it)).append(",\n") }
        reflectedC?.let { out.append("  \"reflected_c\": ").append(it).append(",\n") }
        asShot?.let { out.append("  \"as_shot\": ").append(it.copy(asShot = null).body().replace("\n", "\n  ")).append(",\n") }
        out.append("  \"unit\": ").append(quote(if (unit == TempUnit.CELSIUS) "C" else "F")).append("\n")
        out.append("}")
        return out.toString()
    }

    companion object {
        /** Tells a markup file from any other JSON that ends up beside the snapshot. */
        const val FORMAT = "kelvinscope-markup"

        /**
         * Raised only when an old reader would get a file wrong. Adding a field does
         * not need it: [parse] skips what it does not know.
         */
        const val VERSION = 1

        /** Anything outside is a damaged file, not a room. */
        private val REFLECTED_RANGE_C = -100..500

        const val EXTENSION = "json"
        const val MIME = "application/json"

        /**
         * The markup in [text], or null for "no markup": empty, cut short, not JSON,
         * not ours, or a version this reader does not know. Never throws. Unknown
         * fields are skipped; a known field with a value that makes no sense falls
         * back to its default, and positions are kept on the frame.
         */
        fun parse(text: String?): SnapshotMarkup? {
            if (text.isNullOrBlank()) return null
            val root = try {
                Json(text).document()
            } catch (_: Exception) {
                return null
            } as? Map<*, *> ?: return null
            if (root["format"] != FORMAT) return null
            val version = root["version"] as? Double ?: return null
            if (version != VERSION.toDouble()) return null
            return try {
                fromJson(root)
            } catch (_: Exception) {
                null
            }
        }

        private fun fromJson(root: Map<*, *>): SnapshotMarkup {
            val spots = (root["spots"] as? List<*>).orEmpty().mapNotNull(::spotOf).take(SpotMeter.MAX)
            val areas = (root["areas"] as? List<*>).orEmpty().mapNotNull(::areaOf).take(MeasureAreas.MAX)
            val line = (root["line"] as? Map<*, *>)?.let { l ->
                val a = spotOf(l["start"])
                val b = spotOf(l["end"])
                if (a != null && b != null) a to b else null
            }
            val isotherm = (root["isotherm"] as? Map<*, *>)?.let { i ->
                val mode = enumOf<IsothermMode>(i["mode"]) ?: return@let null
                val c = wholeOf(i["c"]) ?: return@let null
                IsothermMarkup(
                    on = i["on"] as? Boolean ?: false,
                    mode = mode,
                    c = c,
                    secondC = wholeOf(i["second_c"]) ?: c,
                    fusion = i["fusion"] as? Boolean ?: false,
                )
            }
            val scale = (root["scale"] as? Map<*, *>)?.let { s ->
                val lo = s["low_c"] as? Double ?: return@let null
                val hi = s["high_c"] as? Double ?: return@let null
                ScaleMarkup(s["fixed"] as? Boolean ?: false, lo, hi)
            }
            val photo = (root["photo"] as? Map<*, *>)?.let { p ->
                fun within(key: String, limits: ClosedFloatingPointRange<Double>) =
                    (p[key] as? Double)?.takeIf { it in limits }?.toFloat()
                PhotoMarkup(
                    mix = wholeOf(p["mix"])?.takeIf { it in 0..100 } ?: 0,
                    curtain = wholeOf(p["curtain"])?.takeIf { it in 0..100 } ?: 100,
                    fov = within("fov", 0.1..3.0) ?: return@let null,
                    offset = within("offset", -1.0..1.0) ?: return@let null,
                    across = within("across", -1.0..1.0) ?: return@let null,
                )
            }
            val place = (root["place"] as? Map<*, *>)?.let { p ->
                val lat = p["latitude"] as? Double ?: return@let null
                val lon = p["longitude"] as? Double ?: return@let null
                if (kotlin.math.abs(lat) <= 90.0 && kotlin.math.abs(lon) <= 180.0) lat to lon else null
            }
            return SnapshotMarkup(
                spots = spots,
                areas = areas,
                line = line,
                extremes = root["extremes"] as? Boolean ?: false,
                isotherm = isotherm,
                palette = enumOf<Palette>(root["palette"]) ?: Palette.IRON,
                scale = scale,
                photo = photo,
                unit = if (root["unit"] == "F") TempUnit.FAHRENHEIT else TempUnit.CELSIUS,
                note = (root["note"] as? String)?.takeIf { it.isNotEmpty() },
                place = place,
                emissivity = (root["emissivity"] as? Double)?.takeIf { it in Planck.MIN_EMISSIVITY..1.0 },
                reflectedC = wholeOf(root["reflected_c"])?.takeIf { it in REFLECTED_RANGE_C },
                asShot = (root["as_shot"] as? Map<*, *>)?.let { fromJson(it - "as_shot") },
            )
        }

        private fun spot(s: Spot) = "{\"u\": ${num(s.u)}, \"v\": ${num(s.v)}}"

        private fun spotOf(value: Any?): Spot? {
            val m = value as? Map<*, *> ?: return null
            val u = fraction(m["u"]) ?: return null
            val v = fraction(m["v"]) ?: return null
            return Spot(u, v)
        }

        private fun areaOf(value: Any?): Area? {
            val m = value as? Map<*, *> ?: return null
            val l = fraction(m["left"]) ?: return null
            val t = fraction(m["top"]) ?: return null
            val r = fraction(m["right"]) ?: return null
            val b = fraction(m["bottom"]) ?: return null
            if (r <= l || b <= t) return null
            return Area(l, t, r, b)
        }

        private fun fraction(value: Any?): Float? =
            (value as? Double)?.takeIf { it.isFinite() }?.toFloat()?.coerceIn(0f, 1f)

        private fun wholeOf(value: Any?): Int? =
            (value as? Double)?.takeIf { it.isFinite() && it == Math.rint(it) && kotlin.math.abs(it) < 1e6 }?.toInt()

        private inline fun <reified E : Enum<E>> enumOf(value: Any?): E? {
            val name = value as? String ?: return null
            return enumValues<E>().firstOrNull { it.name.equals(name, ignoreCase = true) }
        }

        private fun num(value: Float): String = value.toString()

        private fun num(value: Double): String = value.toString()

        fun quote(s: String): String {
            val out = StringBuilder(s.length + 2).append('"')
            for (ch in s) {
                when {
                    ch == '"' -> out.append("\\\"")
                    ch == '\\' -> out.append("\\\\")
                    ch == '\n' -> out.append("\\n")
                    ch == '\r' -> out.append("\\r")
                    ch == '\t' -> out.append("\\t")
                    ch < ' ' -> out.append(String.format(java.util.Locale.ROOT, "\\u%04x", ch.code))
                    else -> out.append(ch)
                }
            }
            return out.append('"').toString()
        }
    }
}

/**
 * Just enough of a JSON reader for [SnapshotMarkup]: objects become maps, arrays
 * lists, numbers doubles. Strict about structure (a file cut short throws), with a
 * nesting limit so a hostile file cannot run the stack out.
 */
private class Json(private val s: String) {
    private var i = 0

    fun document(): Any? {
        val v = value(0)
        space()
        if (i != s.length) error("trailing data")
        return v
    }

    private fun value(depth: Int): Any? {
        if (depth > MAX_DEPTH) error("too deep")
        space()
        if (i >= s.length) error("end of input")
        return when (val c = s[i]) {
            '{' -> obj(depth)
            '[' -> arr(depth)
            '"' -> str()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> if (c == '-' || c in '0'..'9') number() else error("unexpected '$c'")
        }
    }

    private fun obj(depth: Int): Map<String, Any?> {
        i++
        val map = LinkedHashMap<String, Any?>()
        space()
        if (peek() == '}') { i++; return map }
        while (true) {
            space()
            if (peek() != '"') error("expected a key")
            val key = str()
            space()
            expect(':')
            map[key] = value(depth + 1)
            space()
            when (next()) {
                ',' -> continue
                '}' -> return map
                else -> error("expected , or }")
            }
        }
    }

    private fun arr(depth: Int): List<Any?> {
        i++
        val list = ArrayList<Any?>()
        space()
        if (peek() == ']') { i++; return list }
        while (true) {
            list += value(depth + 1)
            space()
            when (next()) {
                ',' -> continue
                ']' -> return list
                else -> error("expected , or ]")
            }
        }
    }

    private fun str(): String {
        i++
        val out = StringBuilder()
        while (true) {
            val c = next()
            when {
                c == '"' -> return out.toString()
                c == '\\' -> when (val e = next()) {
                    '"', '\\', '/' -> out.append(e)
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000c')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    'u' -> {
                        if (i + 4 > s.length) error("end of input")
                        out.append(s.substring(i, i + 4).toInt(16).toChar())
                        i += 4
                    }
                    else -> error("bad escape")
                }
                c < ' ' -> error("control character in string")
                else -> out.append(c)
            }
        }
    }

    private fun number(): Double {
        val start = i
        while (i < s.length && (s[i] in '0'..'9' || s[i] in "+-.eE")) i++
        return s.substring(start, i).toDouble()
    }

    private fun word(text: String, v: Any?): Any? {
        if (!s.startsWith(text, i)) error("bad literal")
        i += text.length
        return v
    }

    private fun space() {
        while (i < s.length && s[i].isWhitespace()) i++
    }

    private fun peek(): Char = if (i < s.length) s[i] else error("end of input")

    private fun next(): Char = peek().also { i++ }

    private fun expect(c: Char) {
        if (next() != c) error("expected $c")
    }

    private fun error(why: String): Nothing = throw IllegalArgumentException("$why at $i")

    companion object {
        const val MAX_DEPTH = 16
    }
}
