package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.keys.DexcomG7BooleanKey
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** What goes to the watch when the certificates come late, and when the plugin stops. */
class DexcomG7WatchHandoverTest : TestBase() {

    private val preferences: Preferences = mock()
    private val sent = mutableListOf<EventData.CgmWatchDirect>()
    private var certs: G7PairingCerts? = null
    private var asked = 0
    private var now = 1_000_000L

    private val handover by lazy {
        DexcomG7WatchHandover(
            preferences = preferences,
            rxBus = rxBus,
            aapsLogger = aapsLogger,
            transport = { sent += it },
            productionSession = { G7StoredSession(G7SensorIdentity(pin = "4826"), lastMac = MAC, sharedKey = ByteArray(16)) },
            pairingCerts = { certs },
            nowMs = { now },
            onCertificatesMissing = { asked++ },
        )
    }

    @BeforeEach
    fun setup() {
        whenever(preferences.get(DexcomG7BooleanKey.WatchDirect)).thenReturn(true)
        whenever(preferences.get(DexcomG7BooleanKey.WatchReadingsToLoop)).thenReturn(false)
        whenever(preferences.observe(DexcomG7BooleanKey.WatchDirect)).thenReturn(MutableStateFlow(true))
        whenever(preferences.observe(DexcomG7BooleanKey.WatchReadingsToLoop)).thenReturn(MutableStateFlow(false))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun handoverTest(test: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        handover.start(backgroundScope)
        assertThat(sent.single().active).isTrue()
        sent.clear()
        test()
    }

    private fun watchSaysCertificatesMissing() =
        rxBus.send(EventData.CgmWatchStatus(EventData.CgmWatchState.REFUSED, address = MAC, detail = "${G7PairingCerts.MESSAGE_MISSING}: test"))

    /** A download can end just when the plugin stops. */
    @Test
    fun `after a stop the sensor is not given to the watch again`() = handoverTest {
        handover.stop()
        assertThat(sent.single().active).isFalse()

        certs = CERTS
        handover.refresh("certificates")
        handover.resend("test")

        assertThat(sent).hasSize(1)
    }

    @Test
    fun `a start after a stop gives the sensor to the watch again`() = handoverTest {
        handover.stop()
        handover.start(backgroundScope)
        assertThat(sent.last().active).isTrue()
    }

    @Test
    fun `a watch without certificates starts a download when the phone has none and not at each message`() = handoverTest {
        watchSaysCertificatesMissing()
        assertThat(asked).isEqualTo(1)

        now += 60_000L
        watchSaysCertificatesMissing()
        assertThat(asked).isEqualTo(1)

        now += 5 * 60_000L
        watchSaysCertificatesMissing()
        assertThat(asked).isEqualTo(2)
        assertThat(sent).isEmpty()
    }

    @Test
    fun `a watch that missed the certificates of the phone gets them again`() = handoverTest {
        certs = CERTS
        watchSaysCertificatesMissing()
        // The watch answers the message with the certificates too: that must not go round and round.
        watchSaysCertificatesMissing()
        assertThat(sent.single().pairingCerts).isEqualTo(CERTS.encode())
        assertThat(asked).isEqualTo(0)
    }

    @Test
    fun `another problem of the watch asks for no certificates`() = handoverTest {
        rxBus.send(EventData.CgmWatchStatus(EventData.CgmWatchState.REFUSED, address = MAC, detail = "G7_AUTH: test"))
        assertThat(asked).isEqualTo(0)
        assertThat(sent).isEmpty()
    }

    private companion object {

        const val MAC = "AA:BB:CC:DD:EE:01"

        /** The right shape and no meaning. Never put real parts in a test. */
        fun part(): ByteArray = ByteArray(203) { i -> (listOf(0x30, 0x81, 200).getOrNull(i) ?: 1).toByte() }

        val CERTS = requireNotNull(G7PairingCerts.of(part(), part(), part()))
    }
}
