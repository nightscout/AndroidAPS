package info.nightscout.pump.combov2

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.google.common.truth.Truth.assertThat
import info.nightscout.comboctl.android.AndroidBluetoothDevice
import info.nightscout.comboctl.base.BluetoothAddress
import info.nightscout.comboctl.base.BluetoothException
import info.nightscout.comboctl.base.ConnectionMode.AUTHENTICATED
import info.nightscout.comboctl.base.ConnectionMode.INSECURE
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

/** Some phones connect to the pump only with an authenticated connection (#5496). */
class AndroidBluetoothDeviceTest {

    private val context: Context = mock { on { checkPermission(any(), any(), any()) } doReturn 0 }
    private var bond = BluetoothDevice.BOND_BONDED

    private fun workingSocket(): BluetoothSocket = mock {
        on { inputStream } doReturn mock()
        on { outputStream } doReturn mock()
    }

    private fun failingSocket(): BluetoothSocket = mock { on { connect() } doAnswer { throw IOException("read failed") } }

    /** As a real socket: connect() blocks, and only close() ends it. */
    private fun hangingSocket(): BluetoothSocket {
        val closed = CountDownLatch(1)
        return mock {
            on { connect() } doAnswer {
                if (!closed.await(10, TimeUnit.SECONDS)) error("nobody closed the socket")
                throw IOException("socket closed")
            }
            on { close() } doAnswer { closed.countDown() }
        }
    }

    private fun phone(insecure: () -> BluetoothSocket, authenticated: () -> BluetoothSocket): BluetoothDevice = mock {
        on { bondState } doAnswer { bond }
        on { createInsecureRfcommSocketToServiceRecord(any()) } doAnswer { insecure() }
        on { createRfcommSocketToServiceRecord(any()) } doAnswer { authenticated() }
    }

    private fun pump(phone: BluetoothDevice): AndroidBluetoothDevice {
        val adapter: BluetoothAdapter = mock { on { getRemoteDevice(any<String>()) } doReturn phone }
        return AndroidBluetoothDevice(context, adapter, BluetoothAddress(List(6) { it.toByte() }), attemptLimit = 200.milliseconds, bondLimit = 200.milliseconds)
    }

    @Test
    fun aPhoneThatConnectsAsBeforeKeepsItsMode() {
        val phone = phone(::workingSocket, ::workingSocket)

        assertThat(pump(phone).connect(listOf(INSECURE, AUTHENTICATED))).isEqualTo(INSECURE)

        verify(phone, never()).createRfcommSocketToServiceRecord(any())
    }

    @Test
    fun anAttemptThatHangsGivesTheOtherModeItsChance() {
        val hanging = hangingSocket()
        val phone = phone({ hanging }, ::workingSocket)

        assertThat(pump(phone).connect(listOf(INSECURE, AUTHENTICATED))).isEqualTo(AUTHENTICATED)

        verify(phone, times(1)).createInsecureRfcommSocketToServiceRecord(any())
    }

    @Test
    fun aPairedPumpIsNeverTriedInAnotherMode() {
        val phone = phone(::failingSocket, ::workingSocket)

        assertThrows<BluetoothException> { pump(phone).connect(listOf(INSECURE)) }

        verify(phone, times(5)).createInsecureRfcommSocketToServiceRecord(any())
        verify(phone, never()).createRfcommSocketToServiceRecord(any())
    }

    @Test
    fun aPumpPairedInTheOtherModeUsesOnlyThatMode() {
        val phone = phone(::workingSocket, ::workingSocket)

        assertThat(pump(phone).connect(listOf(AUTHENTICATED))).isEqualTo(AUTHENTICATED)

        verify(phone, never()).createInsecureRfcommSocketToServiceRecord(any())
    }

    @Test
    fun withoutTheBluetoothPairingThereIsNoAuthenticatedAttempt() {
        bond = BluetoothDevice.BOND_BONDING
        val phone = phone(::failingSocket, ::workingSocket)

        assertThrows<BluetoothException> { pump(phone).connect(listOf(INSECURE, AUTHENTICATED)) }

        verify(phone, never()).createRfcommSocketToServiceRecord(any())
    }
}
