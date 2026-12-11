package app.aaps.pump.omnipod.common.bledriver.comm.central

import android.os.Build
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleUuid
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The scan and the bond of the Dash driver on Bluetooth version 2.
 *
 * The rules are those of the old code: a bond is asked for only when the user turned bonding on and the phone has
 * Android 15 or later, and the connect goes on whether the bond came or not.
 */
class CentralBleDeviceManager(
    private val central: BleCentral,
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    /** How long a scan listens before it takes what it found. */
    private val scanDuration: Duration = SCAN_DURATION,
    private val androidVersion: Int = Build.VERSION.SDK_INT
) : BleDeviceManager {

    private val bondingWanted: Boolean
        get() = preferences.get(DashBooleanPreferenceKey.UseBonding) && androidVersion >= Build.VERSION_CODES.VANILLA_ICE_CREAM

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

    override fun removeBond(podAddress: String) {
        if (!bondingWanted) return
        val result = runBlocking { central.bonding?.removeBond(DeviceId(podAddress)) }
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
        val found = LinkedHashMap<DeviceId, Advertisement>()
        try {
            runBlocking { withTimeoutOrNull(scanDuration) { central.scan(filter).collect { found[it.device] = it } } }
        } catch (e: BleException) {
            throw ScanException("The scan could not run: ${e.failure}")
        }
        aapsLogger.debug(LTag.PUMPBTCOMM, "ScanCollector looking for podID: $podID")
        val pods = found.values.filter { advertisement ->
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

    private class FoundPod(override val address: String) : BleDiscoveredDevice
}
