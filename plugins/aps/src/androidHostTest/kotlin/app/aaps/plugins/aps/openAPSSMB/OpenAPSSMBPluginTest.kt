package app.aaps.plugins.aps.openAPSSMB

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.bgQualityCheck.BgQualityCheck
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.profiling.Profiler
import app.aaps.core.interfaces.stats.TddCalculator
import app.aaps.core.keys.BooleanKey
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class OpenAPSSMBPluginTest : TestBaseWithProfile() {

    @Mock lateinit var constraintChecker: ConstraintsChecker
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var glucoseStatusProvider: GlucoseStatusProvider
    @Mock lateinit var determineBasalSMB: DetermineBasalSMB
    @Mock lateinit var bgQualityCheck: BgQualityCheck
    @Mock lateinit var tddCalculator: TddCalculator
    @Mock lateinit var profiler: Profiler
    private lateinit var openAPSSMBPlugin: OpenAPSSMBPlugin

    @BeforeEach fun prepare() {
        openAPSSMBPlugin = OpenAPSSMBPlugin(
            aapsLogger, rxBus, constraintChecker, rh, profileFunction, profileUtil, config, activePlugin,
            iobCobCalculator, hardLimits, preferences, dateUtil, processedTbrEbData, persistenceLayer, glucoseStatusProvider,
            tddCalculator, bgQualityCheck, notificationManager, determineBasalSMB, profiler, GlucoseStatusCalculatorSMB(aapsLogger, iobCobCalculator, dateUtil, decimalFormatter, deltaCalculator), { apsResultProvider() }, ch,
            fabricPrivacy, smbSwitch
        )
    }

    /** See the note in `OpenAPSAMAPluginTest`: construction is the coverage this class still carries. */
    @Test
    fun `the plugin constructs and is an APS`() {
        assertThat(openAPSSMBPlugin.getType()).isEqualTo(PluginType.APS)
    }

    /** The ISF of the bolus calculator and the graph: the one of the last APS run, as it was stored. */
    @Test
    fun `with dynamic ISF the profile answers the ISF of the APS result`() = runTest {
        whenever(preferences.get(BooleanKey.ApsUseDynamicSensitivity)).thenReturn(true)
        val result = mock<APSResult>()
        whenever(result.variableSens).thenReturn(87.5)
        whenever(persistenceLayer.getApsResultCloseTo(now)).thenReturn(result)
        whenever(activePlugin.activeAPS).thenReturn(openAPSSMBPlugin)
        val profile = ProfileSealed.EPS(effectiveProfileSwitch, activePlugin)

        assertThat(openAPSSMBPlugin.getIsfMgdl(profile, "test")).isEqualTo(87.5)
        assertThat(profile.getIsfMgdl("test")).isEqualTo(87.5)
    }

    @Test
    fun `without dynamic ISF and without a result the profile answers its own ISF`() = runTest {
        whenever(activePlugin.activeAPS).thenReturn(openAPSSMBPlugin)
        val profile = ProfileSealed.EPS(effectiveProfileSwitch, activePlugin)
        whenever(preferences.get(BooleanKey.ApsUseDynamicSensitivity)).thenReturn(false)
        assertThat(profile.getIsfMgdl("test")).isEqualTo(profile.getProfileIsfMgdl())

        whenever(preferences.get(BooleanKey.ApsUseDynamicSensitivity)).thenReturn(true)
        assertThat(openAPSSMBPlugin.getIsfMgdl(profile, "test")).isNull()
        assertThat(profile.getIsfMgdl("test")).isEqualTo(profile.getProfileIsfMgdl())
    }
}
