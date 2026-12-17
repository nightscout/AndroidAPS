package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.gatt.G7KeksNotify
import app.aaps.plugins.dexcomg7.driver.gatt.G7KeksNotifySource
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile

/**
 * The phone's Bluetooth client, on a link to an emulated sensor. It behaves as `G7GattClientAndroid` does: the calls
 * block, a failed connect and a write on a link that is down throw, and a lost link gives null to a thread that waits.
 *
 * The system has no pairing question for an emulated sensor: the bond is there at once.
 */
internal class EmulatedG7GattClient(
    private val sensors: G7EmulatedSensors,
    private val profile: OemDeviceProfile,
    private val clock: G7EmulatorClock,
) : G7GattClient, G7LinkPhone {

    /** Guards everything below, and the sensor on the other side. */
    private val lock = sensors.lock

    private var sensor: G7EmulatedSensor? = null
    private var link: G7SensorLink? = null
    private var connectCancelled = false

    private val login = ArrayDeque<G7KeksNotify>()
    private val control = ArrayDeque<ByteArray>()
    private val backfill = ArrayDeque<ByteArray>()

    override fun connect(deviceAddress: String, autoConnect: Boolean) {
        lock.withLock {
            link?.end(G7SensorLink.STATUS_CLOSED_BY_PHONE)
            link = null
            connectCancelled = false
            login.clear()
            control.clear()
            backfill.clear()
            sensor = sensors.find(deviceAddress)
        }
        val timeoutMs = if (autoConnect) maxOf(profile.connectTimeoutMs, profile.autoConnectTimeoutMs) else profile.connectTimeoutMs
        val endMs = clock.elapsedMs() + timeoutMs
        while (true) {
            lock.withLock {
                check(!connectCancelled) { "G7_GATT: connect cancelled" }
                link = sensor?.connect(this)
                if (link != null) return
            }
            check(clock.elapsedMs() < endMs) { "G7_GATT: connect/discover timeout ${timeoutMs}ms" }
            clock.sleep(CONNECT_POLL_MS)
        }
    }

    override fun disconnect() = lock.withLock {
        connectCancelled = true
        link?.end(G7SensorLink.STATUS_CLOSED_BY_PHONE)
        Unit
    }

    override fun isConnected(): Boolean = lock.withLock { link?.isUp() == true }

    override fun lastLinkDownStatus(): Int? = lock.withLock { link?.apply { isUp() }?.downStatus }

    override fun writeAuthentication(payload: ByteArray?) = write(payload) { writeAuthentication(it) }

    override fun writeExtraData(payload: ByteArray?) = write(payload) { writeExtraData(it) }

    override fun writeControl(payload: ByteArray?) = write(payload) { writeControl(it) }

    override fun enableControlNotifications() = onLink { turnControlOn() }

    override fun enableControlIndications() = onLink { turnControlOn() }

    override fun enableBackfillNotifications() = onLink { turnBackfillOn() }

    override fun isBonded(): Boolean = lock.withLock { sensor?.saysBonded == true }

    override fun createBond(): Boolean = lock.withLock {
        if (link?.isUp() == true) link?.bonded()
        isBonded()
    }

    override fun awaitBondComplete(timeoutMs: Long): Boolean = isBonded()

    /** Android closes the link of a device whose bond is removed. */
    override fun removeBond(): Boolean = lock.withLock {
        sensor?.removePhoneBond()
        link?.end(G7SensorLink.STATUS_CLOSED_BY_PHONE)
        !isBonded()
    }

    override fun awaitKeksNotify(timeoutMs: Long): G7KeksNotify? = await(login, timeoutMs)

    override fun awaitNotify(timeoutMs: Long): ByteArray? = awaitKeksNotify(timeoutMs)?.payload

    override fun awaitControlNotify(timeoutMs: Long): ByteArray? = await(control, timeoutMs)

    override fun awaitBackfillNotify(timeoutMs: Long): ByteArray? = await(backfill, timeoutMs)

    // ---------------- what the sensor sends. Called with the lock held ----------------

    override fun onAuthentication(payload: ByteArray) {
        login += G7KeksNotify(G7KeksNotifySource.AUTHENTICATION, payload)
    }

    override fun onExtraData(payload: ByteArray) {
        login += G7KeksNotify(G7KeksNotifySource.EXTRA_DATA, payload)
    }

    override fun onControl(payload: ByteArray) {
        control += payload
    }

    override fun onBackfill(payload: ByteArray) {
        backfill += payload
    }

    private fun write(payload: ByteArray?, send: G7SensorLink.(ByteArray) -> Unit) {
        if (payload != null && payload.isNotEmpty()) onLink { send(payload) }
    }

    private fun onLink(action: G7SensorLink.() -> Unit) = lock.withLock {
        checkNotNull(link?.takeIf { it.isUp() }) { "G7_GATT: not connected" }.action()
    }

    /** What came before the link went down can still be read, as on Android. */
    private fun <T> await(queue: ArrayDeque<T>, timeoutMs: Long): T? {
        val endMs = clock.elapsedMs() + timeoutMs
        while (true) {
            lock.withLock {
                queue.removeFirstOrNull()?.let { return it }
                if (link?.isUp() != true) return null
            }
            if (clock.elapsedMs() >= endMs) return null
            clock.sleep(POLL_MS)
        }
    }

    private companion object {

        const val CONNECT_POLL_MS = 100L
        const val POLL_MS = 20L
    }
}
