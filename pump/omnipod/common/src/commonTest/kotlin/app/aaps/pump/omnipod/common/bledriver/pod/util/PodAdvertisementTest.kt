package app.aaps.pump.omnipod.common.bledriver.pod.util

import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the driver reads from the service ids a pod advertises.
 *
 * The real advertisements are from AAPS logs (the scan logs each scan result):
 * - [NEW_DASH_POD]: a real Dash pod, firmware 4.10.0, before its activation, 2026-12-08, Galaxy Z Flip5 on Android 17.
 * - [PAIRED_DASH_POD]: a second device in range in that scan, which advertised as a Dash pod that is paired already.
 * - [NEW_OMNIPOD_5_POD]: a real Omnipod 5 pod before its pairing, firmware 9.0.3, Bluetooth firmware 6.0.2,
 *   2026-12-11. Another real Omnipod 5 pod advertised the same id on 2026-11-16; its firmware was not noted.
 *
 * A Dash id is the short form of an advertised service id, as `4024` for `00004024-0000-1000-8000-00805f9b34fb`.
 */
class PodAdvertisementTest {

    /** Takes the short form and the full form, as a scan of Bluetooth version 2 gives them. */
    private fun ids(vararg ids: String): List<BleUuid> = ids.map { BleUuid.of(it) }

    @Test
    fun `the advertisement of a new real Dash pod is read`() {
        val advertisement = PodAdvertisement.parse(ids(*NEW_DASH_POD), PodType.DASH)!!

        assertEquals(PodType.DASH, advertisement.podType)
        assertEquals(0xFFFFFFFEL, advertisement.podId)
        assertTrue(advertisement.pairable)
        // The same two numbers as in the version answer of this pod, see RealDashPodResponseTest.
        assertEquals(140117058L, advertisement.lotNo)
        assertEquals(2230645, advertisement.sequenceNo)
        assertNull(advertisement.pdmId)
    }

    @Test
    fun `a paired Dash pod gives its pod id and is not pairable`() {
        val advertisement = PodAdvertisement.parse(ids(*PAIRED_DASH_POD), PodType.DASH)!!

        assertEquals(0x1091L, advertisement.podId)
        assertFalse(advertisement.pairable)
    }

    @Test
    fun `a Dash advertisement has nine ids with 4024 first and 000a third`() {
        val eightIds = ids(*NEW_DASH_POD.copyOfRange(0, 8))
        val wrongFirst = ids("4025", *NEW_DASH_POD.copyOfRange(1, 9))
        val wrongThird = ids(NEW_DASH_POD[0], NEW_DASH_POD[1], "000b", *NEW_DASH_POD.copyOfRange(3, 9))

        assertNull(PodAdvertisement.parse(eightIds, PodType.DASH))
        assertNull(PodAdvertisement.parse(wrongFirst, PodType.DASH))
        assertNull(PodAdvertisement.parse(wrongThird, PodType.DASH))
    }

    @Test
    fun `the advertisement of a new real Omnipod 5 pod is read`() {
        val advertisement = PodAdvertisement.parse(ids(NEW_OMNIPOD_5_POD), PodType.OMNIPOD_5)!!

        assertEquals(PodType.OMNIPOD_5, advertisement.podType)
        assertEquals(0xFFFFFFFEL, advertisement.pdmId)
        assertTrue(advertisement.pairable)
        assertNull(advertisement.podId)
    }

    @Test
    fun `the driver scans for the id that a new real Omnipod 5 pod advertises`() {
        assertTrue(NEW_OMNIPOD_5_POD in BluetoothServiceUuids.o5AdvertisementUuidsForPdmId(BluetoothServiceUuids.O5_UNPAIRED_PDM_ID).map { it.lowercase() })
    }

    /** Not from a real pod: the id is built by the driver's own function for a paired pod. */
    @Test
    fun `an Omnipod 5 pod that is paired with a controller is not pairable`() {
        val pairedId = BluetoothServiceUuids.o5AdvertisementUuidForPdmId(0x1092L).lowercase()

        val advertisement = PodAdvertisement.parse(ids(pairedId), PodType.OMNIPOD_5)!!

        assertEquals(0x1092L, advertisement.pdmId)
        assertFalse(advertisement.pairable)
    }

    @Test
    fun `an Omnipod 5 pod is read with each status it can advertise`() {
        val newPod = BluetoothServiceUuids.o5AdvertisementUuidsForPdmId(BluetoothServiceUuids.O5_UNPAIRED_PDM_ID).map { it.lowercase() }
        val pairedPod = BluetoothServiceUuids.o5AdvertisementUuidsForPdmId(0x1092L)

        assertEquals((0..3).map { "ce1f923d-c539-48ea-7300-0afffffffe0$it" }, newPod)
        assertTrue(newPod.all { PodAdvertisement.parse(ids(it), PodType.OMNIPOD_5)!!.pairable })
        assertEquals(4, pairedPod.size)
        assertTrue(pairedPod.all { PodAdvertisement.parse(ids(it), PodType.OMNIPOD_5)!!.pdmId == 0x1092L })
    }

    @Test
    fun `an Omnipod 5 advertisement has one id`() {
        assertNull(PodAdvertisement.parse(ids(NEW_OMNIPOD_5_POD, NEW_OMNIPOD_5_POD), PodType.OMNIPOD_5))
        assertNull(PodAdvertisement.parse(emptyList(), PodType.OMNIPOD_5))
    }

    @Test
    fun `each pod type reads only its own advertisement`() {
        assertNull(PodAdvertisement.parse(ids(*NEW_DASH_POD), PodType.OMNIPOD_5))
        assertNull(PodAdvertisement.parse(ids(NEW_OMNIPOD_5_POD), PodType.DASH))
        assertNull(PodAdvertisement.parse(ids(*NEW_DASH_POD), PodType.EROS))
        assertNull(PodAdvertisement.parse(ids(*NEW_DASH_POD), PodType.UNKNOWN))
    }

    private companion object {

        val NEW_DASH_POD = arrayOf("4024", "2470", "000a", "ffff", "fffe", "085a", "0442", "0022", "0975")
        val PAIRED_DASH_POD = arrayOf("4024", "2470", "000a", "0000", "1091", "0899", "98d1", "0010", "cc1d")
        const val NEW_OMNIPOD_5_POD = "ce1f923d-c539-48ea-7300-0afffffffe00"
    }
}
