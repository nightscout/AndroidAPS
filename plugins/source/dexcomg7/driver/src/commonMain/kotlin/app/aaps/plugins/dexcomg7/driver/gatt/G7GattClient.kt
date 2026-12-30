package app.aaps.plugins.dexcomg7.driver.gatt

/**
 * The link to the sensor as the session uses it: blocking calls from the one thread of the session.
 *
 * What the sensor sends goes to three separate queues: login (Authentication and ExtraData), Control and backfill.
 * [awaitKeksNotify], [awaitControlNotify] and [awaitBackfillNotify] wait for the next packet of theirs. The end of the
 * link ends all three waits, also the one that [disconnect] makes from another thread.
 */
interface G7GattClient {
    /**
     * Connect + discover + Auth/Extra CCCD until ready.
     * @param autoConnect Ob1 CONNECT path — true after hard-connect failures on flaky stacks
     */
    fun connect(deviceAddress: String, autoConnect: Boolean = false)
    fun disconnect()
    fun isConnected(): Boolean

    /**
     * The status the platform gave when the link of the current connect went down, or null if it did
     * not go down yet or the platform does not say. On Android this is the GATT status of
     * `STATE_DISCONNECTED`: 19 means the sensor closed the link itself, 8 is a supervision timeout.
     * The session uses it to tell a sensor that went back to sleep from a lost link.
     */
    fun lastLinkDownStatus(): Int? = null

    fun writeAuthentication(payload: ByteArray?)
    fun writeExtraData(payload: ByteArray?)
    fun writeControl(payload: ByteArray?)

    /**
     * Enable Control CCCD for the EGV path.
     * Prefer **notifications** (Juggluco Dex path); fall back to indications (Ob1) if the write fails.
     */
    fun enableControlNotifications()

    /**
     * Force Control **indications** (Ob1). Used when NOTIFY CCCD succeeded but no Control
     * traffic arrives (silent firmware/stack mismatch).
     */
    fun enableControlIndications()

    /**
     * Enable notifications on ProbablyBackfill (Ob1 `setupNotification(ProbablyBackfill)`).
     */
    fun enableBackfillNotifications()

    /** True when the phone is bonded with the sensor. Always false on iOS, which does not tell an app. */
    fun isBonded(): Boolean

    /**
     * Bonds with the sensor of this link and waits for the end of it. The phone may ask the user. The notifications of
     * the login are off while the bond is made and on again after it, as Juggluco does it.
     *
     * @return true when the phone is bonded and the login can go on. Also true at once where the system bonds by itself
     *   (iOS).
     */
    fun bond(timeoutMs: Long): Boolean

    /**
     * Removes the bond of the phone with the sensor.
     * Used when KEKS AuthStatus rejects (`authenticated != 1`) while the phone is still bonded —
     * otherwise the next reconnect short-auths / stalls with sensor `bonded=1`.
     * Also works between two links, on the device of the last link: the user's bond repair runs
     * there, never during a link (`G7BondRepair`).
     *
     * ⚠️ ASYNC IMPACT: may drop the GATT link; caller should treat as reconnect trigger.
     * @return true if already unbonded or removeBond returned true
     */
    fun removeBond(): Boolean

    /** Waits for the next packet of the login, with the characteristic it came on. */
    fun awaitKeksNotify(timeoutMs: Long): G7KeksNotify?

    /**
     * Block until next Control characteristic indication/notification (EGV path).
     * Separate from [awaitKeksNotify] so KEKS and EGV do not cross-consume packets.
     */
    fun awaitControlNotify(timeoutMs: Long): ByteArray?

    /**
     * Block until next ProbablyBackfill notification (history stream).
     */
    fun awaitBackfillNotify(timeoutMs: Long): ByteArray?
}
