package info.nightscout.pump.combov2

import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import com.google.common.truth.Truth.assertThat
import info.nightscout.comboctl.base.BluetoothAddress
import info.nightscout.comboctl.base.ConnectionMode
import info.nightscout.comboctl.base.CurrentTbrState
import info.nightscout.comboctl.base.InvariantPumpData
import info.nightscout.comboctl.base.Nonce
import info.nightscout.comboctl.base.incrementTxNonce
import kotlinx.datetime.UtcOffset
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

/**
 * The nonce of the packets to the pump (#5521). The pump refuses a nonce that is not higher than the last one, so the
 * saved nonce must always be at least as high as each nonce that was used.
 */
class AAPSPumpStateStoreTest {

    /** A store in memory that counts the saves that the caller has to wait for. */
    private class FakeStore : KeyValueStore by mock() {

        val values = mutableMapOf<String, Any>()
        var commits = 0

        private val editor = object : KeyValueStore.Editor by mock() {
            override fun remove(key: String) {
                values.remove(key)
            }

            override fun putString(key: String, value: String) {
                values[key] = value
            }

            override fun putInt(key: String, value: Int) {
                values[key] = value
            }

            override fun putLong(key: String, value: Long) {
                values[key] = value
            }

            override fun putBoolean(key: String, value: Boolean) {
                values[key] = value
            }
        }

        override fun edit(block: KeyValueStore.Editor.() -> Unit) = editor.block()

        override suspend fun editAndSave(block: KeyValueStore.Editor.() -> Unit) {
            edit(block)
            commits++
        }

        override fun contains(key: String) = key in values
        override fun getString(key: String, defaultValue: String) = values[key] as String? ?: defaultValue
        override fun getInt(key: String, defaultValue: Int) = values[key] as Int? ?: defaultValue
        override fun getLong(key: String, defaultValue: Long) = values[key] as Long? ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean) = values[key] as Boolean? ?: defaultValue
    }

    private val address = BluetoothAddress(List(6) { it.toByte() })
    private val sp = FakeStore()
    private var store = AAPSPumpStateStore(sp)

    private fun nonce(number: Int) = if (number == 0) Nonce.nullNonce() else Nonce.nullNonce().getIncrementedNonce(number)
    private fun Nonce.number() = take(4).foldIndexed(0) { i, sum, byte -> sum + ((byte.toInt() and 0xFF) shl (8 * i)) }
    private fun createPumpState() = store.createPumpState(address, InvariantPumpData.nullData(), UtcOffset.ZERO, CurrentTbrState.NoTbrOngoing)

    /** The app is killed: only what was saved is left. */
    private fun restart() {
        store = AAPSPumpStateStore(sp)
    }

    @BeforeEach
    fun pair() {
        createPumpState()
        store.setCurrentTxNonce(address, nonce(1))
        sp.commits = 0
    }

    @Test
    fun eachPacketHasTheNextNonce() {
        val used = List(1200) { store.incrementTxNonce(address).number() }

        assertThat(used).isEqualTo((2..1201).toList())
    }

    @Test
    fun mostPacketsNeedNoSave() {
        repeat(1000) { store.incrementTxNonce(address) }

        assertThat(sp.commits).isAtMost(2)
    }

    /** At any packet the app can be killed, and the next one must still have a higher nonce. */
    @Test
    fun noNonceIsUsedTwiceAfterARestart() {
        var highest = 1
        for (packets in listOf(0, 1, 2, 499, 500, 501, 502, 1003)) {
            repeat(packets) { highest = store.incrementTxNonce(address).number() }
            restart()
            val next = store.incrementTxNonce(address).number()
            assertThat(next).isGreaterThan(highest)
            highest = next
        }
    }

    /** The older app versions saved each nonce as it is. */
    @Test
    fun theNonceOfAnOlderVersionIsContinued() {
        sp.values["combov2-nonce-key"] = nonce(70_000).toString()
        restart()

        assertThat(store.incrementTxNonce(address).number()).isEqualTo(70_001)
    }

    /** ComboCtl skips nonces when the pump does not accept a connection request. */
    @Test
    fun aSkipIsSaved() {
        store.incrementTxNonce(address, 500)
        val used = store.incrementTxNonce(address).number()
        assertThat(used).isEqualTo(502)
        restart()

        assertThat(store.incrementTxNonce(address).number()).isGreaterThan(used)
    }

    /** A settings import removes the pump state, and the backup brings it back. Packets can go out in between. */
    @Test
    fun anImportDoesNotBringBackAUsedNonce() {
        val backup = store.createBackup()!!
        var used = 0
        repeat(1200) { used = store.incrementTxNonce(address).number() }
        sp.values.clear()

        store.applyBackup(backup)
        restart()

        assertThat(store.incrementTxNonce(address).number()).isGreaterThan(used)
    }

    /** Users update the app and do not pair again (#5496). */
    @Test
    fun aPumpPairedWithAnOlderVersionKeepsItsConnectionMode() {
        assertThat(store.getConnectionMode(address)).isEqualTo(ConnectionMode.INSECURE)
    }

    @Test
    fun theConnectionModeBelongsToThePairing() {
        store.setConnectionMode(address, ConnectionMode.AUTHENTICATED)
        restart()
        assertThat(store.getConnectionMode(address)).isEqualTo(ConnectionMode.AUTHENTICATED)

        val backup = store.createBackup()!!
        sp.values.clear()
        store.applyBackup(backup)
        assertThat(store.getConnectionMode(address)).isEqualTo(ConnectionMode.AUTHENTICATED)

        store.deletePumpState(address)
        createPumpState()
        assertThat(store.getConnectionMode(address)).isEqualTo(ConnectionMode.INSECURE)
    }

    /** A new pairing starts with a nonce of its own, not with the one of the pump before. */
    @Test
    fun aNewPairingStartsAgain() {
        repeat(50) { store.incrementTxNonce(address) }
        store.deletePumpState(address)
        assertThat(store.hasAnyPumpState()).isFalse()

        createPumpState()
        store.setCurrentTxNonce(address, nonce(1))

        assertThat(store.incrementTxNonce(address).number()).isEqualTo(2)
    }

    /** Android also reports the end of a pairing with another Combo, for example an old one. */
    @Test
    fun theEndOfAnotherPairingKeepsTheStateOfThePump() {
        assertThat(store.deletePumpState(BluetoothAddress(List(6) { (it + 1).toByte() }))).isFalse()
        assertThat(store.hasAnyPumpState()).isTrue()

        assertThat(store.deletePumpState(address)).isTrue()
        assertThat(store.hasAnyPumpState()).isFalse()
    }
}
