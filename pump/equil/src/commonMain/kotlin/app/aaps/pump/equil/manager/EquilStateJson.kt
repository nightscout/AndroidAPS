package app.aaps.pump.equil.manager

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The JSON of the saved pump state (`EquilStringKey.State`). Gson wrote it before, and this reads what Gson wrote and
 * writes what Gson can read (`EquilStateJsonTest`, with states saved on a real phone):
 * - Gson left a null field out and wrote every other field: `explicitNulls` off, `encodeDefaults` on.
 * - Gson skipped a key it did not know: `ignoreUnknownKeys`.
 * - Gson read an enum name it did not know as null. With `coerceInputValues` the field keeps its default: null for most
 *   enums, DISCONNECTED for the connection state, which the load sets anyway.
 * - A nested record that cannot be read is null, and the rest of the state is kept (`OrNullSerializer`). Here Gson
 *   failed on the whole state, and the driver then started as not paired.
 */
internal val equilStateJson: Json = Json {
    explicitNulls = false
    encodeDefaults = true
    ignoreUnknownKeys = true
    coerceInputValues = true
    allowSpecialFloatingPointValues = true
}

/**
 * A [Duration] as Gson wrote a joda `Duration`, the field `iMillis` of the joda class: `{"iMillis":3600000}`. The saved
 * pump state holds the basal schedule this way, and an update must read the state the old build saved.
 */
object JodaDurationSerializer : KSerializer<Duration> {

    @Serializable
    private class JodaDuration(val iMillis: Long)

    override val descriptor: SerialDescriptor = JodaDuration.serializer().descriptor

    override fun serialize(encoder: Encoder, value: Duration) =
        encoder.encodeSerializableValue(JodaDuration.serializer(), JodaDuration(value.inWholeMilliseconds))

    override fun deserialize(decoder: Decoder): Duration = decoder.decodeSerializableValue(JodaDuration.serializer()).iMillis.milliseconds
}

/**
 * A part of the saved pump state that reads as null when it cannot be read. Without this, one bad part makes the whole
 * state unreadable, and the driver starts as not paired.
 */
abstract class OrNullSerializer<T : Any>(private val serializer: KSerializer<T>) : KSerializer<T?> {

    override val descriptor: SerialDescriptor = serializer.nullable.descriptor

    override fun serialize(encoder: Encoder, value: T?) = encoder.encodeSerializableValue(serializer.nullable, value)

    override fun deserialize(decoder: Decoder): T? {
        val element = (decoder as JsonDecoder).decodeJsonElement()
        if (element is JsonNull) return null
        return try {
            decoder.json.decodeFromJsonElement(serializer, element)
        } catch (_: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException, and so is a failed check of the class
            null
        }
    }
}
