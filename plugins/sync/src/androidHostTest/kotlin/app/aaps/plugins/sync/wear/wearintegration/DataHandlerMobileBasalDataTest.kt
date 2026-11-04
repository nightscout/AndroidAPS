package app.aaps.plugins.sync.wear.wearintegration

import app.aaps.core.data.model.TB
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.bolus.WizardExecutor
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.pump.PumpStatusProvider
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.objects.runningMode.RunningModeGuard
import app.aaps.core.objects.wizard.QuickWizard
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * [DataHandlerMobile.buildBasalData]: the basal the watch draws under its BG graph.
 *
 * The window is the graph's: 6 h back, 90 min ahead. The profile is the one valid at each time, a
 * temp still running goes on to its planned end, a cancelled one ends at now.
 */
class DataHandlerMobileBasalDataTest : TestBaseWithProfile() {

    @Mock private lateinit var loop: Loop
    @Mock private lateinit var processedDeviceStatusData: ProcessedDeviceStatusData
    @Mock private lateinit var receiverStatusStore: ReceiverStatusStore
    @Mock private lateinit var quickWizard: QuickWizard
    @Mock private lateinit var trendCalculator: TrendCalculator
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var uiInteraction: UiInteraction
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var importExportPrefs: ImportExportPrefs
    @Mock private lateinit var pumpStatusProvider: PumpStatusProvider
    @Mock private lateinit var runningModeGuard: RunningModeGuard
    @Mock private lateinit var masterActionExecutor: MasterActionExecutor
    @Mock private lateinit var batchExecutor: BatchExecutor
    @Mock private lateinit var wizardExecutor: WizardExecutor
    @Mock private lateinit var automation: Automation
    private lateinit var sut: DataHandlerMobile

    private val from get() = now - T.hours(6).msecs()
    private val to get() = now + T.mins(90).msecs()

    @BeforeEach fun prepare() {
        sut = DataHandlerMobile(
            context, rxBus, aapsLogger, rh, preferences, config,
            iobCobCalculator, processedTbrEbData, smbGlucoseStatusProvider, profileFunction, profileUtil,
            loop, processedDeviceStatusData, receiverStatusStore, quickWizard, trendCalculator, dateUtil,
            constraintsChecker, activePlugin, commandQueue, fabricPrivacy, uiInteraction,
            persistenceLayer, importExportPrefs, decimalFormatter, pumpStatusProvider,
            ch, runningModeGuard, masterActionExecutor, batchExecutor, wizardExecutor,
            automation = automation, scenes = mock(), sceneActions = mock(), sceneCardSource = mock(), activeSceneSync = mock(),
            sceneChainResolver = mock(), sensitivityOverview = mock(), eatReminder = mock(), clientControlDispatcher = mock(),
            insulinNowProvider = mock(), overviewDataCache = mock(), smbSwitch = mock(), profileRepository = mock()
        )
    }

    /** A flat profile of [rate] U/h. */
    private fun flatProfile(rate: Double): EffectiveProfile = mock<EffectiveProfile>().also {
        whenever(it.getBasal(any<Long>())).thenReturn(rate)
    }

    private suspend fun givenProfile(profileAt: (Long) -> EffectiveProfile?) {
        whenever(profileFunction.getProfile(any<Long>())).thenAnswer { profileAt(it.getArgument<Long>(0)) }
    }

    /** The temp basals of the window: [temps] as the phone would find them, running from their start to their end. */
    private suspend fun givenTemps(vararg temps: TB) {
        whenever(processedTbrEbData.getTempBasalsIncludingConvertedExtended(any(), any())).thenReturn(object : ProcessedTbrEbData.TempBasalsInRange {
            override suspend fun at(timestamp: Long): TB? = temps.firstOrNull { timestamp >= it.timestamp && timestamp < it.end }
        })
    }

    private fun absoluteTemp(start: Long, minutes: Long, rate: Double) =
        TB(timestamp = start, utcOffset = 0, type = TB.Type.NORMAL, isAbsolute = true, rate = rate, duration = T.mins(minutes).msecs())

    @Test fun `a flat profile without temps is one segment from 6 h back to 90 min ahead`() = runTest {
        givenProfile { flatProfile(1.0) }
        givenTemps()

        val data = sut.buildBasalData(now)!!

        assertThat(data.basals).containsExactly(EventData.TreatmentData.Basal(from, to, 1.0))
        assertThat(data.temps).isEmpty()
    }

    @Test fun `the profile valid at each time counts, not the one of today`() = runTest {
        val switchAt = now - T.hours(2).msecs()
        givenProfile { time -> if (time < switchAt) flatProfile(0.5) else flatProfile(1.0) }
        givenTemps()

        val data = sut.buildBasalData(now)!!

        assertThat(data.basals).containsExactly(
            EventData.TreatmentData.Basal(from, switchAt, 0.5),
            EventData.TreatmentData.Basal(switchAt, to, 1.0)
        ).inOrder()
    }

    @Test fun `a temp still running goes on to its planned end, with the profile rate on both sides`() = runTest {
        givenProfile { flatProfile(1.0) }
        val start = now - T.mins(30).msecs()
        givenTemps(absoluteTemp(start, minutes = 60, rate = 2.0))

        val data = sut.buildBasalData(now)!!

        assertThat(data.temps).containsExactly(
            EventData.TreatmentData.TempBasal(start, 1.0, now + T.mins(30).msecs(), 1.0, 2.0)
        )
    }

    @Test fun `a temp that reaches past the window is cut at its end`() = runTest {
        givenProfile { flatProfile(1.0) }
        val start = now - T.mins(30).msecs()
        givenTemps(absoluteTemp(start, minutes = 180, rate = 0.0))

        val data = sut.buildBasalData(now)!!

        assertThat(data.temps).containsExactly(EventData.TreatmentData.TempBasal(start, 1.0, to, 0.0, 0.0))
    }

    @Test fun `a temp cancelled a moment ago ends at now, not at the next 5 min step`() = runTest {
        givenProfile { flatProfile(1.0) }
        val start = now - T.mins(30).msecs()
        givenTemps(absoluteTemp(start, minutes = 28, rate = 2.0))

        val data = sut.buildBasalData(now)!!

        assertThat(data.temps).containsExactly(EventData.TreatmentData.TempBasal(start, 1.0, now, 1.0, 2.0))
    }

    @Test fun `one temp straight after another is two pieces with the riser between them`() = runTest {
        givenProfile { flatProfile(1.0) }
        val first = now - T.hours(1).msecs()
        val second = now - T.mins(30).msecs()
        givenTemps(absoluteTemp(first, minutes = 30, rate = 2.0), absoluteTemp(second, minutes = 30, rate = 0.5))

        val data = sut.buildBasalData(now)!!

        assertThat(data.temps).containsExactly(
            EventData.TreatmentData.TempBasal(first, 1.0, second, 0.5, 2.0),
            EventData.TreatmentData.TempBasal(second, 2.0, now, 1.0, 0.5)
        ).inOrder()
    }

    // The code-based faces draw all of `basals` and `temps`, and their chart follows the data. A watch with an
    // older app has no cut at the chart end. So these two lists end at now, and the rest is in the "ahead" lists.
    @Test fun `the lists for the code-based faces end at now, the rest goes in the lists after now`() = runTest {
        givenProfile { flatProfile(1.0) }
        val start = now - T.mins(30).msecs()
        val end = now + T.mins(30).msecs()
        givenTemps(absoluteTemp(start, minutes = 60, rate = 2.0))
        val data = sut.buildBasalData(now)!!

        val untilNow = data.until(now)
        val ahead = data.after(now)

        assertThat(untilNow.basals).containsExactly(EventData.TreatmentData.Basal(from, now, 1.0))
        assertThat(ahead.basals).containsExactly(EventData.TreatmentData.Basal(now, to, 1.0))
        // The temp still runs at now: no riser there, the rate goes on
        assertThat(untilNow.temps).containsExactly(EventData.TreatmentData.TempBasal(start, 1.0, now, 2.0, 2.0))
        assertThat(ahead.temps).containsExactly(EventData.TreatmentData.TempBasal(now, 2.0, end, 1.0, 2.0))
    }

    @Test fun `a profile rate change after now is only in the list after now`() = runTest {
        val changeAt = now + T.mins(50).msecs()
        givenProfile { time -> if (time < changeAt) flatProfile(1.0) else flatProfile(0.5) }
        givenTemps()
        val data = sut.buildBasalData(now)!!

        assertThat(data.until(now).basals).containsExactly(EventData.TreatmentData.Basal(from, now, 1.0))
        assertThat(data.after(now).basals).containsExactly(
            EventData.TreatmentData.Basal(now, changeAt, 1.0),
            EventData.TreatmentData.Basal(changeAt, to, 0.5)
        ).inOrder()
    }

    @Test fun `a temp that ended before now is only in the list up to now`() = runTest {
        givenProfile { flatProfile(1.0) }
        val start = now - T.hours(1).msecs()
        givenTemps(absoluteTemp(start, minutes = 30, rate = 2.0))
        val data = sut.buildBasalData(now)!!

        assertThat(data.until(now).temps).containsExactly(EventData.TreatmentData.TempBasal(start, 1.0, start + T.mins(30).msecs(), 1.0, 2.0))
        assertThat(data.after(now).temps).isEmpty()
    }

    @Test fun `without a profile there is no basal data`() = runTest {
        givenProfile { null }
        givenTemps()

        assertThat(sut.buildBasalData(now)).isNull()
    }
}
