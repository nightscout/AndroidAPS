package app.aaps.plugins.dexcomg7.driver.oem

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceProfileRegistryTest {

    @Test
    fun samsung_requiresAdvOnFirstAttemptAndAutoConnectFromStart() {
        val s = DeviceProfileRegistry.SamsungDefault
        assertEquals(0, s.autoConnectFromAttempt)
        // Hard ADV gate only on attempt 0 (driver); flag still true for Samsung.
        assertTrue(s.requireAdvBeforeConnect)
        assertTrue(s.preConnectScanMs >= 8_000L)
    }

    @Test
    fun motorola_getsItsOwnProfileAndNotTheFallback() {
        val resolved = DeviceProfileRegistry.resolve(manufacturer = "motorola", model = "moto g84 5G")
        assertEquals(OemProfileId.MOTOROLA, resolved.id)
        assertEquals(DeviceProfileRegistry.MotorolaDefault, resolved)
    }

    @Test
    fun motorola_takesTheSamsungLessonOnBlindConnects() {
        // A blind hard connect without a fresh ADV is what cost minutes on this stack, exactly as it
        // did on Samsung. Wait for the advertisement, and let the platform hold the link from the
        // first attempt.
        val m = DeviceProfileRegistry.MotorolaDefault
        assertTrue(m.requireAdvBeforeConnect)
        assertEquals(0, m.autoConnectFromAttempt)
        assertTrue(m.preConnectScanMs >= 8_000L)
    }

    @Test
    fun motorola_isNotMistakenForPixelOrSamsung() {
        assertEquals(OemProfileId.PIXEL, DeviceProfileRegistry.resolve(manufacturer = "Google", model = "Pixel 8").id)
        assertEquals(OemProfileId.SAMSUNG, DeviceProfileRegistry.resolve(manufacturer = "samsung", model = "SM-S911B").id)
        assertEquals(OemProfileId.GENERIC_FALLBACK, DeviceProfileRegistry.resolve(manufacturer = "Xiaomi", model = "whatever").id)
    }

    @Test
    fun everyProfileIsReachableById() {
        OemProfileId.entries.forEach { id ->
            assertEquals(id, DeviceProfileRegistry.byId(id).id)
        }
    }

    @Test
    fun genericFallback_isTheSafestProfileNotTheBoldest() {
        // It is where every phone that is not a Pixel or a Samsung lands, so a blind connect must not
        // be its default. Two field logs — a Motorola and a CUBOT KING KONG MINI 3 — reached it.
        val g = DeviceProfileRegistry.GenericFallback
        assertTrue(g.requireAdvBeforeConnect)
        assertEquals(0, g.autoConnectFromAttempt)
        assertTrue(g.preConnectScanMs >= 8_000L)
    }

    @Test
    fun everyProfileWaitsForTheAdvertisementExceptPixel() {
        // Pixel is the one stack with field evidence that a direct connect works without it.
        assertTrue(DeviceProfileRegistry.SamsungDefault.requireAdvBeforeConnect)
        assertTrue(DeviceProfileRegistry.MotorolaDefault.requireAdvBeforeConnect)
        assertTrue(DeviceProfileRegistry.GenericFallback.requireAdvBeforeConnect)
    }

    @Test
    fun unknownOemFallsBackAndKeepsTheGuard() {
        val resolved = DeviceProfileRegistry.resolve(manufacturer = "CUBOT", model = "KINGKONG MINI 3")
        assertEquals(OemProfileId.GENERIC_FALLBACK, resolved.id)
        assertTrue(resolved.requireAdvBeforeConnect)
    }

    @Test
    fun `generic fallback lets an autoConnect wait 150 s and the other Android profiles keep 60 s`() {
        assertEquals(150_000L, DeviceProfileRegistry.GenericFallback.autoConnectTimeoutMs)
        assertEquals(60_000L, DeviceProfileRegistry.PixelDefault.autoConnectTimeoutMs)
        assertEquals(60_000L, DeviceProfileRegistry.SamsungDefault.autoConnectTimeoutMs)
        assertEquals(60_000L, DeviceProfileRegistry.MotorolaDefault.autoConnectTimeoutMs)
    }
}
