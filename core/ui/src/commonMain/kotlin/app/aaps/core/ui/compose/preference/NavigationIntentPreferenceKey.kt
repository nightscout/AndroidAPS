package app.aaps.core.ui.compose.preference

import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.keys.interfaces.IntentPreferenceKey

/** A preference action that opens an existing app destination through the host's navigator. */
internal class NavigationIntentPreferenceKey(
    delegate: IntentPreferenceKey,
    val destination: ElementType,
    val available: () -> Boolean
) : IntentPreferenceKey by delegate

fun IntentPreferenceKey.withNavigation(destination: ElementType, available: () -> Boolean): IntentPreferenceKey =
    NavigationIntentPreferenceKey(this, destination, available)
