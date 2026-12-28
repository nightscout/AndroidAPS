package app.aaps.plugins.dexcomg7.driver.oem

/**
 * BLE/runtime knobs for a phone OEM family (Q9 v1).
 * Per-OEM BLE defaults; do not hardcode GATT here.
 */
data class OemDeviceProfile(
    val id: OemProfileId,
    /** GATT connect attempt timeout. Values above ~30 s only bind when autoConnect=true;
     *  Android's hard connect (autoConnect=false) gives up around 30 s. */
    val connectTimeoutMs: Long,
    /**
     * How long an Android `autoConnect=true` connect may wait before the session gives up on it.
     * The wait costs almost nothing: the radio keeps a background accept-list connect open.
     *
     * The real bound is `max(connectTimeoutMs, autoConnectTimeoutMs)`. 60 s was the fixed value for
     * every profile. A field snoop log from a GENERIC_FALLBACK phone (2026-11-14) showed that there
     * the blind autoConnect is the normal way each 5 min cycle connects, with only 7-25 s of margin
     * inside 60 s; a wake-up at +76 s was missed and cost a whole cycle.
     */
    val autoConnectTimeoutMs: Long = 60_000L,
    /** Max connect attempts before surfacing failure. */
    val connectRetryCount: Int,
    /** Delay between connect retries. */
    val connectRetryDelayMs: Long,
    /** When true, `DexcomG7SessionService` runs as a connectedDevice foreground service. */
    val useForegroundService: Boolean,
    /** Faster / denser reconnect backoff when true. */
    val aggressiveReconnect: Boolean,
    /**
     * Sleep after GATT [android.bluetooth.BluetoothGatt.close] before next connectGatt.
     * Ob1/Samsung: avoids status 133/147 races on immediate reconnect.
     */
    val postCloseSettleMs: Long = 2_000L,
    /** Pause after stopScan / ADV sighting before connectGatt (Ob1 CONNECT_NOW ≈ 500 ms). */
    val scanHandoffMs: Long = 500L,
    /**
     * On reconnect attempts, LE-scan until the target MAC advertises (or timeout).
     * 0 = skip (MAC-only connectGatt).
     */
    val preConnectScanMs: Long = 0L,
    /** Android forgets the sensor's services when a link ends, so the next connect reads them again. */
    val useGattRefresh: Boolean = false,
    /**
     * Use connectGatt(autoConnect=true) when attempt index >= this.
     * -1 = never (hard connect only).
     */
    val autoConnectFromAttempt: Int = -1,
    /** Optional pause after services discovered before CCCD (Ob1 Samsung pairing workaround). */
    val postDiscoverDelayMs: Long = 0L,
    /**
     * When true and [preConnectScanMs] > 0, abort connect on ADV miss for **attempt 0 only**
     * (see driver). Later attempts connect by known MAC after a best-effort scan.
     */
    val requireAdvBeforeConnect: Boolean = false,
    /** Wait for the sensor's next cycle with a connect that stays in place. Null: with a scan, as an Android phone does. */
    val standingConnect: StandingConnect? = null,
)

/**
 * How a device waits for the sensor's next cycle without a scan, see `standing` of `G7BleSessionSkeleton`.
 */
data class StandingConnect(
    /** The least time between two of them, counted from the start of the one before. */
    val minGapMs: Long,
    /** The longest time the device scans at the start of a session before it places the first one. */
    val startupScanMs: Long,
    /** After one that ended without a reading: scan one window before the next one. */
    val scanAfterMiss: Boolean,
)

enum class OemProfileId {
    PIXEL,
    SAMSUNG,
    MOTOROLA,
    APPLE,
    GENERIC_FALLBACK,
}
