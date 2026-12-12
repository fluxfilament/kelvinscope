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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow

/**
 * Accessibility rules read straight off the resource files, so a later colour or size
 * tweak that breaks them fails here rather than on someone's phone.
 *
 * Plain JVM: the files are parsed as text, nothing is inflated. Unit tests run with
 * the module directory as the working directory, so the paths are relative to `app/`.
 */
class ResourceRulesTest {

    private val res = File("src/main/res")

    @Test
    fun accentsAreReadableAsTextInTheLightTheme() = assertAccentsReadable("values-notnight")

    @Test
    fun accentsAreReadableAsTextInTheDarkTheme() = assertAccentsReadable("values")

    @Test
    fun darkThemeAccentsStayAsTheyWere() {
        val dark = colours("values")
        assertEquals("#D97A3D", dark.getValue("ff_accent"))
        assertEquals("#4FC3E0", dark.getValue("ff_accent2"))
    }

    @Test
    fun contrastFormulaMatchesKnownPairs() {
        assertEquals(21.0, contrast("#000000", "#FFFFFF"), 0.01)
        // The figures from the UI review of 2026-12-11, before the light accents changed.
        assertEquals(2.95, contrast("#1E93B4", "#F0E9DA"), 0.01)
        assertEquals(3.72, contrast("#B85E2C", "#F0E9DA"), 0.01)
    }

    /** Android's floor for body text is 12 sp; nothing in layouts or styles goes under. */
    @Test
    fun noTextUnderTwelveSp() {
        val size = Regex("""textSize"?>?\s*=?\s*"?([0-9.]+)sp""")
        val offenders = mutableListOf<String>()
        val files = res.listFiles { f -> f.name == "layout" || f.name.startsWith("values") }!!
            .flatMap { it.listFiles()!!.filter { f -> f.extension == "xml" } }
        assertTrue("no resource files found from ${File(".").absolutePath}", files.isNotEmpty())
        for (file in files) {
            file.readLines().forEachIndexed { i, line ->
                size.find(line)?.let {
                    if (it.groupValues[1].toDouble() < 12.0) offenders += "${file.parentFile?.name}/${file.name}:${i + 1} ${it.value}"
                }
            }
        }
        assertTrue("text smaller than 12sp:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    private fun assertAccentsReadable(dir: String) {
        val own = colours(dir)
        val base = colours("values")
        fun c(name: String) = own[name] ?: base.getValue(name)
        for (accent in listOf("ff_accent", "ff_accent2")) {
            for (bg in listOf("ff_bg", "ff_surface")) {
                val ratio = contrast(c(accent), c(bg))
                assertTrue("$dir: $accent ${c(accent)} on $bg ${c(bg)} is %.2f:1".format(ratio), ratio >= 4.5)
            }
        }
    }

    private fun colours(dir: String): Map<String, String> {
        val entry = Regex("""<color name="(\w+)">(#[0-9A-Fa-f]{6,8})</color>""")
        return entry.findAll(File(res, "$dir/colors.xml").readText())
            .associate { it.groupValues[1] to it.groupValues[2].uppercase() }
    }

    companion object {
        /** WCAG 2 contrast ratio of two opaque colours written as #RRGGBB. */
        fun contrast(a: String, b: String): Double {
            val la = luminance(a)
            val lb = luminance(b)
            return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
        }

        private fun luminance(hex: String): Double {
            val v = hex.removePrefix("#").takeLast(6).toInt(16)
            fun channel(shift: Int): Double {
                val c = ((v shr shift) and 0xFF) / 255.0
                return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }
    }
}
