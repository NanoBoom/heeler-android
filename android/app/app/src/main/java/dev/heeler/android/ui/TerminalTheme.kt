package dev.heeler.android.ui

import android.content.Context
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.termux.terminal.TerminalColors
import dev.heeler.android.R
import java.util.Properties

// The iOS terminal's look: its Default theme, libghostty's Afterglow in dark
// mode and Alabaster in light (TerminalThemeOption.followSystem, and
// TerminalConfiguration.afterglow and .alabaster in libghostty-spm's
// TerminalTheme.swift), and libghostty's own face, JetBrains Mono.

/** A terminal theme: the default colors, the cursor and the 16 ANSI colors. */
class TerminalPalette(
    val dark: Boolean,
    val background: Color,
    val foreground: Color,
    val cursor: Color,
    private val ansi: List<Long>,
) {
    /**
     * Makes these the colors every new emulator starts with. Termux keeps one
     * scheme for the process; an emulator copies it when it is made.
     */
    fun install() {
        val properties = Properties()
        properties["background"] = hex(background)
        properties["foreground"] = hex(foreground)
        properties["cursor"] = hex(cursor)
        ansi.forEachIndexed { index, rgb -> properties["color$index"] = "#%06X".format(rgb and 0xFFFFFF) }
        TerminalColors.COLOR_SCHEME.updateWith(properties)
    }

    private fun hex(color: Color) = "#%06X".format(color.toArgb() and 0xFFFFFF)
}

val Afterglow = TerminalPalette(
    dark = true,
    background = Color(0xFF212121), foreground = Color(0xFFD0D0D0), cursor = Color(0xFFD0D0D0),
    ansi = listOf(
        0x151515, 0xAC4142, 0x7E8E50, 0xE4B567, 0x6C99BB, 0x9F4E86, 0x7DD5CF, 0xD0D0D0,
        0x505050, 0xAC4142, 0x7E8E50, 0xE4B567, 0x6C99BB, 0x9F4E86, 0x7DD5CF, 0xF5F5F5,
    ),
)

val Alabaster = TerminalPalette(
    dark = false,
    background = Color(0xFFF7F7F7), foreground = Color(0xFF000000), cursor = Color(0xFF007ACC),
    ansi = listOf(
        0x000000, 0xAA3731, 0x448C27, 0xCB8800, 0x325CC0, 0x7A3E9D, 0x0083B2, 0xF7F7F7,
        0x777777, 0xF03E31, 0x60CB00, 0xFFBC5D, 0x007ACC, 0xE64CE6, 0x00AACB, 0xF7F7F7,
    ),
)

/** The terminal theme for the app's appearance, as iOS's Default follows the system. */
@Composable
fun terminalPalette(): TerminalPalette = if (LocalIos.current.dark) Afterglow else Alabaster

/** JetBrains Mono, the face libghostty draws with, for the terminal and the rows that name shells. */
val TerminalFont = FontFamily(Font(R.font.jetbrains_mono))

fun terminalTypeface(context: Context): Typeface = context.resources.getFont(R.font.jetbrains_mono)
