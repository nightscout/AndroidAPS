package app.aaps.implementation.queue

import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the command queue learns about Bluetooth on Android. */
@RunWith(RobolectricTestRunner::class)
class AndroidCommandExecutionPlatformTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val platform = AndroidCommandExecutionPlatform(context)

    @Test
    fun `Bluetooth switched off by the user is off`() {
        val adapter = shadowOf(context.getSystemService(BluetoothManager::class.java).adapter)
        adapter.setEnabled(true)
        assertThat(platform.isBluetoothOff()).isFalse()
        adapter.setEnabled(false)
        assertThat(platform.isBluetoothOff()).isTrue()
    }

    /** Android 13 took it away, so there the queue does not wait for the Bluetooth watchdog. */
    @Test
    @Config(sdk = [32])
    fun `AAPS can switch Bluetooth on before Android 13`() {
        assertThat(platform.canSwitchBluetoothOn).isTrue()
    }

    @Test
    @Config(sdk = [33])
    fun `AAPS cannot switch Bluetooth on from Android 13`() {
        assertThat(platform.canSwitchBluetoothOn).isFalse()
    }
}
