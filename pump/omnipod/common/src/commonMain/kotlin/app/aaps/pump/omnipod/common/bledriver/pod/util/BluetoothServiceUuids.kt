package app.aaps.pump.omnipod.common.bledriver.pod.util

import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType

/**
 * Centralized BLE service/characteristic UUIDs for Dash and Omnipod 5 pods, ported from
 * OmnipodKit's BluetoothServices.swift (loopandlearn/OmnipodKit).
 *
 * Dash and O5 share the same GATT *service* UUID and *command* characteristic UUID -
 * only the *data* characteristic and the pre-pairing advertisement UUID scheme differ.
 * The scan and the connection of both drivers read these values from here.
 */
object BluetoothServiceUuids {

    /** GATT service UUID, identical for Dash and O5. */
    const val SERVICE_UUID = "1A7E4024-E3ED-4464-8B7E-751E03D0DC5F"

    /** Command ("CMD") characteristic UUID, identical for Dash and O5. */
    const val COMMAND_CHARACTERISTIC_UUID = "1A7E2441-E3ED-4464-8B7E-751E03D0DC5F"

    /** Dash's data characteristic UUID. */
    const val DASH_DATA_CHARACTERISTIC_UUID = "1A7E2442-E3ED-4464-8B7E-751E03D0DC5F"

    /** O5's data characteristic UUID (differs from Dash's only in this one segment). */
    const val O5_DATA_CHARACTERISTIC_UUID = "1A7E2443-E3ED-4464-8B7E-751E03D0DC5F"

    /**
     * O5 Heartbeat service, used for pod keep-alive. Distinct from the main pod
     * service/characteristics above.
     */
    const val O5_HEARTBEAT_SERVICE_UUID = "7DED7A6C-CA72-46A7-A3A2-6061F6FDCAEB"
    const val O5_HEARTBEAT_ADVERTISEMENT_UUID = "ECF301E2-674B-4474-94D0-364F3AA653E6"
    const val O5_HEARTBEAT_CHARACTERISTIC_UUID = "7DED7A6D-CA72-46A7-A3A2-6061F6FDCAEB"

    /** The PDM id in the advertisement of an O5 pod that is not paired yet. After the pairing it is the id of the controller. */
    const val O5_UNPAIRED_PDM_ID = 0xFFFFFFFEL

    /** The last byte of the O5 advertisement UUID while the pod has nothing to report. */
    const val O5_ADVERTISEMENT_STATUS_NORMAL = 0

    /**
     * The last byte of the O5 advertisement UUID of a pod that has something to report. Seen on a paired pod that stopped
     * with a blockage (firmware 9.0.2, 2026-12-31), on a paired pod that stopped at 80 hours (public report in pull request
     * 2545 of LoopKit Loop), and on one new pod with an active alert (pull request 204 of loopandlearn OmnipodKit). In that
     * same pull request, three other new pods with the same alert advertised [O5_ADVERTISEMENT_STATUS_NORMAL].
     */
    const val O5_ADVERTISEMENT_STATUS_ATTENTION = 2

    /**
     * The meaning of 1 and 3 is not known. The official app looks for all four, for a new pod and for a paired one, as
     * reported in pull request 204 of loopandlearn OmnipodKit.
     */
    private val O5_ADVERTISEMENT_STATUSES = 0..3

    /** Builds the O5 advertisement UUID with the PDM id [pdmId], or [O5_UNPAIRED_PDM_ID] for a new pod, and [status] as its last byte. */
    fun o5AdvertisementUuidForPdmId(pdmId: Long, status: Int = O5_ADVERTISEMENT_STATUS_NORMAL): String =
        "CE1F923D-C539-48EA-7300-0A${(pdmId and 0xFFFFFFFFL).toString(16).uppercase().padStart(8, '0')}${status.toString(16).uppercase().padStart(2, '0')}"

    /**
     * Every UUID that an O5 pod with this PDM id can advertise, one for each status. A scan needs them all: with only one
     * it does not find a pod that advertises another status, such as a pod with a fault.
     */
    fun o5AdvertisementUuidsForPdmId(pdmId: Long): List<String> = O5_ADVERTISEMENT_STATUSES.map { o5AdvertisementUuidForPdmId(pdmId, it) }

    /** The data characteristic UUID to use for a given [podType] (Dash or O5). */
    fun dataCharacteristicUuid(podType: PodType): String = when (podType) {
        PodType.OMNIPOD_5 -> O5_DATA_CHARACTERISTIC_UUID
        else               -> DASH_DATA_CHARACTERISTIC_UUID
    }
}
