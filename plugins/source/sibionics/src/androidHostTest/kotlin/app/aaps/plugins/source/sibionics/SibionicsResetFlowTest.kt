package app.aaps.plugins.source.sibionics

import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class SibionicsResetFlowTest {

    private class FakeOps : SibionicsGattClient.Ops {
        val events = mutableListOf<String>()
        val writes = mutableListOf<ByteArray>()
        override fun connect(): Boolean = true
        override fun disconnect() = Unit
        override fun discoverServices(): Boolean = true
        override fun enableNotifications(): Boolean = true
        override fun write(bytes: ByteArray): Boolean {
            events += "write"
            writes += bytes
            return true
        }

        override fun readBattery(): Boolean = true
        override fun close() = Unit
    }

    private class RecordingListener : SibionicsBleManager.Listener {
        val reminders = mutableListOf<Triple<Long, Long, Long>>()
        val statuses = mutableListOf<String>()
        var expired = 0
        var resetSent = 0
        override fun onReadings(readings: List<SibionicsBleManager.EmittedReading>) = Unit
        override fun onStatus(status: String) {
            statuses += status
        }

        override fun onBattery(percent: Int?) = Unit
        override fun onError(message: String) = Unit
        override fun onDisconnected() = Unit
        override fun onResetReminder(dueAtMs: Long, hardDeadlineMs: Long, nowMs: Long) {
            reminders += Triple(dueAtMs, hardDeadlineMs, nowMs)
        }

        override fun onSensorExpired() {
            expired++
        }

        override fun onResetSent() {
            resetSent++
        }
    }

    private class Fixture(
        autoResetDays: Int? = null,
        variant: SibionicsConstants.Variant = SibionicsConstants.Variant.SIBIONICS2,
    ) {
        var nowMs = START_MS
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(
            null,
            "AA:BB:CC:DD:EE:01",
            null,
            variant,
            "Sibionics_2_001",
        )
        val ops = FakeOps()
        val listener = RecordingListener()
        private val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-reset-" + System.nanoTime()).apply { mkdirs() }
        val transport = SibionicsGattClient("SIBI:test", ops, object : SibionicsGattClient.Listener {
            override fun onConnected() = Unit
            override fun onServicesReady() = Unit
            override fun onPacket(bytes: ByteArray) = Unit
            override fun onWriteResult(ok: Boolean) = Unit
            override fun onBattery(percent: Int?) = Unit
            override fun onDisconnected(status: Int) = Unit
        })
        val manager: SibionicsBleManager

        init {
            registry.saveStartTimeMs(record.sensorId, START_MS)
            autoResetDays?.let { registry.saveAutoResetDays(record.sensorId, it) }
            manager = SibionicsBleManager(
                record,
                registry,
                transport,
                listener,
                dir,
                post = { it.run() },
                clock = { nowMs },
            )
            manager.start()
        }

        fun ready() {
            transport.onEvent(SibionicsGattClient.Event.ConnectionState(transport.generation, 2))
            transport.onEvent(SibionicsGattClient.Event.Services(0))
            transport.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))
        }

        /** The sensor's answer to a sign-in it took, as Juggluco lists it: 04 01 00 03 F8. */
        fun signInAccepted() {
            val answer = SibionicsProtocol.encrypt(byteArrayOf(0x04, 0x01, 0x00, 0x03, 0xF8.toByte()))
            transport.onEvent(SibionicsGattClient.Event.Packet(transport.generation, answer))
        }

        fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

        fun live(rawGlucose: Int = 100) {
            val index = ((nowMs - START_MS) / SibionicsConstants.READING_INTERVAL_MS).toInt()
            val eventMs = START_MS + index * SibionicsConstants.READING_INTERVAL_MS
            transport.onEvent(
                SibionicsGattClient.Event.Packet(
                    transport.generation,
                    v120Frame(index, eventMs / 1000, rawGlucose),
                ),
            )
            repeat(4) { transport.onEvent(SibionicsGattClient.Event.WriteResult(transport.generation, 0)) }
        }

        val sensorId: String
            get() = record.sensorId
    }

    @Test
    fun aReminderIsShownOnceAheadOfTheResetPoint() {
        val f = Fixture()
        f.ready()
        f.nowMs = START_MS + 22 * SibionicsConstants.DAY_MS - SibionicsResetPolicy.REMINDER_LEAD_MS

        f.live()
        assertEquals(1, f.listener.reminders.size)
        assertEquals(f.nowMs, f.listener.reminders.single().third)
        assertEquals(f.nowMs, f.registry.loadResetReminderAtMs(f.sensorId))
        assertEquals(0, f.listener.resetSent)

        f.nowMs += SibionicsConstants.READING_INTERVAL_MS
        f.live()
        assertEquals(1, f.listener.reminders.size)
        f.manager.stop()
    }

    @Test
    fun aPostponedReminderWaitsForThePostponementToRunOut() {
        val f = Fixture()
        f.ready()
        f.nowMs = START_MS + 22 * SibionicsConstants.DAY_MS - SibionicsResetPolicy.REMINDER_LEAD_MS
        f.registry.postponeReset(f.sensorId, f.nowMs + SibionicsResetPolicy.POSTPONE_MS)

        f.live()
        assertEquals(0, f.listener.reminders.size)

        f.nowMs += SibionicsResetPolicy.POSTPONE_MS + SibionicsConstants.READING_INTERVAL_MS
        f.live()
        assertEquals(1, f.listener.reminders.size)
        f.manager.stop()
    }

    @Test
    fun thePersistedAutoResetDaysMoveTheReminderWindow() {
        val nineDays = START_MS + 9 * SibionicsConstants.DAY_MS - SibionicsResetPolicy.REMINDER_LEAD_MS
        val early = Fixture(autoResetDays = 9)
        early.ready()
        early.nowMs = nineDays
        early.live()
        assertEquals(1, early.listener.reminders.size)
        early.manager.stop()

        val defaultDays = Fixture()
        defaultDays.ready()
        defaultDays.nowMs = nineDays
        defaultDays.live()
        assertEquals(0, defaultDays.listener.reminders.size)
        defaultDays.manager.stop()
    }

    @Test
    fun theHardDeadlineForcesAResetAndReportsExpiry() {
        val f = Fixture()
        f.ready()
        f.nowMs = START_MS + SibionicsConstants.SIBIONICS2_EXPECTED_LIFETIME_MS -
            SibionicsResetPolicy.EXPECTED_END_GUARD_MS + SibionicsConstants.READING_INTERVAL_MS

        f.live()

        assertEquals(1, f.listener.expired)
        assertEquals(1, f.listener.resetSent)
        assertTrue(
            f.ops.writes.any {
                it.contentEquals(SibionicsProtocol.buildMaintenanceResetPacket(SibionicsConstants.Variant.SIBIONICS2))
            },
        )
        assertEquals(f.nowMs + SibionicsBleManager.AUTO_RESET_BACKOFF_MS, f.registry.loadAutoResetNotBeforeMs(f.sensorId))
        assertFalse(f.registry.isResetRequested(f.sensorId))
        f.manager.stop()
    }

    @Test
    fun aResetRequestedWithoutALinkIsSentAfterTheSensorTakesTheSignIn() {
        val f = Fixture()
        val reset = SibionicsProtocol.buildMaintenanceResetPacket(SibionicsConstants.Variant.SIBIONICS2)
        assertTrue(f.manager.requestReset())
        assertTrue(f.ops.writes.isEmpty())
        assertTrue(f.registry.isResetRequested(f.sensorId))
        assertTrue(f.listener.statuses.contains("reset-queued"))

        f.ready()

        // Only the sign-in goes out first: the transmitter does not take a reset before it.
        assertEquals(1, f.ops.writes.size)
        assertFalse(f.ops.writes.single().contentEquals(reset))
        assertEquals(0, f.listener.resetSent)

        f.transport.onEvent(SibionicsGattClient.Event.WriteResult(f.transport.generation, 0))
        f.signInAccepted()

        assertEquals(1, f.listener.resetSent)
        assertEquals(2, f.ops.writes.size)
        assertTrue(f.ops.writes.last().contentEquals(reset))
        assertFalse(f.listener.statuses.contains("Activating"))
        assertFalse(f.registry.isResetRequested(f.sensorId))
        f.manager.stop()
    }

    @Test
    fun theSignInIsAnsweredWithTheActivationWhenNoResetWaits() {
        val f = Fixture()
        f.ready()
        f.transport.onEvent(SibionicsGattClient.Event.WriteResult(f.transport.generation, 0))
        f.signInAccepted()

        assertEquals(0, f.listener.resetSent)
        assertEquals(2, f.ops.writes.size)
        assertTrue(f.listener.statuses.contains("Activating"))
        f.manager.stop()
    }

    @Test
    fun anEuSensorAnnouncesExpiryWithoutSendingAReset() {
        val f = Fixture(variant = SibionicsConstants.Variant.EU)
        f.ready()
        f.nowMs = START_MS + SibionicsConstants.Variant.EU.expectedLifetimeMs

        f.live()

        assertEquals(1, f.listener.expired)
        assertEquals(0, f.listener.resetSent)
        assertFalse(
            f.ops.writes.any {
                it.contentEquals(SibionicsProtocol.buildMaintenanceResetPacket(SibionicsConstants.Variant.EU))
            },
        )
        f.manager.stop()
    }

    @Test
    fun anExpiredSensorIsAnnouncedWithoutANewPage() {
        val f = Fixture(variant = SibionicsConstants.Variant.EU)
        f.ready()
        f.nowMs = START_MS + SibionicsConstants.Variant.EU.expectedLifetimeMs

        f.idle(SibionicsBleManager.EXPIRY_CHECK_INTERVAL_MS + 1)

        assertEquals(1, f.listener.expired)
        f.manager.stop()
    }

    private companion object {
        const val START_MS = 1_700_000_000_000L
    }
}

private fun v120Frame(index: Int, seconds: Long, rawGlucose: Int): ByteArray {
    val plain = ByteArray(18)
    plain[0] = 17
    plain[1] = 0x08
    plain[2] = 1
    plain[3] = (index and 0xFF).toByte()
    plain[4] = ((index shr 8) and 0xFF).toByte()
    for (i in 0..3) plain[5 + i] = (seconds shr (8 * i)).toByte()
    plain[13] = (rawGlucose and 0xFF).toByte()
    plain[14] = ((rawGlucose shr 8) and 0xFF).toByte()
    plain[15] = 0x20
    plain[17] = SibionicsProtocol.checksum(plain, 17)
    return SibionicsProtocol.encrypt(plain)
}
