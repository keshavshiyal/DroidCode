package com.droidcode.editor.engine

/**
 * High-contrast, accessibility-compliant color theme configuration for DroidCodeEngine.
 */
data class EditorTheme(
    val isDark: Boolean,
    val backgroundColor: Int,
    val gutterBackgroundColor: Int,
    val gutterDividerColor: Int,
    val lineNumberColor: Int,
    val activeLineNumberColor: Int,
    val currentLineBackgroundColor: Int,
    val cursorColor: Int,
    val selectionColor: Int,
    val addedGutterColor: Int,
    val modifiedGutterColor: Int,
    val textColor: Int,
    val keywordColor: Int,
    val stringColor: Int,
    val numberColor: Int,
    val commentColor: Int,
    val typeColor: Int
) {
    companion object {
        /**
         * Pure-Kotlin ARGB hex parser (`#RRGGBB` / `#AARRGGBB`) so theme definitions
         * work safely in both Android runtime and plain JVM unit tests.
         */
        private fun parseHexColor(hex: String): Int {
            val clean = hex.removePrefix("#")
            val value = clean.toLong(16)
            return when (clean.length) {
                6 -> (0xFF000000L or value).toInt()
                8 -> value.toInt()
                else -> throw IllegalArgumentException("Unsupported hex color format: $hex")
            }
        }

        fun darkTheme(): EditorTheme {
            return EditorTheme(
                isDark = true,
                backgroundColor = parseHexColor("#1E1E1E"),
                gutterBackgroundColor = parseHexColor("#252526"),
                gutterDividerColor = parseHexColor("#333333"),
                lineNumberColor = parseHexColor("#858585"),
                activeLineNumberColor = parseHexColor("#C6C6C6"),
                currentLineBackgroundColor = parseHexColor("#282828"),
                cursorColor = parseHexColor("#569CD6"),
                selectionColor = parseHexColor("#33264F78"),
                addedGutterColor = parseHexColor("#10B981"),
                modifiedGutterColor = parseHexColor("#3B82F6"),
                textColor = parseHexColor("#D4D4D4"),
                keywordColor = parseHexColor("#569CD6"),
                stringColor = parseHexColor("#CE9178"),
                numberColor = parseHexColor("#B5CEA8"),
                commentColor = parseHexColor("#6A9955"),
                typeColor = parseHexColor("#4EC9B0")
            )
        }

        fun oneDarkTheme(): EditorTheme {
            return EditorTheme(
                isDark = true,
                backgroundColor = parseHexColor("#282C34"),
                gutterBackgroundColor = parseHexColor("#21252B"),
                gutterDividerColor = parseHexColor("#3B4048"),
                lineNumberColor = parseHexColor("#5C6370"),
                activeLineNumberColor = parseHexColor("#ABB2BF"),
                currentLineBackgroundColor = parseHexColor("#2C313A"),
                cursorColor = parseHexColor("#528BFF"),
                selectionColor = parseHexColor("#4D3E4451"),
                addedGutterColor = parseHexColor("#98C379"),
                modifiedGutterColor = parseHexColor("#61AFEF"),
                textColor = parseHexColor("#ABB2BF"),
                keywordColor = parseHexColor("#C678DD"),
                stringColor = parseHexColor("#98C379"),
                numberColor = parseHexColor("#D19A66"),
                commentColor = parseHexColor("#5C6370"),
                typeColor = parseHexColor("#E5C07B")
            )
        }

        fun draculaTheme(): EditorTheme {
            return EditorTheme(
                isDark = true,
                backgroundColor = parseHexColor("#282A36"),
                gutterBackgroundColor = parseHexColor("#21222C"),
                gutterDividerColor = parseHexColor("#44475A"),
                lineNumberColor = parseHexColor("#6272A4"),
                activeLineNumberColor = parseHexColor("#F8F8F2"),
                currentLineBackgroundColor = parseHexColor("#343746"),
                cursorColor = parseHexColor("#FF79C6"),
                selectionColor = parseHexColor("#4D44475A"),
                addedGutterColor = parseHexColor("#50FA7B"),
                modifiedGutterColor = parseHexColor("#8BE9FD"),
                textColor = parseHexColor("#F8F8F2"),
                keywordColor = parseHexColor("#FF79C6"),
                stringColor = parseHexColor("#F1FA8C"),
                numberColor = parseHexColor("#BD93F9"),
                commentColor = parseHexColor("#6272A4"),
                typeColor = parseHexColor("#8BE9FD")
            )
        }

        fun monokaiTheme(): EditorTheme {
            return EditorTheme(
                isDark = true,
                backgroundColor = parseHexColor("#272822"),
                gutterBackgroundColor = parseHexColor("#1E1F1C"),
                gutterDividerColor = parseHexColor("#3E3D32"),
                lineNumberColor = parseHexColor("#75715E"),
                activeLineNumberColor = parseHexColor("#F8F8F2"),
                currentLineBackgroundColor = parseHexColor("#3E3D32"),
                cursorColor = parseHexColor("#F8F8F0"),
                selectionColor = parseHexColor("#4D49483E"),
                addedGutterColor = parseHexColor("#A6E22E"),
                modifiedGutterColor = parseHexColor("#66D9EF"),
                textColor = parseHexColor("#F8F8F2"),
                keywordColor = parseHexColor("#F92672"),
                stringColor = parseHexColor("#E6DB74"),
                numberColor = parseHexColor("#AE81FF"),
                commentColor = parseHexColor("#75715E"),
                typeColor = parseHexColor("#66D9EF")
            )
        }

        fun solarizedDarkTheme(): EditorTheme {
            return EditorTheme(
                isDark = true,
                backgroundColor = parseHexColor("#002B36"),
                gutterBackgroundColor = parseHexColor("#073642"),
                gutterDividerColor = parseHexColor("#0F4A58"),
                lineNumberColor = parseHexColor("#586E75"),
                activeLineNumberColor = parseHexColor("#93A1A1"),
                currentLineBackgroundColor = parseHexColor("#073642"),
                cursorColor = parseHexColor("#2AA198"),
                selectionColor = parseHexColor("#4D073642"),
                addedGutterColor = parseHexColor("#859900"),
                modifiedGutterColor = parseHexColor("#268BD2"),
                textColor = parseHexColor("#839496"),
                keywordColor = parseHexColor("#859900"),
                stringColor = parseHexColor("#2AA198"),
                numberColor = parseHexColor("#D33682"),
                commentColor = parseHexColor("#586E75"),
                typeColor = parseHexColor("#B58900")
            )
        }

        fun nordTheme(): EditorTheme {
            return EditorTheme(
                isDark = true,
                backgroundColor = parseHexColor("#2E3440"),
                gutterBackgroundColor = parseHexColor("#242933"),
                gutterDividerColor = parseHexColor("#3B4252"),
                lineNumberColor = parseHexColor("#4C566A"),
                activeLineNumberColor = parseHexColor("#ECEFF4"),
                currentLineBackgroundColor = parseHexColor("#3B4252"),
                cursorColor = parseHexColor("#88C0D0"),
                selectionColor = parseHexColor("#4D434C5E"),
                addedGutterColor = parseHexColor("#A3BE8C"),
                modifiedGutterColor = parseHexColor("#81A1C1"),
                textColor = parseHexColor("#D8DEE9"),
                keywordColor = parseHexColor("#81A1C1"),
                stringColor = parseHexColor("#A3BE8C"),
                numberColor = parseHexColor("#B48EAD"),
                commentColor = parseHexColor("#616E88"),
                typeColor = parseHexColor("#8FBCBB")
            )
        }

        fun lightTheme(): EditorTheme {
            return EditorTheme(
                isDark = false,
                backgroundColor = parseHexColor("#FFFFFF"),
                gutterBackgroundColor = parseHexColor("#F3F3F3"),
                gutterDividerColor = parseHexColor("#E5E5E5"),
                lineNumberColor = parseHexColor("#858585"),
                activeLineNumberColor = parseHexColor("#000000"),
                currentLineBackgroundColor = parseHexColor("#F5F5F5"),
                cursorColor = parseHexColor("#007ACC"),
                selectionColor = parseHexColor("#33ADD6FF"),
                addedGutterColor = parseHexColor("#10B981"),
                modifiedGutterColor = parseHexColor("#1976D2"),
                textColor = parseHexColor("#000000"),
                keywordColor = parseHexColor("#0000FF"),
                stringColor = parseHexColor("#A31515"),
                numberColor = parseHexColor("#098658"),
                commentColor = parseHexColor("#008000"),
                typeColor = parseHexColor("#267F99")
            )
        }

        fun solarizedLightTheme(): EditorTheme {
            return EditorTheme(
                isDark = false,
                backgroundColor = parseHexColor("#FDF6E3"),
                gutterBackgroundColor = parseHexColor("#EEE8D5"),
                gutterDividerColor = parseHexColor("#E0D6BC"),
                lineNumberColor = parseHexColor("#93A1A1"),
                activeLineNumberColor = parseHexColor("#586E75"),
                currentLineBackgroundColor = parseHexColor("#EEE8D5"),
                cursorColor = parseHexColor("#268BD2"),
                selectionColor = parseHexColor("#33EEE8D5"),
                addedGutterColor = parseHexColor("#859900"),
                modifiedGutterColor = parseHexColor("#268BD2"),
                textColor = parseHexColor("#657B83"),
                keywordColor = parseHexColor("#859900"),
                stringColor = parseHexColor("#2AA198"),
                numberColor = parseHexColor("#D33682"),
                commentColor = parseHexColor("#93A1A1"),
                typeColor = parseHexColor("#B58900")
            )
        }

        // NOTE: Strictly avoid trademarked or copyrighted theme names. Use generic, descriptive names.
        fun forThemeMode(
            mode: com.droidcode.settings.AppSettings.ThemeMode,
            isSystemDark: Boolean
        ): EditorTheme {
            return when (mode) {
                com.droidcode.settings.AppSettings.ThemeMode.DARK -> darkTheme()
                com.droidcode.settings.AppSettings.ThemeMode.ONE_DARK -> oneDarkTheme()
                com.droidcode.settings.AppSettings.ThemeMode.DRACULA -> draculaTheme()
                com.droidcode.settings.AppSettings.ThemeMode.MONOKAI -> monokaiTheme()
                com.droidcode.settings.AppSettings.ThemeMode.SOLARIZED_DARK -> solarizedDarkTheme()
                com.droidcode.settings.AppSettings.ThemeMode.NORD -> nordTheme()
                com.droidcode.settings.AppSettings.ThemeMode.LIGHT -> lightTheme()
                com.droidcode.settings.AppSettings.ThemeMode.SOLARIZED_LIGHT -> solarizedLightTheme()
                com.droidcode.settings.AppSettings.ThemeMode.SYSTEM -> if (isSystemDark) darkTheme() else lightTheme()
            }
        }
    }
}
