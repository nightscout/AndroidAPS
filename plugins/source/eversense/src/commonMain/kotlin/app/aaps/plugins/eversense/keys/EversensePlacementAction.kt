package app.aaps.plugins.eversense.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.IntentPreferenceKey
import app.aaps.plugins.eversense.EversenseStrings

internal enum class EversensePlacementAction : IntentPreferenceKey {
    PlaceTransmitter;

    override val key = "eversense_place_transmitter"
    override val title = EversenseStrings.eversense_placement_title
    override val preferenceType = PreferenceType.CLICK
    override val showInNsClientMode = false
}
