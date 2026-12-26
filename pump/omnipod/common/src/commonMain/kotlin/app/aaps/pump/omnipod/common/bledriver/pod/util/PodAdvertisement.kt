package app.aaps.pump.omnipod.common.bledriver.pod.util

import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType

/**
 * What a pod tells in the service ids it advertises. Dash and Omnipod 5 advertise in different ways, so [parse] takes
 * the [PodType].
 *
 * It has no Android types: the ids come as [BleUuid], from the Android scan classes today and from an
 * `Advertisement` of Bluetooth version 2 later. Both the Dash scan and the Omnipod 5 scan use it.
 *
 * Ported from PodAdvertisement.swift of OmnipodKit (loopandlearn/OmnipodKit). The Swift original throws on input it
 * cannot read; [parse] returns null for anything that is not the advertisement of a pod of the given type.
 */
@ConsistentCopyVisibility
data class PodAdvertisement private constructor(
    val podType: PodType,
    /** Dash only: the 32-bit pod id, from the fourth and the fifth id. */
    val podId: Long?,
    /** Dash only: the lot number, from the sixth and the seventh id. */
    val lotNo: Long?,
    /** Dash only: the sequence number of the pod, from the eighth and the ninth id. */
    val sequenceNo: Int?,
    /** Omnipod 5 only: the id of the controller, which is inside the one long id. */
    val pdmId: Long?,
    /** True when the pod is not paired with any controller yet: it still shows its placeholder id and can be paired. */
    val pairable: Boolean
) {

    companion object {

        private const val DASH_MAIN_SERVICE_UUID = "4024"
        private const val DASH_UNKNOWN_THIRD_SERVICE_UUID = "000a"
        private const val DASH_UNPAIRED_POD_ID_HIGH = "ffff"
        private const val DASH_UNPAIRED_POD_ID_LOW = "fffe"
        private const val O5_UNPAIRED_PDM_ID_HEX = "fffffffe"

        /**
         * Reads [serviceUuids], in the order the pod advertised them, as the advertisement of a pod of [podType].
         * Returns null when they are not: another number of ids, other fixed ids, an id that is no number.
         */
        fun parse(serviceUuids: List<BleUuid>, podType: PodType): PodAdvertisement? {
            if (serviceUuids.isEmpty()) return null
            return when (podType) {
                PodType.DASH      -> parseDash(serviceUuids)
                PodType.OMNIPOD_5 -> parseO5(serviceUuids)
                PodType.EROS,
                PodType.UNKNOWN   -> null
            }
        }

        /** The 4 hex digits of a 16-bit id inside its full form, `0000xxxx-0000-1000-8000-00805f9b34fb`. */
        private fun extractUuid16(uuid: BleUuid): String = uuid.value.substring(4, 8)

        private fun parseDash(serviceUuids: List<BleUuid>): PodAdvertisement? {
            if (serviceUuids.size != 9) return null
            if (extractUuid16(serviceUuids[0]) != DASH_MAIN_SERVICE_UUID) return null
            if (extractUuid16(serviceUuids[2]) != DASH_UNKNOWN_THIRD_SERVICE_UUID) return null

            val podIdHigh = extractUuid16(serviceUuids[3])
            val podIdLow = extractUuid16(serviceUuids[4])
            val podId = (podIdHigh + podIdLow).toLongOrNull(16) ?: return null

            // The lot number is 4 bytes, the sixth and the seventh id. A real pod showed it: its version answer has
            // the same number (PodAdvertisementTest).
            val lotNo = (extractUuid16(serviceUuids[5]) + extractUuid16(serviceUuids[6])).toLongOrNull(16) ?: return null

            val seqHex = extractUuid16(serviceUuids[7]) + extractUuid16(serviceUuids[8])
            if (seqHex.length < 3) return null
            val sequenceNo = seqHex.substring(2).toIntOrNull(16) ?: return null

            val pairable = podIdHigh.equals(DASH_UNPAIRED_POD_ID_HIGH, ignoreCase = true) &&
                podIdLow.equals(DASH_UNPAIRED_POD_ID_LOW, ignoreCase = true)

            return PodAdvertisement(
                podType = PodType.DASH,
                podId = podId,
                lotNo = lotNo,
                sequenceNo = sequenceNo,
                pdmId = null,
                pairable = pairable
            )
        }

        private fun parseO5(serviceUuids: List<BleUuid>): PodAdvertisement? {
            if (serviceUuids.size != 1) return null

            val idString = serviceUuids[0].value
            if (idString.length != 36) return null

            val pdmIdHex = idString.substring(26, 34)
            val pdmId = pdmIdHex.toLongOrNull(16) ?: return null
            val pairable = pdmIdHex.equals(O5_UNPAIRED_PDM_ID_HEX, ignoreCase = true)

            return PodAdvertisement(
                podType = PodType.OMNIPOD_5,
                podId = null,
                lotNo = null,
                sequenceNo = null,
                pdmId = pdmId,
                pairable = pairable
            )
        }
    }
}
