package app.aaps.pump.tandem.common.comm.ui

import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.siteRotation.BodyType
import app.aaps.pump.tandem.TandemLogSource
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.database.data.entity.TandemSiteChangeEntity
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

/**
 * Tests for [CoreCartridgeActionsModel], the view model of the site location and insulin steps of the cartridge
 * workflow.
 *
 * `Dispatchers.Main` is an [UnconfinedTestDispatcher], so the work that `viewModelScope` starts runs at once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CoreCartridgeActionsModelUnitTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var insulinManager: InsulinManager
    @Mock lateinit var profileFunction: ProfileFunction
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var dbDataHandler: DbDataHandler
    @Mock lateinit var persistenceLayer: PersistenceLayer

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var sut: CoreCartridgeActionsModel

    private val fiasp = ICfg("Fiasp", 5 * 3600_000L, 55 * 60_000L)
    private val lyumjev = ICfg("Lyumjev", 5 * 3600_000L, 45 * 60_000L)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = SERIAL

        sut = CoreCartridgeActionsModel(aapsLogger, pumpStatus, insulinManager, profileFunction, preferences, dbDataHandler, persistenceLayer)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun activeInsulin(iCfg: ICfg?) = runBlocking {
        val profile = iCfg?.let { cfg -> mock<EffectiveProfile>().also { whenever(it.iCfg).thenReturn(cfg) } }
        whenever(profileFunction.getProfile()).thenReturn(profile)
    }

    private fun therapyEvent(type: TE.Type) = TE(timestamp = 1000L, type = type, glucoseUnit = GlucoseUnit.MGDL)

    // Site location

    @Test
    fun `a chosen location and arrow are stored as a site change with the pump serial and the start time`() {
        val before = System.currentTimeMillis()
        sut.hideNotifications()
        sut.setTime()
        val after = System.currentTimeMillis()

        sut.updateSiteLocation(TE.Location.SIDE_LEFT_UPPER_ARM)
        sut.updateSiteArrow(TE.Arrow.UP)
        sut.completeSiteLocation()

        val captor = argumentCaptor<TandemSiteChangeEntity>()
        verify(dbDataHandler).addSiteChange(captor.capture())
        val entity = captor.firstValue
        assertThat(entity.pumpSerial).isEqualTo(SERIAL)
        assertThat(entity.siteLocation).isEqualTo(TE.Location.SIDE_LEFT_UPPER_ARM.name)
        assertThat(entity.siteArrow).isEqualTo(TE.Arrow.UP.name)
        assertThat(entity.dateTime).isAtLeast(before)
        assertThat(entity.dateTime).isAtMost(after)
        assertThat(sut.hideNotification.value).isFalse()
    }

    @Test
    fun `only an arrow is stored without a location`() {
        sut.updateSiteArrow(TE.Arrow.DOWN)

        sut.completeSiteLocation()

        val captor = argumentCaptor<TandemSiteChangeEntity>()
        verify(dbDataHandler).addSiteChange(captor.capture())
        assertThat(captor.firstValue.siteLocation).isNull()
        assertThat(captor.firstValue.siteArrow).isEqualTo(TE.Arrow.DOWN.name)
    }

    @Test
    fun `nothing is stored when no location and no arrow are chosen`() {
        sut.hideNotifications()

        sut.completeSiteLocation()

        verify(dbDataHandler, never()).addSiteChange(any())
        assertThat(sut.hideNotification.value).isFalse()
    }

    @Test
    fun `the time of a second site change starts again after the first is stored`() {
        sut.setTime()
        sut.updateSiteLocation(TE.Location.SIDE_LEFT_UPPER_ARM)
        sut.completeSiteLocation()

        // setTime is not called again: the time was reset to 0
        sut.completeSiteLocation()

        val captor = argumentCaptor<TandemSiteChangeEntity>()
        verify(dbDataHandler, times(2)).addSiteChange(captor.capture())
        assertThat(captor.secondValue.dateTime).isEqualTo(0L)
    }

    @Test
    fun `skipping the site location clears the choice and shows the notification again`() {
        sut.hideNotifications()
        sut.updateSiteLocation(TE.Location.SIDE_LEFT_UPPER_ARM)
        sut.updateSiteArrow(TE.Arrow.UP)

        sut.skipSiteLocation()

        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.NONE)
        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.NONE)
        assertThat(sut.hideNotification.value).isFalse()
        sut.completeSiteLocation()
        verify(dbDataHandler, never()).addSiteChange(any())
    }

    @Test
    fun `the settings of the site steps come from the preferences`() {
        whenever(preferences.get(BooleanKey.SiteRotationManagePump)).thenReturn(true)
        whenever(preferences.get(BooleanKey.GeneralInsulinConcentration)).thenReturn(true)
        whenever(preferences.get(IntKey.SiteRotationUserProfile)).thenReturn(BodyType.CHILD.value)

        assertThat(sut.showSiteLocationStep).isTrue()
        assertThat(sut.concentrationEnabled).isTrue()
        assertThat(sut.bodyType()).isEqualTo(BodyType.CHILD)
    }

    @Test
    fun `only cannula and sensor changes are loaded for the site rotation`(): Unit = runBlocking {
        val cannula = therapyEvent(TE.Type.CANNULA_CHANGE)
        val sensor = therapyEvent(TE.Type.SENSOR_CHANGE)
        val insulin = therapyEvent(TE.Type.INSULIN_CHANGE)
        whenever(persistenceLayer.getTherapyEventDataFromTime(any(), eq(false))).thenReturn(listOf(cannula, insulin, sensor))
        whenever(insulinManager.insulins).thenReturn(arrayListOf())

        sut.loadModelData()

        assertThat(sut.siteRotationEntries()).containsExactly(cannula, sensor)
        Unit
    }

    // Insulin

    @Test
    fun `the insulin of the active profile is selected`() {
        whenever(insulinManager.insulins).thenReturn(arrayListOf(fiasp, lyumjev))
        activeInsulin(lyumjev)

        sut.loadInsulins()

        assertThat(sut.availableInsulins.value).containsExactly(fiasp, lyumjev)
        assertThat(sut.selectedInsulin.value).isEqualTo(lyumjev)
        assertThat(sut.activeInsulinLabel.value).isEqualTo("Lyumjev")
        assertThat(sut.showInsulinStep).isTrue()
    }

    @Test
    fun `the first insulin is selected when there is no profile`() {
        whenever(insulinManager.insulins).thenReturn(arrayListOf(fiasp))
        activeInsulin(null)

        sut.loadInsulins()

        assertThat(sut.selectedInsulin.value).isEqualTo(fiasp)
        assertThat(sut.activeInsulinLabel.value).isNull()
        assertThat(sut.showInsulinStep).isFalse()
    }

    @Test
    fun `the insulins are loaded only once`() {
        whenever(insulinManager.insulins).thenReturn(arrayListOf(fiasp, lyumjev))
        activeInsulin(fiasp)

        sut.loadInsulins()
        sut.loadInsulins()

        verify(insulinManager, times(1)).insulins
    }

    @Test
    fun `a different insulin makes a profile switch`(): Unit = runBlocking {
        whenever(insulinManager.insulins).thenReturn(arrayListOf(fiasp, lyumjev))
        activeInsulin(fiasp)
        sut.loadInsulins()

        sut.selectInsulin(lyumjev)
        sut.executeInsulinProfileSwitch()

        verify(profileFunction).createProfileSwitchWithNewInsulin(lyumjev, TandemLogSource)
        Unit
    }

    @Test
    fun `the profile switch uses the insulin that is active now, not the one at load time`(): Unit = runBlocking {
        whenever(insulinManager.insulins).thenReturn(arrayListOf(fiasp, lyumjev))
        activeInsulin(fiasp)
        sut.loadInsulins()
        sut.selectInsulin(lyumjev)

        // Another switch made Lyumjev active after the insulins were loaded
        activeInsulin(lyumjev)
        sut.executeInsulinProfileSwitch()

        verify(profileFunction, never()).createProfileSwitchWithNewInsulin(any(), any())
        Unit
    }

    @Test
    fun `the same insulin makes no profile switch`(): Unit = runBlocking {
        whenever(insulinManager.insulins).thenReturn(arrayListOf(fiasp, lyumjev))
        activeInsulin(fiasp)
        sut.loadInsulins()

        sut.executeInsulinProfileSwitch()

        verify(profileFunction, never()).createProfileSwitchWithNewInsulin(any(), any())
        Unit
    }

    @Test
    fun `no profile switch is made when no insulin is selected`(): Unit = runBlocking {
        sut.executeInsulinProfileSwitch()

        verify(profileFunction, never()).getProfile()
        verify(profileFunction, never()).createProfileSwitchWithNewInsulin(any(), any())
        Unit
    }

    @Test
    fun `reset clears the state of the last workflow`() {
        whenever(insulinManager.insulins).thenReturn(arrayListOf(fiasp, lyumjev))
        activeInsulin(fiasp)
        sut.loadInsulins()
        sut.updateSiteLocation(TE.Location.SIDE_LEFT_UPPER_ARM)
        sut.updateSiteArrow(TE.Arrow.UP)
        sut.hideNotifications()

        sut.reset()

        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.NONE)
        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.NONE)
        assertThat(sut.availableInsulins.value).isEmpty()
        assertThat(sut.selectedInsulin.value).isNull()
        assertThat(sut.activeInsulinLabel.value).isNull()
        assertThat(sut.hideNotification.value).isFalse()
        assertThat(sut.siteRotationEntries()).isEmpty()
    }

    companion object {

        private const val SERIAL = 1234567L
    }
}
