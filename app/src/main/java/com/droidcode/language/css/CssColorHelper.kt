package com.droidcode.language.css

import androidx.annotation.ColorInt

data class CssColorMatch(
    val startCol: Int,
    val endCol: Int,
    val rawText: String,
    @param:ColorInt val color: Int
)

object CssColorHelper {

    // Regex for HEX: #RGB, #RGBA, #RRGGBB, #RRGGBBAA
    private val HEX_PATTERN = Regex("#([0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{4}|[0-9a-fA-F]{3})\\b")

    // Regex for rgb/rgba: rgb(255, 0, 0), rgba(255, 0, 0, 0.5), rgb(255 0 0 / 0.5)
    private val RGB_PATTERN = Regex("rgba?\\(\\s*(\\d{1,3}%?)\\s*[,\\s]\\s*(\\d{1,3}%?)\\s*[,\\s]\\s*(\\d{1,3}%?)(?:\\s*[,/]\\s*([0-9.]+%?))?\\s*\\)")

    // Regex for hsl/hsla: hsl(120, 100%, 50%), hsla(120, 100%, 50%, 0.5)
    private val HSL_PATTERN = Regex("hsla?\\(\\s*(\\d{1,3}(?:deg)?)\\s*[,\\s]\\s*(\\d{1,3}%)\\s*[,\\s]\\s*(\\d{1,3}%)(?:\\s*[,/]\\s*([0-9.]+%?))?\\s*\\)")

    fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    fun rgb(r: Int, g: Int, b: Int): Int = argb(255, r, g, b)

    fun alpha(@ColorInt color: Int): Int = (color ushr 24) and 0xFF
    fun red(@ColorInt color: Int): Int = (color ushr 16) and 0xFF
    fun green(@ColorInt color: Int): Int = (color ushr 8) and 0xFF
    fun blue(@ColorInt color: Int): Int = color and 0xFF

    /**
     * Parses a CSS color string into an Android ARGB color integer.
     */
    fun parseColor(colorString: String): Int? {
        val trimmed = colorString.trim()
        try {
            // Hex color
            if (trimmed.startsWith("#")) {
                val hex = trimmed.substring(1)
                return when (hex.length) {
                    3 -> {
                        // #RGB -> #RRGGBB
                        val r = hex[0].toString().repeat(2).toInt(16)
                        val g = hex[1].toString().repeat(2).toInt(16)
                        val b = hex[2].toString().repeat(2).toInt(16)
                        rgb(r, g, b)
                    }
                    4 -> {
                        // #RGBA -> #AARRGGBB
                        val r = hex[0].toString().repeat(2).toInt(16)
                        val g = hex[1].toString().repeat(2).toInt(16)
                        val b = hex[2].toString().repeat(2).toInt(16)
                        val a = hex[3].toString().repeat(2).toInt(16)
                        argb(a, r, g, b)
                    }
                    6 -> {
                        val r = hex.substring(0, 2).toInt(16)
                        val g = hex.substring(2, 4).toInt(16)
                        val b = hex.substring(4, 6).toInt(16)
                        rgb(r, g, b)
                    }
                    8 -> {
                        // In CSS #RRGGBBAA, in Android ARGB
                        val r = hex.substring(0, 2).toInt(16)
                        val g = hex.substring(2, 4).toInt(16)
                        val b = hex.substring(4, 6).toInt(16)
                        val a = hex.substring(6, 8).toInt(16)
                        argb(a, r, g, b)
                    }
                    else -> null
                }
            }

            // RGB / RGBA
            val rgbMatch = RGB_PATTERN.matchEntire(trimmed)
            if (rgbMatch != null) {
                val r = parseComponent(rgbMatch.groupValues[1], 255)
                val g = parseComponent(rgbMatch.groupValues[2], 255)
                val b = parseComponent(rgbMatch.groupValues[3], 255)
                val aStr = rgbMatch.groupValues[4]
                val a = if (aStr.isNotEmpty()) parseAlpha(aStr) else 255
                return argb(a, r, g, b)
            }

            // HSL / HSLA
            val hslMatch = HSL_PATTERN.matchEntire(trimmed)
            if (hslMatch != null) {
                val h = hslMatch.groupValues[1].removeSuffix("deg").toFloatOrNull() ?: 0f
                val s = hslMatch.groupValues[2].removeSuffix("%").toFloatOrNull()?.div(100f) ?: 0f
                val l = hslMatch.groupValues[3].removeSuffix("%").toFloatOrNull()?.div(100f) ?: 0f
                val aStr = hslMatch.groupValues[4]
                val a = if (aStr.isNotEmpty()) parseAlpha(aStr) else 255
                val rgbComponents = hslToRgb(h, s, l)
                return argb(a, rgbComponents[0], rgbComponents[1], rgbComponents[2])
            }
        } catch (e: Exception) {
            return null
        }
        return null
    }

    /**
     * Finds all CSS color matches within a line of code.
     */
    fun findColorsInLine(line: String): List<CssColorMatch> {
        if (line.isEmpty() || (!line.contains('#') && !line.contains("rgb") && !line.contains("hsl"))) {
            return emptyList()
        }

        val results = ArrayList<CssColorMatch>()

        // 1. Search Hex
        for (match in HEX_PATTERN.findAll(line)) {
            val color = parseColor(match.value)
            if (color != null) {
                results.add(CssColorMatch(match.range.first, match.range.last + 1, match.value, color))
            }
        }

        // 2. Search RGB/RGBA
        for (match in RGB_PATTERN.findAll(line)) {
            val color = parseColor(match.value)
            if (color != null) {
                results.add(CssColorMatch(match.range.first, match.range.last + 1, match.value, color))
            }
        }

        // 3. Search HSL/HSLA
        for (match in HSL_PATTERN.findAll(line)) {
            val color = parseColor(match.value)
            if (color != null) {
                results.add(CssColorMatch(match.range.first, match.range.last + 1, match.value, color))
            }
        }

        return results.sortedBy { it.startCol }
    }

    /**
     * Formats an ARGB color as a standard Hex string `#RRGGBB` or `#RRGGBBAA`.
     */
    fun toHexString(@ColorInt color: Int, includeAlpha: Boolean = false): String {
        val a = alpha(color)
        val r = red(color)
        val g = green(color)
        val b = blue(color)
        return if (includeAlpha && a < 255) {
            String.format(java.util.Locale.US, "#%02X%02X%02X%02X", r, g, b, a)
        } else {
            String.format(java.util.Locale.US, "#%02X%02X%02X", r, g, b)
        }
    }

    /**
     * Formats an ARGB color as `rgb(r, g, b)` or `rgba(r, g, b, a)`.
     */
    fun toRgbString(@ColorInt color: Int): String {
        val a = alpha(color)
        val r = red(color)
        val g = green(color)
        val b = blue(color)
        return if (a < 255) {
            val alphaFloat = (a / 255f)
            String.format(java.util.Locale.US, "rgba(%d, %d, %d, %.2f)", r, g, b, alphaFloat)
        } else {
            "rgb($r, $g, $b)"
        }
    }

    private fun parseComponent(str: String, max: Int): Int {
        return if (str.endsWith("%")) {
            val pct = str.removeSuffix("%").toFloatOrNull() ?: 0f
            ((pct / 100f) * max).toInt().coerceIn(0, max)
        } else {
            str.toIntOrNull()?.coerceIn(0, max) ?: 0
        }
    }

    private fun parseAlpha(str: String): Int {
        return if (str.endsWith("%")) {
            val pct = str.removeSuffix("%").toFloatOrNull() ?: 0f
            ((pct / 100f) * 255).toInt().coerceIn(0, 255)
        } else {
            val fl = str.toFloatOrNull() ?: 1f
            (fl * 255).toInt().coerceIn(0, 255)
        }
    }

    private fun hslToRgb(h: Float, s: Float, l: Float): IntArray {
        val hue = ((h % 360f) + 360f) % 360f
        val sat = s.coerceIn(0f, 1f)
        val light = l.coerceIn(0f, 1f)
        val c = (1f - kotlin.math.abs(2f * light - 1f)) * sat
        val x = c * (1f - kotlin.math.abs((hue / 60f) % 2f - 1f))
        val m = light - c / 2f
        var r = 0f
        var g = 0f
        var b = 0f

        when {
            hue < 60f -> { r = c; g = x; b = 0f }
            hue < 120f -> { r = x; g = c; b = 0f }
            hue < 180f -> { r = 0f; g = c; b = x }
            hue < 240f -> { r = 0f; g = x; b = c }
            hue < 300f -> { r = x; g = 0f; b = c }
            else -> { r = c; g = 0f; b = x }
        }

        return intArrayOf(
            ((r + m) * 255f).toInt().coerceIn(0, 255),
            ((g + m) * 255f).toInt().coerceIn(0, 255),
            ((b + m) * 255f).toInt().coerceIn(0, 255)
        )
    }
}
