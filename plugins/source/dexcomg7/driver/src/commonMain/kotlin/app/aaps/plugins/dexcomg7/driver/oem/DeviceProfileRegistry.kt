package app.aaps.plugins.dexcomg7.driver.oem

import app.aaps.plugins.dexcomg7.driver.G7Log
import app.aaps.plugins.dexcomg7.driver.session.G7BleSessionCyclePolicy

/**
 * Resolves OEM BLE defaults from [g7DeviceManufacturer] / [g7DeviceModel].
 */
object DeviceProfileRegistry {

    const val LOG_MARKER = "DEXCOM_G7_OEM_PROFILE"

    /** Pixel 6/7/8 family. */
    val PixelDefault: OemDeviceProfile = OemDeviceProfile(
        id = OemProfileId.PIXEL,
        connectTimeoutMs = 30_000L,
        connectRetryCount = 3,
        connectRetryDelayMs = 2_000L,
        useForegroundService = true,
        aggressiveReconnect = false,
        postCloseSettleMs = 2_000L,
        scanHandoffMs = 500L,
        preConnectScanMs = 2_000L,
        useGattRefresh = true,
        autoConnectFromAttempt = 2,
        postDiscoverDelayMs = 0L,
    )

    /**
     * Samsung S22–S25 — patient connect / reconnect (status 147 / 133 common).
     * Field logs: blind autoConnect=false without fresh ADV → 147; success needed ADV + autoConnect.
     */
    val SamsungDefault: OemDeviceProfile = OemDeviceProfile(
        id = OemProfileId.SAMSUNG,
        connectTimeoutMs = 45_000L,
        connectRetryCount = 5,
        connectRetryDelayMs = 10_000L,
        useForegroundService = true,
        aggressiveReconnect = true,
        postCloseSettleMs = 6_000L,
        scanHandoffMs = 500L,
        preConnectScanMs = 8_000L,
        useGattRefresh = true,
        autoConnectFromAttempt = 0,
        postDiscoverDelayMs = 1_000L,
        requireAdvBeforeConnect = true,
    )

    /**
     * Motorola — same failure as Samsung, and it used to land on [GenericFallback].
     *
     * The fallback connects on attempt 0 even when the pre-connect scan hears nothing
     * (`requireAdvBeforeConnect` defaults to false) and only reaches for `autoConnect` from the third
     * attempt. That is the exact combination the Samsung profile exists to avoid: a blind hard
     * connect without a fresh advertisement fails, and the retry ladder then costs minutes. So this
     * profile takes the two settings that fixed Samsung — wait for the ADV, and let the platform
     * hold the connection with `autoConnect` from the first attempt — with a scan window long enough
     * to actually hear a sensor that advertises on its own duty cycle.
     */
    val MotorolaDefault: OemDeviceProfile = OemDeviceProfile(
        id = OemProfileId.MOTOROLA,
        connectTimeoutMs = 45_000L,
        connectRetryCount = 5,
        connectRetryDelayMs = 8_000L,
        useForegroundService = true,
        aggressiveReconnect = true,
        postCloseSettleMs = 4_000L,
        scanHandoffMs = 500L,
        preConnectScanMs = 8_000L,
        useGattRefresh = true,
        autoConnectFromAttempt = 0,
        postDiscoverDelayMs = 1_000L,
        requireAdvBeforeConnect = true,
    )

    /**
     * Unknown OEM — conservative everywhere, including the advertisement gate.
     *
     * It used to be conservative on timeouts only: `requireAdvBeforeConnect` was left at its false
     * default and `autoConnectFromAttempt` at 2, so an unknown phone connected blind on the first two
     * attempts after a 3 s scan. That is the combination the Samsung profile exists to avoid, and two
     * independent field logs landed on it — a Motorola and a CUBOT KING KONG MINI 3 — because this is
     * where every phone that is not a Pixel or a Samsung ends up. Being the default, it has to be the
     * safest of the three, not the boldest.
     */
    val GenericFallback: OemDeviceProfile = OemDeviceProfile(
        id = OemProfileId.GENERIC_FALLBACK,
        connectTimeoutMs = 60_000L,
        // Covers a sensor wake-up that comes late in the 5 min cycle. See the KDoc of the field.
        autoConnectTimeoutMs = 150_000L,
        connectRetryCount = 5,
        connectRetryDelayMs = 8_000L,
        useForegroundService = true,
        aggressiveReconnect = true,
        postCloseSettleMs = 4_000L,
        scanHandoffMs = 500L,
        preConnectScanMs = 8_000L,
        useGattRefresh = true,
        autoConnectFromAttempt = 0,
        postDiscoverDelayMs = 1_000L,
        requireAdvBeforeConnect = true,
    )

    /**
     * A watch that reads the sensor itself (direct to watch): [GenericFallback], with an
     * `autoConnect` that may wait for a whole sensor cycle.
     *
     * The watch waits for each cycle with one standing connect and does not scan (see
     * `standing` of `G7BleSessionSkeleton`). The connect is placed about 10 s after
     * a reading and the next one comes 5 min after it, so 150 s would end the wait too early, every
     * time.
     *
     * 630 s is two cycles and half a minute. One cycle is not enough: a connect placed at any other
     * moment (after an app start, after a missed reading) can miss the first wake-up of the sensor
     * and must still be there for the second. On a Galaxy Watch 5 a connect placed 36 s before a
     * wake-up missed it and caught the next one after 340 s.
     */
    val Watch: OemDeviceProfile = GenericFallback.copy(
        autoConnectTimeoutMs = 630_000L,
        standingConnect = StandingConnect(
            minGapMs = G7BleSessionCyclePolicy.STANDING_CONNECT_MIN_GAP_MS,
            startupScanMs = G7BleSessionCyclePolicy.STANDING_CONNECT_STARTUP_SCAN_MS,
            scanAfterMiss = true,
        ),
    )

    /**
     * iPhone. UNVERIFIED: no real sensor has been read with it yet.
     *
     * iOS stops an app in the background and runs it again only for a Bluetooth event. A scan wait needs timers, and
     * those stand still then. So the iPhone waits with one connect that has no time limit: iOS keeps it at no cost and
     * wakes the app when the sensor is there. It is placed at once, also at the start of a session: iOS, not the
     * driver, decides how hard to listen.
     *
     * The pauses for Android's Bluetooth are zero. The central waits for the end of the last link by itself.
     */
    val Apple: OemDeviceProfile = OemDeviceProfile(
        id = OemProfileId.APPLE,
        connectTimeoutMs = 60_000L,
        autoConnectTimeoutMs = NO_LIMIT_MS,
        connectRetryCount = 5,
        connectRetryDelayMs = 2_000L,
        useForegroundService = false,
        aggressiveReconnect = false,
        postCloseSettleMs = 0L,
        scanHandoffMs = 0L,
        preConnectScanMs = 0L,
        useGattRefresh = false,
        autoConnectFromAttempt = 0,
        postDiscoverDelayMs = 0L,
        standingConnect = StandingConnect(minGapMs = 10_000L, startupScanMs = 0L, scanAfterMiss = false),
    )

    /** Longer than a [kotlin.time.Duration] can say, so it becomes an endless one. */
    private const val NO_LIMIT_MS = Long.MAX_VALUE

    fun byId(id: OemProfileId): OemDeviceProfile = when (id) {
        OemProfileId.PIXEL -> PixelDefault
        OemProfileId.SAMSUNG -> SamsungDefault
        OemProfileId.MOTOROLA -> MotorolaDefault
        OemProfileId.APPLE -> Apple
        OemProfileId.GENERIC_FALLBACK -> GenericFallback
    }

    /**
     * Picks a profile for the running device (or [override]).
     * Always logs [LOG_MARKER] for logcat / QA grepping.
     */
    fun resolve(
        manufacturer: String = g7DeviceManufacturer(),
        model: String = g7DeviceModel(),
        override: OemProfileId? = null,
    ): OemDeviceProfile {
        val profile = when {
            override != null -> byId(override)
            isPixel(manufacturer) -> PixelDefault
            isSamsung(manufacturer) -> SamsungDefault
            isMotorola(manufacturer) -> MotorolaDefault
            isApple(manufacturer) -> Apple
            else -> GenericFallback
        }
        G7Log.i(
            "$LOG_MARKER id=${profile.id} manufacturer=$manufacturer model=$model " +
                "override=$override connectTimeoutMs=${profile.connectTimeoutMs} " +
                "retry=${profile.connectRetryCount} " +
                "fgsFlag=${profile.useForegroundService} aggressiveReconnect=${profile.aggressiveReconnect} " +
                "settleMs=${profile.postCloseSettleMs} preScanMs=${profile.preConnectScanMs} " +
                "autoConnectFrom=${profile.autoConnectFromAttempt} " +
                "requireAdv=${profile.requireAdvBeforeConnect}",
        )
        return profile
    }

    private fun isPixel(manufacturer: String): Boolean {
        val m = manufacturer.lowercase()
        return m.contains("google")
    }

    private fun isSamsung(manufacturer: String): Boolean {
        val m = manufacturer.lowercase()
        return m.contains("samsung")
    }

    /** The reported manufacturer stays "motorola" on these phones, whoever owns the brand. */
    private fun isMotorola(manufacturer: String): Boolean {
        val m = manufacturer.lowercase()
        return m.contains("motorola")
    }

    private fun isApple(manufacturer: String): Boolean = manufacturer.lowercase() == "apple"
}
