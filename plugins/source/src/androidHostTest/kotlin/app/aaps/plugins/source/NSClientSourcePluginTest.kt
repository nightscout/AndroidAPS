package app.aaps.plugins.source

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class NSClientSourcePluginTest : TestBase() {

    private lateinit var nsClientSourcePlugin: NSClientSourcePlugin

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var config: Config
    @Mock lateinit var preferences: Preferences

    @BeforeEach
    fun setup() {
        nsClientSourcePlugin = NSClientSourcePlugin(rh, aapsLogger, config, mock(), preferences)
    }

    @Test
    fun `plugin is created`() {
        assertThat(nsClientSourcePlugin).isNotNull()
    }

    // ---- A client has no sensor of its own: it gives the answer of the master ----

    @Test
    fun `on a client a fingerstick goes to the sensor when the master says so`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(preferences.get(BooleanNonKey.SensorCalibrationOnMainPhone)).thenReturn(true)

        assertThat(nsClientSourcePlugin.calibratesInSensor()).isTrue()
    }

    @Test
    fun `on a client a fingerstick does not go to the sensor when the master does not say so`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(preferences.get(BooleanNonKey.SensorCalibrationOnMainPhone)).thenReturn(false)

        assertThat(nsClientSourcePlugin.calibratesInSensor()).isFalse()
    }

    @Test
    fun `a master that reads its BG from Nightscout has no sensor behind this source`() {
        whenever(config.AAPSCLIENT).thenReturn(false)
        // A value left from a time this phone was a client must not count.
        whenever(preferences.get(BooleanNonKey.SensorCalibrationOnMainPhone)).thenReturn(true)

        assertThat(nsClientSourcePlugin.calibratesInSensor()).isFalse()
    }

    @Test
    fun `this source has no key of its own that changes the answer`() {
        assertThat(nsClientSourcePlugin.calibratesInSensorKeys()).isEmpty()
    }
}
