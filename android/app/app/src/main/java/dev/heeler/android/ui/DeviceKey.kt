package dev.heeler.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.heeler.android.R
import dev.heeler.android.core.AppState
import dev.heeler.android.core.CoreState

private val devicePublicKey: String
    get() = (AppState.core.value as? CoreState.Ready)?.devicePublicKey.orEmpty()

@Composable
private fun DeviceKeyLine(footer: String) {
    val key = devicePublicKey
    val (copied, copy) = rememberCopyAction(key)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        SelectionContainer {
            Text(key, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
        }
    }
    OutlinedButton(onClick = copy) { Text(stringResource(if (copied) R.string.common_copied else R.string.device_key_copy_line)) }
    Text(footer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormScaffold(
    title: String,
    snackbar: SnackbarHostState,
    navigation: @Composable () -> Unit,
    actions: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    Scaffold(
        containerColor = ios.groupedBackground,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(title, style = IosType.headline, color = ios.label, maxLines = 1) },
                navigationIcon = navigation, actions = { actions() },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = ios.groupedBackground, navigationIconContentColor = ios.accent, actionIconContentColor = ios.accent,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

// Device key (SSHIdentitySettingsView).

@Composable
fun DeviceKeyScreen(onBack: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    FormScaffold(
        stringResource(R.string.device_key_title), snackbar,
        navigation = { IconButton(onClick = onBack) { Icon(Glyphs.ChevronLeft, stringResource(R.string.common_back)) } },
    ) {
        DeviceKeyLine(stringResource(R.string.device_key_footer))
    }
}
