package dev.heeler.android.ui

import androidx.compose.runtime.Composable

@Composable
fun AgentScreen(hostId: String, paneId: String, onBack: () -> Unit) {
    EmptyState("Agent", paneId)
}

@Composable
fun ShellScreen(hostId: String, paneId: String, onBack: () -> Unit) {
    EmptyState("Terminal", paneId)
}
