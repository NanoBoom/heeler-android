package dev.heeler.android.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.heeler.android.R
import dev.heeler.android.core.AppLanguage
import dev.heeler.android.core.AppLocale
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import kotlinx.coroutines.launch

/** App Settings routes. */
object SettingsRoutes {
    const val ROOT = "settings"
    const val LANGUAGE = "settings/language"
}

/** Registers Settings routes in HeelerApp's NavHost. */
fun NavGraphBuilder.settingsScreens(nav: NavHostController, leave: (NavBackStackEntry) -> Unit) {
    composable(SettingsRoutes.ROOT) { entry -> SettingsScreen(nav, onBack = { leave(entry) }) }
    composable(SettingsRoutes.LANGUAGE) { entry -> LanguageScreen(onBack = { leave(entry) }) }
}

private fun AppLanguage.labelRes(): Int = when (this) {
    AppLanguage.SYSTEM -> R.string.language_follow_system
    AppLanguage.ENGLISH -> R.string.language_english
    AppLanguage.SIMPLIFIED_CHINESE -> R.string.language_simplified_chinese
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun rememberSelectedLanguage(): MutableState<AppLanguage> {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state = remember { mutableStateOf(AppLocale.selectedLanguage(context)) }
    LaunchedEffect(configuration, context) {
        state.value = AppLocale.selectedLanguage(context)
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                state.value = AppLocale.selectedLanguage(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return state
}

@Composable
fun SettingsScreen(nav: NavHostController, onBack: () -> Unit) {
    val ios = LocalIos.current
    val currentLanguage by rememberSelectedLanguage()
    val snackbar = remember { SnackbarHostState() }
    GroupedScreen(stringResource(R.string.settings_title), snackbar, navigation = { BackButton(onBack) }) {
        Section(header = stringResource(R.string.settings_section_general)) {
            CardRow(
                onClick = { nav.navigate(SettingsRoutes.LANGUAGE) },
                modifier = Modifier.testTag("settings-language"),
                leading = { Icon(Glyphs.Globe, null, Modifier.size(24.dp), tint = ios.accent) },
                trailing = {
                    Text(
                        stringResource(currentLanguage.labelRes()),
                        style = IosType.body,
                        color = ios.secondaryLabel,
                    )
                    Spacer(Modifier.width(6.dp))
                    Chevron()
                },
            ) { Text(stringResource(R.string.settings_language), style = IosType.body, color = ios.label) }
        }
        Section(header = stringResource(R.string.settings_section_connections)) {
            CardRow(
                onClick = { nav.navigate(OverlayRoutes.LIST) }, modifier = Modifier.testTag("settings-overlays"),
                leading = { Icon(Glyphs.Point3ConnectedTrianglepathDotted, null, Modifier.size(24.dp), tint = ios.accent) },
                trailing = { Chevron() },
            ) { Text(stringResource(R.string.settings_overlay_networks), style = IosType.body, color = ios.label) }
            RowSeparator(start = 52.dp)
            CardRow(
                onClick = { nav.navigate(Routes.DEVICE_KEY) },
                leading = { Icon(Glyphs.Key, null, Modifier.size(24.dp), tint = ios.accent) },
                trailing = { Chevron() },
            ) { Text(stringResource(R.string.settings_ssh_identity), style = IosType.body, color = ios.label) }
        }
    }
}

@Composable
fun LanguageScreen(onBack: () -> Unit) {
    val ios = LocalIos.current
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var selected by rememberSelectedLanguage()
    var switching by remember { mutableStateOf(false) }
    val options = listOf(
        Triple(AppLanguage.SYSTEM, R.string.language_follow_system, "language-option-system"),
        Triple(AppLanguage.ENGLISH, R.string.language_english, "language-option-en"),
        Triple(AppLanguage.SIMPLIFIED_CHINESE, R.string.language_simplified_chinese, "language-option-zh-Hans"),
    )

    GroupedScreen(stringResource(R.string.settings_language), snackbar, navigation = { BackButton(onBack) }) {
        Section {
            options.forEachIndexed { index, (language, labelRes, tag) ->
                if (index > 0) RowSeparator(start = 16.dp)
                CardRow(
                    onClick = {
                        if (switching || language == selected) return@CardRow
                        switching = true
                        scope.launch {
                            try {
                                val effectiveTag = AppLocale.effectiveLanguageTag(context, language)
                                AppState.setLocale(effectiveTag)
                                val changed = AppLocale.applySelection(context, language)
                                selected = AppLocale.selectedLanguage(context)
                                if (changed) {
                                    if (AppLocale.requiresManualRecreate()) {
                                        context.findActivity()?.recreate()
                                    }
                                } else {
                                    AppState.syncLocaleIfNeeded(context)
                                }
                            } catch (error: BridgeException) {
                                snackbar.showSnackbar(error.message)
                            } finally {
                                switching = false
                            }
                        }
                    },
                    modifier = Modifier.testTag(tag),
                    trailing = {
                        if (language == selected) {
                            Icon(Glyphs.Checkmark, null, Modifier.size(20.dp), tint = ios.accent)
                        }
                    },
                ) { Text(stringResource(labelRes), style = IosType.body, color = ios.label) }
            }
        }
    }
}
