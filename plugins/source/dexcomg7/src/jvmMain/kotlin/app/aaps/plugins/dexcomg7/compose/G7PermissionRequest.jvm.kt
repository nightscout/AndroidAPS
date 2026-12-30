package app.aaps.plugins.dexcomg7.compose

import androidx.compose.runtime.Composable

/** The desktop has no sensor and never shows the screens. */
@Composable
internal actual fun rememberG7PermissionRequest(onAnswer: () -> Unit): () -> Unit = {}
