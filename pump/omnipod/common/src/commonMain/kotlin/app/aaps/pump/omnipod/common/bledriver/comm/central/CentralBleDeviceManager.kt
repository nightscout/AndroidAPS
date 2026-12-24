package app.aaps.pump.omnipod.common.bledriver.comm.central

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanFailFoundTooManyException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.BleDiscoveredDevice
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.PodScanner
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.util.PodAdvertisement
import app.aaps.pump.omnipod.common.keys.DashBooleanPreferenceKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The scan and the bond of the Dash driver on Bluetooth version 2. The Omnipod 5 driver uses it for the bond, and has
 * a scan of its own (`O5CentralRadio`).
 *
 * The rules are those of the old code: a bond is asked for only when the user turned bonding on and the phone has
 * Android 15 or later, and the connect goes on whether the bond came or not. The setting is for Dash only: the
 * Omnipod 5 driver never asks for a bond.
 */
class CentralBleDeviceManager(
    private val central: BleCentral,
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    /** How long a scan listens before it takes what it found. */
    private val scanDuration: Duration = SCAN_DURATION,
    /** Whether to bond at all: the phone must be able to ([podBondingSupported]). False for Omnipod 5. */
    private val bondingSupported: Boolean = podBondingSupported()
) : BleDeviceManager {

    private val bondingWanted: Boolean
        get() = bondingSupported && preferences.get(DashBooleanPreferenceKey.UseBonding)

    /**
     * Bonds with the pod when bonding is wanted and there is no bond yet, and waits for its end, at most [BOND_TIMEOUT].
     * The old code waited that long without looking at the result. A bond that did not come is logged, and the connect
     * is tried anyway, as before.
     */
    override fun ensureBondedIfRequired(podAddress: String): Boolean {
        if (!bondingWanted) return true
        // Null where the system pairs by itself.
        val bonding = central.bonding ?: return true
        val result = runBlocking { bonding.createBond(DeviceId(podAddress), BOND_TIMEOUT) }
        aapsLogger.debug(LTag.PUMPBTCOMM, "Bonding with pod resulted $result")
        return true
    }

    /**
     * Removes the bond of a pod that is gone, when the phone has one. It does not ask if bonding is wanted now: the
     * user may have turned it off after the bond was made, and the bond of a pod that is gone has no use.
     */
    override fun removeBond(podAddress: String) {
        // Null where the system pairs by itself.
        val bonding = central.bonding ?: return
        val device = DeviceId(podAddress)
        val result = runBlocking {
            if (bonding.bondState(device).first() == BondState.NONE) null else bonding.removeBond(device)
        } ?: return
        aapsLogger.debug(LTag.PUMPBTCOMM, "Remove bond resulted $result")
    }

    /** False only on a phone with no Bluetooth LE. Bluetooth that is off or not allowed shows when the driver connects. */
    override fun isBluetoothAvailable(): Boolean = central.adapterState.value != AdapterState.UNSUPPORTED

    override fun createPodScanner(): PodScanner = CentralPodScanner(central, aapsLogger, scanDuration)

    companion object {

        val SCAN_DURATION = 5.seconds
        private val BOND_TIMEOUT = 10.seconds
    }
}

/**
 * The scan for one Dash pod. It listens for the whole time and then takes what it found, so that two new pods in
 * range are seen as two.
 */
class CentralPodScanner(
    private val central: BleCentral,
    private val aapsLogger: AAPSLogger,
    private val scanDuration: Duration
) : PodScanner {

    /**
     * @throws ScanException when no pod with [podID] was found, or the scan could not run (Bluetooth off, not allowed)
     * @throws ScanFailFoundTooManyException when more than one was found
     */
    override fun scanForPod(serviceUUID: String?, podID: Long): BleDiscoveredDevice {
        val filter = ScanFilter(services = listOfNotNull(serviceUUID?.let { BleUuid.of(it) }))
        aapsLogger.debug(LTag.PUMPBTCOMM, "Scanning with filter: $filter")
        val found = central.advertisementsIn(filter, scanDuration)
        aapsLogger.debug(LTag.PUMPBTCOMM, "ScanCollector looking for podID: $podID")
        val pods = found.filter { advertisement ->
            val pod = PodAdvertisement.parse(advertisement.serviceUuids, PodType.DASH)
            aapsLogger.debug(LTag.PUMPBTCOMM, "Scan found: ${advertisement.device.value} ${advertisement.serviceUuids.map { it.value }} rssi=${advertisement.rssi}: $pod")
            pod?.podId == podID
        }.map { FoundPod(it.device.value) }
        return when (pods.size) {
            0    -> throw ScanException("Not found")
            1    -> pods[0]
            else -> throw ScanFailFoundTooManyException(pods)
        }
    }
}

/** A pod that a scan found. The address is the device id of Bluetooth version 2 as it is. */
class FoundPod(override val address: String) : BleDiscoveredDevice

/**
 * Listens for [duration] and returns what advertised in that time, each device once, with its last advertisement.
 * A pod scan listens for the whole time and does not stop at the first pod, so that two pods in range are seen as two.
 *
 * @throws ScanException when the scan could not run (Bluetooth off, not allowed)
 */
fun BleCentral.advertisementsIn(filter: ScanFilter, duration: Duration): Collection<Advertisement> {
    val found = LinkedHashMap<DeviceId, Advertisement>()
    try {
        runBlocking { withTimeoutOrNull(duration) { scan(filter).collect { found[it.device] = it } } }
    } catch (e: BleException) {
        throw ScanException("The scan could not run: ${e.failure}")
    }
    return found.values
}
