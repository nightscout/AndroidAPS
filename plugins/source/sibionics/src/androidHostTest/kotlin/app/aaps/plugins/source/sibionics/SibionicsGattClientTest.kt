package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SibionicsGattClientTest {

    private class FakeOps : SibionicsGattClient.Ops {
        val events = mutableListOf<String>()
        var writeResult = true
        var connectResult = true
        var battery = 64

        override fun connect(): Boolean { events += "connect"; return connectResult }
        override fun disconnect() { events += "disconnect" }
        override fun discoverServices(): Boolean { events += "discover"; return true }
        override fun enableNotifications(): Boolean { events += "notify"; return true }
        override fun write(bytes: ByteArray): Boolean { events += "write:" + bytes.joinToString(","); return true }
        override fun readBattery(): Boolean { events += "battery-read"; return true }
        override fun close() { events += "close" }
    }

    private class RecordingListener : SibionicsGattClient.Listener {
        val events = mutableListOf<String>()
        override fun onConnected() { events += "connected" }
        override fun onServicesReady() { events += "ready" }
        override fun onPacket(bytes: ByteArray) { events += "packet:" + bytes.joinToString(",") }
        override fun onWriteResult(ok: Boolean) { events += "writeResult:$ok" }
        override fun onBattery(percent: Int?) { events += "battery:$percent" }
        override fun onDisconnected(status: Int) { events += "disconnected:$status" }
        override fun onError(message: String) { events += "error:$message" }
    }

    @Test
    fun servicesAreDiscoveredAndNotificationsEnabledInOrder() {
        val ops = FakeOps()
        val listener = RecordingListener()
        val client = SibionicsGattClient("SIBI:test", ops, listener)
        client.connect(0)

        client.onEvent(SibionicsGattClient.Event.ConnectionState(client.generation, 2))
        client.onEvent(SibionicsGattClient.Event.Services(0))
        client.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))

        assertEquals(listOf("connect", "discover", "notify"), ops.events)
        assertEquals(listOf("connected", "ready"), listener.events)
    }

    @Test
    fun aFailedConnectIsReportedInsteadOfStayingSilent() {
        val ops = FakeOps().apply { connectResult = false }
        val listener = RecordingListener()
        val client = SibionicsGattClient("SIBI:test", ops, listener)

        client.connect(0)

        assertEquals(listOf("connect"), ops.events)
        assertTrue(listener.events.contains("error:Sibionics connect failed"))
    }

    @Test
    fun staleGenerationPacketsAndCallbacksAreRejected() {
        val listener = RecordingListener()
        val client = SibionicsGattClient("SIBI:test", FakeOps(), listener)
        client.connect(0)
        val oldGeneration = client.generation

        client.disconnect()
        assertFalse(client.generation == oldGeneration)
        client.onEvent(SibionicsGattClient.Event.Packet(oldGeneration, byteArrayOf(1, 2)))
        client.onEvent(SibionicsGattClient.Event.ConnectionState(oldGeneration, 2))

        assertFalse(listener.events.any { it.startsWith("packet") })
        assertFalse(listener.events.any { it == "connected" })
    }

    @Test
    fun onlyOneWriteIsInFlightUntilTheResultArrives() {
        val ops = FakeOps()
        val client = SibionicsGattClient("SIBI:test", ops, RecordingListener())
        client.connect(0)
        client.onEvent(SibionicsGattClient.Event.ConnectionState(client.generation, 2))
        client.onEvent(SibionicsGattClient.Event.Services(0))
        client.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))

        assertTrue(client.write(byteArrayOf(1)))
        assertTrue(client.write(byteArrayOf(2)))
        assertEquals(1, ops.events.count { it.startsWith("write:") })

        client.onEvent(SibionicsGattClient.Event.WriteResult(client.generation, 0))
        assertEquals(2, ops.events.count { it.startsWith("write:") })
        client.onEvent(SibionicsGattClient.Event.WriteResult(client.generation, 0))
        assertEquals(2, ops.events.count { it.startsWith("write:") })
    }

    @Test
    fun notificationsAndBatteryAreForwardedToTheListener() {
        val ops = FakeOps()
        val listener = RecordingListener()
        val client = SibionicsGattClient("SIBI:test", ops, listener)
        client.connect(0)
        client.onEvent(SibionicsGattClient.Event.ConnectionState(client.generation, 2))
        client.onEvent(SibionicsGattClient.Event.Services(0))
        client.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))

        client.onEvent(SibionicsGattClient.Event.Packet(client.generation, byteArrayOf(0xAA.toByte(), 0x55.toByte())))
        client.onEvent(SibionicsGattClient.Event.Battery(client.generation, ops.battery))

        assertTrue(listener.events.contains("packet:-86,85"))
        assertTrue(listener.events.contains("battery:64"))
    }

    private class CountingOps(private val refusals: Int) : SibionicsGattClient.Ops {
        var writeAttempts = 0
        var connectCount = 0
        override fun connect(): Boolean { connectCount++; return true }
        override fun disconnect() = Unit
        override fun discoverServices(): Boolean = true
        override fun enableNotifications(): Boolean = true
        override fun write(bytes: ByteArray): Boolean { writeAttempts++; return writeAttempts > refusals }
        override fun readBattery(): Boolean = true
        override fun close() = Unit
    }

    @Test
    fun aRefusedWriteIsRetriedUntilTheStackAcceptsIt() {
        val retries = ArrayDeque<() -> Unit>()
        val ops = CountingOps(refusals = 2)
        val listener = RecordingListener()
        val client = SibionicsGattClient("SIBI:test", ops, listener) { _, block -> retries.addLast(block) }
        client.connect(0)
        client.onEvent(SibionicsGattClient.Event.ConnectionState(client.generation, 2))
        client.onEvent(SibionicsGattClient.Event.Services(0))
        client.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))

        assertTrue(client.write(byteArrayOf(1)))
        assertEquals(1, ops.writeAttempts)

        retries.removeFirst().invoke()
        assertEquals(2, ops.writeAttempts)
        retries.removeFirst().invoke()
        assertEquals(3, ops.writeAttempts)

        client.onEvent(SibionicsGattClient.Event.WriteResult(client.generation, 0))
        assertTrue(listener.events.contains("writeResult:true"))
    }

    @Test
    fun aFailedWriteResultIsRetriedBeforeTheQueueMovesOn() {
        val retries = ArrayDeque<() -> Unit>()
        val ops = FakeOps()
        val listener = RecordingListener()
        val client = SibionicsGattClient("SIBI:test", ops, listener) { _, block -> retries.addLast(block) }
        client.connect(0)
        client.onEvent(SibionicsGattClient.Event.ConnectionState(client.generation, 2))
        client.onEvent(SibionicsGattClient.Event.Services(0))
        client.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))

        client.write(byteArrayOf(1))
        client.write(byteArrayOf(2))
        client.onEvent(SibionicsGattClient.Event.WriteResult(client.generation, 1))
        assertEquals(1, ops.events.count { it.startsWith("write:") })

        retries.removeFirst().invoke()
        assertEquals(2, ops.events.count { it.startsWith("write:") })
        assertFalse(listener.events.contains("writeResult:true"))

        client.onEvent(SibionicsGattClient.Event.WriteResult(client.generation, 0))
        assertTrue(listener.events.contains("writeResult:true"))
        assertEquals(3, ops.events.count { it.startsWith("write:") })
    }

    @Test
    fun afterTwelveRetriesTheFailureIsReported() {
        val retries = ArrayDeque<() -> Unit>()
        val ops = CountingOps(refusals = Int.MAX_VALUE)
        val listener = RecordingListener()
        val client = SibionicsGattClient("SIBI:test", ops, listener) { _, block -> retries.addLast(block) }
        client.connect(0)
        client.onEvent(SibionicsGattClient.Event.ConnectionState(client.generation, 2))
        client.onEvent(SibionicsGattClient.Event.Services(0))
        client.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))

        client.write(byteArrayOf(1))
        var guard = 0
        while (retries.isNotEmpty() && guard++ < 100) retries.removeFirst().invoke()

        assertEquals(1 + SibionicsGattClient.WRITE_RETRY_MAX_ATTEMPTS, ops.writeAttempts)
        assertTrue(listener.events.contains("writeResult:false"))
    }
}
