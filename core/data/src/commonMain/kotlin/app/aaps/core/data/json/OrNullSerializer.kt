package app.aaps.core.data.json

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull

/**
 * A part of a saved JSON state that reads as null when it cannot be read. Without it, one bad part makes the whole state
 * unreadable, and for a pump driver that means "not paired" after an update. Put it on the nested records of a saved
 * state: `@Serializable(with = XxxOrNull::class)`, with `object XxxOrNull : OrNullSerializer<Xxx>(Xxx.serializer())`.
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
