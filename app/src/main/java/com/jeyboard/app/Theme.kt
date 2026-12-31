package com.jeyboard.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build

/** Colors for keyboard + app. Gboard-style dynamic color (Material You system
 *  palette) on API 31+, following system light/dark; neutral fallback below.
 *  Every entry point is crash-safe: dynamic-color lookup failures on OEM ROMs
 *  fall back to the neutral palette instead of taking the keyboard down. */
data class Palette(
    val bg: Int, val key: Int, val keyPressed: Int, val special: Int,
    val text: Int, val sub: Int, val gloss: Int, val divider: Int,
    val candidateHi: Int, val accent: Int, val onAccent: Int, val card: Int,
    val isDark: Boolean = false
)

object Theme {
    fun isDark(context: Context): Boolean = runCatching {
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }.getOrDefault(false)

    /** Context-free neutral palette. Safe to use before a Service/Activity
     *  context is attached (e.g. as a field initializer). */
    fun fallbackPalette(dark: Boolean): Palette = if (!dark) Palette(
        bg = Color.parseColor("#EEF0F4"), key = Color.WHITE,
        keyPressed = Color.parseColor("#D8DCE6"), special = Color.parseColor("#DDE1EA"),
        text = Color.parseColor("#1A1C24"), sub = Color.parseColor("#7A8091"),
        gloss = Color.parseColor("#4A5FA5"), divider = Color.parseColor("#D8DCE6"),
        candidateHi = Color.parseColor("#E3E9F7"), accent = Color.parseColor("#4A5FA5"),
        onAccent = Color.WHITE, card = Color.WHITE
    ) else Palette(
        bg = Color.parseColor("#14161D"), key = Color.parseColor("#262A36"),
        keyPressed = Color.parseColor("#3D4356"), special = Color.parseColor("#1E222D"),
        text = Color.parseColor("#F2F3F7"), sub = Color.parseColor("#9AA1B5"),
        gloss = Color.parseColor("#A9BEE8"), divider = Color.parseColor("#2C3140"),
        candidateHi = Color.parseColor("#2A3350"), accent = Color.parseColor("#A9BEE8"),
        onAccent = Color.parseColor("#14161D"), card = Color.parseColor("#1E222D"),
        isDark = true
    )

    fun palette(context: Context): Palette {
        val dark = isDark(context)
        if (Build.VERSION.SDK_INT >= 31 && Store.dynamicColor(context)) {
            // Some OEM ROMs strip/rename the Material You system colors;
            // getColor then throws NotFoundException. Never let that crash
            // the app or the keyboard: fall back to the neutral palette.
            val dynamic = runCatching {
                fun c(id: Int) = context.getColor(id)
                if (!dark) Palette(
                    bg = c(android.R.color.system_neutral1_50),
                    key = c(android.R.color.system_neutral1_10),
                    keyPressed = c(android.R.color.system_neutral2_200),
                    special = c(android.R.color.system_neutral2_100),
                    text = c(android.R.color.system_neutral1_900),
                    sub = c(android.R.color.system_neutral1_500),
                    gloss = c(android.R.color.system_accent1_600),
                    divider = c(android.R.color.system_neutral2_200),
                    candidateHi = c(android.R.color.system_accent1_50),
                    accent = c(android.R.color.system_accent1_600),
                    onAccent = c(android.R.color.system_accent1_0),
                    card = c(android.R.color.system_neutral1_10)
                ) else Palette(
                    bg = c(android.R.color.system_neutral1_900),
                    key = c(android.R.color.system_neutral2_800),
                    keyPressed = c(android.R.color.system_neutral2_600),
                    special = c(android.R.color.system_neutral2_700),
                    text = c(android.R.color.system_neutral1_50),
                    sub = c(android.R.color.system_neutral1_300),
                    gloss = c(android.R.color.system_accent1_200),
                    divider = c(android.R.color.system_neutral1_700),
                    candidateHi = c(android.R.color.system_accent1_800),
                    accent = c(android.R.color.system_accent1_200),
                    onAccent = c(android.R.color.system_accent1_900),
                    card = c(android.R.color.system_neutral2_800),
                    isDark = true
                )
            }.getOrNull()
            if (dynamic != null) return dynamic
        }
        return fallbackPalette(dark)
    }

    /** English gloss difficulty colors, 1..5: green, blue, purple, orange,
     *  red (easiest to hardest). Shades adjusted for light/dark themes. */
    fun glossColor(level: Int, dark: Boolean): Int {
        val light = intArrayOf(
            Color.parseColor("#1E9E4A"), Color.parseColor("#1B6FD1"),
            Color.parseColor("#7B3FD4"), Color.parseColor("#E07B00"),
            Color.parseColor("#D92B2B")
        )
        val darkShades = intArrayOf(
            Color.parseColor("#4ADE80"), Color.parseColor("#60A5FA"),
            Color.parseColor("#C084FC"), Color.parseColor("#FB923C"),
            Color.parseColor("#F87171")
        )
        return (if (dark) darkShades else light)[level.coerceIn(1, 5) - 1]
    }
}
