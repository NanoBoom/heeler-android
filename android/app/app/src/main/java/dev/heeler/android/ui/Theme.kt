package dev.heeler.android.ui

import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// The iOS app's look: UIKit's system colors and text styles in light and dark,
// and the inks Heeler itself defines (AgentStatusPalette, ErrorInk, the
// Changes badge, the Hosts chips). The system light or dark setting picks the
// palette, as iOS follows it.

@Immutable
data class IosColors(
    val dark: Boolean,
    /** systemBackground: plain lists, the Agents list, Chat. */
    val background: Color,
    /** systemGroupedBackground: the Terminals and Hosts lists. */
    val groupedBackground: Color,
    /** A card of an inset grouped list (ListCard.fill). */
    val card: Color,
    /** secondarySystemGroupedBackground: a card of a form or a plain inset grouped List. */
    val formCard: Color,
    /** A sheet's grouped background, and its cards (iOS lifts both in dark mode). */
    val sheetBackground: Color,
    val sheetCard: Color,
    /** A sheet at the medium detent, floating in glass, and its cards. */
    val halfSheetBackground: Color,
    val halfSheetCard: Color,
    /** An alert, and its capsule buttons. */
    val alertBackground: Color,
    val alertButton: Color,
    /** A switch's track while it is off. */
    val switchOff: Color,
    /** secondarySystemBackground: the terminal key strip. */
    val secondaryBackground: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    /** quaternaryLabel, as the `.quaternary` style fills a shape. */
    val quaternaryLabel: Color,
    val separator: Color,
    val secondaryFill: Color,
    val tertiaryFill: Color,
    val quaternaryFill: Color,
    /** Glass chrome: the tab bar, toolbar capsules, the agent header. */
    val glass: Color,
    val glassRim: Color,
    val glassSelected: Color,
    val accent: Color,
    val errorInk: Color,
    val green: Color,
    val orange: Color,
    val red: Color,
    val indigo: Color,
    val workingInk: Color,
    val doneInk: Color,
    val blockedInk: Color,
    val mutedInk: Color,
    val added: Color,
    val removed: Color,
    /** Chat's raised surfaces: code blocks, tool output, the plan card. */
    val raised: Color,
)

val LightIos = IosColors(
    dark = false,
    background = Color.White,
    groupedBackground = Color(0xFFF2F2F7),
    card = Color(0xFFFAFAFC),
    formCard = Color.White,
    sheetBackground = Color(0xFFF2F2F7),
    sheetCard = Color.White,
    halfSheetBackground = Color(0xFFE5E5E6),
    halfSheetCard = Color(0xFFD3D3D6),
    alertBackground = Color(0xFFEAEAEC),
    alertButton = Color(0xFFC6C6CA),
    switchOff = Color(0xFFC5C5C7),
    secondaryBackground = Color(0xFFF2F2F7),
    label = Color.Black,
    secondaryLabel = Color(0x993C3C43),
    tertiaryLabel = Color(0x4D3C3C43),
    quaternaryLabel = Color(0x2E000000),
    separator = Color(0x4A3C3C43),
    secondaryFill = Color(0x29787880),
    tertiaryFill = Color(0x1F767680),
    quaternaryFill = Color(0x14747480),
    glass = Color(0xF7F9F9F9),
    glassRim = Color(0xFFE3E3E6),
    glassSelected = Color(0xFFE6E6EB),
    accent = Color(0xFF0088FF),
    errorInk = Color(0xFFC4161C),
    green = Color(0xFF34C759),
    orange = Color(0xFFFF9500),
    red = Color(0xFFFF3B30),
    indigo = Color(0xFF5856D6),
    workingInk = Color(0xFF9F5300),
    doneInk = Color(0xFF0D7900),
    blockedInk = Color(0xFFC70030),
    mutedInk = Color(0xFF5C5F77),
    added = Color(0xFF116329),
    removed = Color(0xFFB42318),
    raised = Color(0xFFF2F2F7),
)

val DarkIos = IosColors(
    dark = true,
    background = Color.Black,
    groupedBackground = Color.Black,
    card = Color(0xFF1C1C1E),
    formCard = Color(0xFF1C1C1E),
    sheetBackground = Color(0xFF1C1C1E),
    sheetCard = Color(0xFF2C2C2E),
    halfSheetBackground = Color(0xFF2A2A2B),
    halfSheetCard = Color(0xFF3A3A3C),
    alertBackground = Color(0xFF252626),
    alertButton = Color(0xFF424243),
    switchOff = Color(0xFF5A5A5E),
    secondaryBackground = Color(0xFF1C1C1E),
    label = Color.White,
    secondaryLabel = Color(0x99EBEBF5),
    tertiaryLabel = Color(0x4DEBEBF5),
    quaternaryLabel = Color(0x2EFFFFFF),
    separator = Color(0xFF38383B),
    secondaryFill = Color(0x52787880),
    tertiaryFill = Color(0x3D767680),
    quaternaryFill = Color(0x2E767680),
    glass = Color(0xF2232323),
    glassRim = Color(0xFF2B2B2B),
    glassSelected = Color(0xFF0A0A0A),
    accent = Color(0xFF0091FF),
    errorInk = Color(0xFFFF6961),
    green = Color(0xFF30D158),
    orange = Color(0xFFFF9F0A),
    red = Color(0xFFFF453A),
    indigo = Color(0xFF5E5CE6),
    workingInk = Color(0xFFF9E2AF),
    doneInk = Color(0xFFA6E3A1),
    blockedInk = Color(0xFFF38BA8),
    mutedInk = Color(0xFFA6ADC8),
    added = Color(0xFF56D364),
    removed = Color(0xFFFFA198),
    raised = Color(0xFF1E1E1E),
)

val LocalIos = staticCompositionLocalOf { LightIos }

/** UIKit's text styles at the default Dynamic Type size, in points as sp. */
object IosType {
    val largeTitle = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold)
    val title2 = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
    val title3 = TextStyle(fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold)
    val headline = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 17.sp, lineHeight = 22.sp)
    val callout = TextStyle(fontSize = 16.sp, lineHeight = 21.sp)
    val subheadline = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
    val footnote = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val caption2 = TextStyle(fontSize = 11.sp, lineHeight = 13.sp)
}

@Composable
fun HeelerTheme(content: @Composable () -> Unit) {
    val ios = if (isSystemInDarkTheme()) DarkIos else LightIos
    // Material components left in forms and dialogs take the same palette.
    val scheme = if (ios.dark) {
        darkColorScheme(
            primary = ios.accent, onPrimary = Color.White, background = ios.groupedBackground, onBackground = ios.label,
            surface = ios.background, onSurface = ios.label, surfaceVariant = ios.card, onSurfaceVariant = ios.secondaryLabel,
            surfaceContainer = ios.card, surfaceContainerHigh = ios.card, surfaceContainerHighest = Color(0xFF2C2C2E),
            outline = ios.separator, outlineVariant = ios.separator, error = ios.errorInk,
            secondaryContainer = ios.tertiaryFill, onSecondaryContainer = ios.label,
        )
    } else {
        lightColorScheme(
            primary = ios.accent, onPrimary = Color.White, background = ios.groupedBackground, onBackground = ios.label,
            surface = ios.background, onSurface = ios.label, surfaceVariant = ios.card, onSurfaceVariant = ios.secondaryLabel,
            surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE5E5EA),
            outline = ios.separator, outlineVariant = ios.separator, error = ios.errorInk,
            secondaryContainer = ios.tertiaryFill, onSecondaryContainer = ios.label,
        )
    }
    val typography = Typography(
        titleLarge = IosType.title3, titleMedium = IosType.headline, titleSmall = IosType.subheadline.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = IosType.body, bodyMedium = IosType.subheadline, bodySmall = IosType.footnote,
        labelLarge = IosType.subheadline.copy(fontWeight = FontWeight.SemiBold), labelMedium = IosType.caption, labelSmall = IosType.caption2,
    )
    // The app draws under clear system bars whose icons follow the
    // appearance, as iOS's status bar does. The activity lives through a
    // switch to or from dark mode (configChanges has uiMode), so the bars are
    // set again on each switch.
    val activity = LocalContext.current as? ComponentActivity
    LaunchedEffect(ios.dark) {
        val bars = if (ios.dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        activity?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }
    CompositionLocalProvider(LocalIos provides ios) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
