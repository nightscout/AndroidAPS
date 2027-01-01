package app.aaps.core.nssdk.interfaces

import app.aaps.core.nssdk.localmodel.configuration.NSRunningConfiguration
import kotlinx.serialization.json.JsonObject

interface RunningConfiguration {

    // called in AAPS mode only — "cold" settings doc: plugin config that changes only on user edits.
    fun configuration(): JsonObject

    // called in AAPS mode only — "hot" settings doc: what runs now (the active scene, the "time to eat" timer, the state
    // of the CGM sensors), which changes more often than the cold settings. Published to a separate identifier.
    fun hotConfiguration(): JsonObject

    // called in NSClient mode only — apply the cold doc (everything except the hot state).
    suspend fun applyCold(configuration: NSRunningConfiguration)

    // called in NSClient mode only — apply the hot doc (what runs now on the master).
    fun applyHot(configuration: NSRunningConfiguration)
}
