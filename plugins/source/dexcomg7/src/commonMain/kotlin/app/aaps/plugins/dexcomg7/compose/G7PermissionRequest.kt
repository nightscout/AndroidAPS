package app.aaps.plugins.dexcomg7.compose

import androidx.compose.runtime.Composable

/**
 * Asks the user to allow Bluetooth. Where the system does not ask again, it opens the page of the app in the system
 * settings.
 *
 * @param onAnswer runs when the user has answered, on a platform that says so. On the others the screen reads the
 *   answer when it is in front again
 */
@Composable
internal expect fun rememberG7PermissionRequest(onAnswer: () -> Unit): () -> Unit
