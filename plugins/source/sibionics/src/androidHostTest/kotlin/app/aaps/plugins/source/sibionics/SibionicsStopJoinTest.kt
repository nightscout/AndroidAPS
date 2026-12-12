package app.aaps.plugins.source.sibionics

import android.os.Handler
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class SibionicsStopJoinTest {

    private class FakeOps : SibionicsGattClient.Ops {
        override fun connect(): Boolean = true
        override fun disconnect() = Unit
        override fun discoverServices(): Boolean = true
        override fun enableNotifications(): Boolean = true
        override fun write(bytes: ByteArray): Boolean = true
        override fun readBattery(): Boolean = true
        override fun close() = Unit
    }

    private class RecordingListener : SibionicsBleManager.Listener {
        override fun onReadings(readings: List<SibionicsBleManager.EmittedReading>) = Unit
        override fun onStatus(status: String) = Unit
        override fun onBattery(percent: Int?) = Unit
        override fun onError(message: String) = Unit
        override fun onDisconnected() = Unit
    }

    @Test
    fun stopWaitsForTheWorkerToFinish() {
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:04", null, SibionicsConstants.Variant.EU, "Sibionics2_004")
        val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-join-" + System.nanoTime()).apply { mkdirs() }
        val transport = SibionicsGattClient("SIBI:test", FakeOps(), object : SibionicsGattClient.Listener {
            override fun onConnected() = Unit
            override fun onServicesReady() = Unit
            override fun onPacket(bytes: ByteArray) = Unit
            override fun onWriteResult(ok: Boolean) = Unit
            override fun onBattery(percent: Int?) = Unit
            override fun onDisconnected(status: Int) = Unit
        })
        val manager = SibionicsBleManager(record, registry, transport, RecordingListener(), dir)
        val handler = SibionicsBleManager::class.java.getDeclaredField("handler")
            .apply { isAccessible = true }
            .get(manager) as Handler
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        handler.post {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        val stopped = CountDownLatch(1)
        Thread {
            manager.stop()
            stopped.countDown()
        }.start()
        assertFalse("stop returned while the worker was still running", stopped.await(300, TimeUnit.MILLISECONDS))

        release.countDown()
        assertTrue(stopped.await(5, TimeUnit.SECONDS))
    }
}
