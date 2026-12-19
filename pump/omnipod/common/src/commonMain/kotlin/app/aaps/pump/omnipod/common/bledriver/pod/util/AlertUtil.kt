package app.aaps.pump.omnipod.common.bledriver.pod.util

import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType

object AlertUtil {

    /** The alerts set in [encoded], in the order of [AlertType]. */
    fun decodeAlertSet(encoded: Byte): Set<AlertType> {
        val encodedInt = encoded.toInt() and 0xff

        return AlertType.entries
            .filter { it != AlertType.UNKNOWN } // 0xff && <something> will always be true
            .filter { (it.value.toInt() and 0xff) and encodedInt != 0 }
            .toSet()
    }

    fun encodeAlertSet(alertSet: Set<AlertType>): Byte =
        alertSet.fold(0) { out, slot ->
            out or (slot.value.toInt() and 0xff)
        }.toByte()
}
