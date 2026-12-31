package app.aaps.core.data.pump.defs

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

/**
 * The fixed name of a pump model. The saved treatments, Nightscout and the clients have it, so it never changes.
 *
 * A record only has to say which pump it came from. It keeps this name and not the limits of the pump. A name that this
 * build does not know stays as it is, for example from a pump whose driver was removed.
 */
@Serializable
@JvmInline
value class PumpModelId(val name: String) {

    override fun toString(): String = name

    companion object {

        /** Not a pump: the user made the record. */
        val USER = PumpModelId("USER")

        /** Not a pump: a daily total that AAPS calculated and keeps. */
        val CACHE = PumpModelId("CACHE")

        /** Null for a record that names no pump. */
        fun of(name: String?): PumpModelId? = name?.takeIf { it.isNotBlank() }?.let { PumpModelId(it) }
    }
}
