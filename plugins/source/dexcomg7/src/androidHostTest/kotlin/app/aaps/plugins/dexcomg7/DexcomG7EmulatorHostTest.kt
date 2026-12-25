package app.aaps.plugins.dexcomg7

import android.content.Context
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.identity.G7Gs1ApplicatorParser
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.shared.tests.SharedPreferencesMock
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever

/** What the host gives the driver and the screens with the `emulate_dexcom_g7` option file, and without it. */
class DexcomG7EmulatorHostTest : TestBase() {

    @Mock lateinit var config: Config
    @Mock lateinit var context: Context

    private val files = mutableMapOf<String, SharedPreferencesMock>()

    private fun host() = DexcomG7AndroidHost(context, config, { EmulatedBleCentral() }) { error("the log is not read here") }

    @BeforeEach
    fun setup() {
        whenever(context.applicationContext).thenReturn(context)
        whenever(context.getSharedPreferences(any(), any())).thenAnswer { files.getOrPut(it.getArgument(0)) { SharedPreferencesMock() } }
    }

    @Test
    fun `emulated sensors use files of their own, have certificates and no watch link`() {
        whenever(config.isEnabled(ExternalOptions.EMULATE_DEXCOM_G7)).thenReturn(true)
        val host = host()

        host.slotStore(null).saveIdentity(G7SensorIdentity(pin = "1001"))
        host.slotStore(G7CgmDrivers.STAGING_NAMESPACE).saveIdentity(G7SensorIdentity(pin = "2001"))

        assertThat(host.pairingCertsStore().load()).isNotNull()
        assertThat(host.slotStore(null).load()?.identity?.pin).isEqualTo("1001")
        assertThat(host.slotStore(G7CgmDrivers.STAGING_NAMESPACE).load()?.identity?.pin).isEqualTo("2001")
        assertThat(files.keys.filterNot { it.startsWith("emulated_") }).isEmpty()
        assertThat(host.watchTransport(rxBus)).isNull()
        assertThat(host.bluetoothOn()).isTrue()
    }

    /** In place of an applicator: the start wizard offers one of each kind. */
    @Test
    fun `one emulated sensor of each kind can be started, with the code of its applicator`() {
        whenever(config.isEnabled(ExternalOptions.EMULATE_DEXCOM_G7)).thenReturn(true)

        val sensors = host().emulatedSensors()

        assertThat(sensors.map { it.isNew }).containsExactly(true, false).inOrder()
        assertThat(sensors.map { it.name }).containsExactly("DX021001", "DX022001").inOrder()
        assertThat(sensors.map { G7Gs1ApplicatorParser.parse(it.applicatorCode)?.pin }).containsExactly("1001", "2001").inOrder()
    }

    @Test
    fun `without the option file the host uses the phone`() {
        val host = host()

        host.slotStore(null).saveIdentity(G7SensorIdentity(pin = "1001"))

        assertThat(host.pairingCertsStore().load()).isNull()
        assertThat(files.keys.filter { it.startsWith("emulated_") }).isEmpty()
        assertThat(host.watchTransport(rxBus)).isNotNull()
        assertThat(host.emulatedSensors()).isEmpty()
    }
}
