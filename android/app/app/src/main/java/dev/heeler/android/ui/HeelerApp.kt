package dev.heeler.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState

/** The core's state, until the screens come. */
@Composable
fun HeelerApp() {
    MaterialTheme {
        val core by AppState.core.collectAsState()
        val hosts by AppState.hosts.collectAsState()
        Scaffold { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                Text("core: $core")
                Text("hosts: ${hosts.size}")
            }
        }
    }
}
