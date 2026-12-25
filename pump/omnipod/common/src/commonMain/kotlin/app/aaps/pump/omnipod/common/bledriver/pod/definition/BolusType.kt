package app.aaps.pump.omnipod.common.bledriver.pod.definition

import app.aaps.core.data.model.BS
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

@Serializable(with = BolusTypeSerializer::class)
enum class BolusType {
    DEFAULT, SMB, BASAL_CORRECTION, PRIMING;

    // Null for BASAL_CORRECTION: it has no AAPS equivalent and must never be synced as a bolus.
    fun toBolusInfoBolusType(): BS.Type? {
        return when (this) {
            DEFAULT           -> BS.Type.NORMAL
            SMB               -> BS.Type.SMB
            PRIMING           -> BS.Type.PRIMING
            BASAL_CORRECTION  -> null
        }
    }

    companion object {

        fun fromBolusInfoBolusType(type: BS.Type): BolusType {
            return when (type) {
                BS.Type.SMB     -> SMB
                BS.Type.PRIMING -> PRIMING
                BS.Type.NORMAL  -> DEFAULT
            }
        }
    }
}

/**
 * The name of the bolus type. "NORMAL" is read as [BolusType.DEFAULT]: the pod state that AAPS 3.x saved has it, because
 * this field was `BS.Type` then. Keep it while updates from AAPS 3.x are supported.
 */
internal object BolusTypeSerializer : KSerializer<BolusType> {

    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.aaps.pump.omnipod.common.BolusType", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: BolusType) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): BolusType {
        val name = decoder.decodeString()
        return if (name == "NORMAL") BolusType.DEFAULT else BolusType.valueOf(name)
    }
}

