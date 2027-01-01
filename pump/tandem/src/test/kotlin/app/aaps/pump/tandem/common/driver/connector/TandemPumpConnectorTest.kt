package app.aaps.pump.tandem.common.driver.connector

import android.content.Context
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.defs.BolusData
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.common.driver.connector.defs.PumpCommandType
import app.aaps.pump.tandem.common.alerts.TandemAlerts
import app.aaps.pump.tandem.common.util.PumpUtil
import app.aaps.pump.tandem.common.util.toEpochMilliseconds
import app.aaps.pump.tandem.common.comm.TandemDataConverter
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager
import app.aaps.pump.tandem.common.comm.link.TandemLinkFactory
import app.aaps.pump.tandem.common.comm.ui.TandemUiStateWriter
import app.aaps.pump.tandem.common.data.PumpProfileDto
import app.aaps.pump.tandem.common.data.defs.QuickBolusType
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.data.defs.TandemPumpSettingType
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.def.ControlCommandResponse
import app.aaps.pump.tandem.common.driver.connector.def.TandemCustomCommand
import app.aaps.pump.tandem.common.driver.connector.helpers.TandemProfileManagement
import app.aaps.pump.tandem.common.driver.connector.response.AlarmStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.AlertStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.HomeScreenMirrorDto
import app.aaps.pump.tandem.common.driver.connector.response.MalfunctionStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.PumpVersionDto
import app.aaps.pump.tandem.common.driver.tandemDataStore
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.ChangeControlIQSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ChangeTimeDateRequest
import com.jwoglom.pumpx2.pump.messages.request.control.DismissNotificationRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetMaxBasalLimitRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetMaxBolusLimitRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetQuickBolusSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetTempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.control.StopTempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ActiveAamBitsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.BasalLimitSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQInfoV1Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQInfoV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBatteryV1Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBatteryV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.GlobalMaxBolusSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HighestAamRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.InsulinStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.MalfunctionStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpFeaturesV1Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpFeaturesV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpGlobalsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpVersionRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.ErrorResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ChangeControlIQSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ChangeTimeDateResponse
import com.jwoglom.pumpx2.pump.messages.response.control.DismissNotificationResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetMaxBasalLimitResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetMaxBolusLimitResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetQuickBolusSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.control.StopTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ActiveAamBitsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ActiveAamBitsResponse.AamType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BasalLimitSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBatteryV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.GlobalMaxBolusSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HighestAamResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.InsulinStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.MalfunctionBitmaskStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpFeaturesV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpFeaturesV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness
import java.math.BigInteger
import java.time.Instant

/**
 * The common setup of the connector tests. The connector gets a mocked [TandemPumpCommunicationManager]; the mock
 * keeps each request in [sent] and gives the answer of [responder], which returns real pumpX2 response objects.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
abstract class TandemPumpConnectorTestBase {

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var context: Context
    @Mock lateinit var tandemAlerts: TandemAlerts
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var dataStore: TandemUiStateWriter
    @Mock lateinit var bolusProgressData: BolusProgressData
    @Mock lateinit var linkFactory: TandemLinkFactory
    @Mock lateinit var profileManagement: TandemProfileManagement

    protected val aapsLogger = AAPSLoggerTest()
    protected lateinit var pumpStatus: TandemPumpStatus
    protected lateinit var pumpUtil: TandemPumpUtil
    protected lateinit var connector: TandemPumpConnector
    protected lateinit var comm: TandemPumpCommunicationManager
    private lateinit var savedDataStore: TandemUiStateWriter

    /** All requests that the connector sent, in order. */
    protected val sent = mutableListOf<Message>()

    /** Gives the answer of the pump for a request. Null is no answer (timeout). */
    protected var responder: (Message) -> Message? = { null }

    @BeforeEach
    fun setUpBase() {
        whenever(rh.gs(any<Int>())).thenReturn("text")
        whenever(rh.gs(any<Int>(), anyVararg<Any>())).thenReturn("text")

        savedDataStore = tandemDataStore
        tandemDataStore = dataStore

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_5_MOBI
        pumpUtil = TandemPumpUtil(aapsLogger, rxBus, context, rh, pumpSync, preferences, pumpStatus)
        PumpUtil.driverStatusInternal = PumpDriverState.Sleeping
        pumpUtil.preventReconnect = false

        val converter = TandemDataConverter(aapsLogger, pumpStatus, pumpUtil)
        connector = TandemPumpConnector(
            pumpStatus, pumpUtil, rxBus, rh, preferences, aapsLogger, converter, bolusProgressData, linkFactory,
            profileManagement, tandemAlerts
        )

        comm = mock()
        whenever(comm.sendCommand(any())).thenAnswer {
            val request = it.getArgument<Message>(0)
            sent.add(request)
            responder(request)
        }
        setCommunicationManager(comm)
    }

    @AfterEach
    fun tearDownBase() {
        tandemDataStore = savedDataStore
    }

    /** The manager is private and only made by connectToPump, which opens a real link. So it is set here. */
    protected fun setCommunicationManager(manager: TandemPumpCommunicationManager?) {
        val field = TandemPumpConnector::class.java.getDeclaredField("tandemPumpCommunicationManager")
        field.isAccessible = true
        field.set(connector, manager)
    }

    /** Pump time in seconds since 1 January 2008, as the pump gives it. */
    protected fun pumpSeconds(instant: Instant): Long = instant.epochSecond - PUMP_EPOCH_SECONDS

    protected inline fun <reified T : Message> sentOf(): List<T> = sent.filterIsInstance<T>()

    companion object {

        /** 2008-01-01T00:00:00Z */
        const val PUMP_EPOCH_SECONDS = 1_199_145_600L
    }
}

class TandemPumpConnectorTest : TandemPumpConnectorTestBase() {

    // ----- connect, disconnect -----

    @Test
    fun `connect with no stored pump address gives false and makes no manager`() {
        setCommunicationManager(null)

        assertThat(connector.connectToPump()).isFalse()
        assertThat(connector.getCommunicationManager()).isNull()
    }

    @Test
    fun `connect with the address already in use connects the manager it has`() {
        whenever(preferences.getIfExists(TandemStringPreferenceKey.PumpAddress)).thenReturn(ADDRESS)
        whenever(preferences.get(TandemStringPreferenceKey.PumpAddress)).thenReturn(ADDRESS)
        connector.btAddressUsed = ADDRESS
        whenever(comm.connect()).thenReturn(true)

        assertThat(connector.connectToPump()).isTrue()
        verify(comm).connect()
        assertThat(connector.getCommunicationManager()).isSameInstanceAs(comm)
    }

    @Test
    fun `disconnect gives the result of the manager and releases it`() {
        whenever(comm.disconnect()).thenReturn(true)
        connector.btAddressUsed = ADDRESS

        assertThat(connector.disconnectFromPump(false)).isTrue()
        verify(comm).disconnect()
        assertThat(connector.getCommunicationManager()).isNull()
        assertThat(connector.btAddressUsed).isNull()
    }

    @Test
    fun `disconnect with dispose clears the bolus state and the reconnect latch`() {
        whenever(comm.disconnect()).thenAnswer {
            pumpUtil.preventReconnect = true
            true
        }
        connector.bolusId = 33
        connector.activeBolusData = BolusData()

        connector.disconnectFromPump(true)

        assertThat(pumpUtil.preventReconnect).isFalse()
        assertThat(connector.bolusId).isEqualTo(0)
        assertThat(connector.activeBolusData).isNull()
    }

    @Test
    fun `disconnect with no manager gives false`() {
        setCommunicationManager(null)

        assertThat(connector.disconnectFromPump(false)).isFalse()
    }

    @Test
    fun `is connected only with a manager that is connected`() {
        whenever(comm.connected).thenReturn(true)
        assertThat(connector.isConnected()).isTrue()

        whenever(comm.connected).thenReturn(false)
        assertThat(connector.isConnected()).isFalse()

        setCommunicationManager(null)
        assertThat(connector.isConnected()).isFalse()
    }

    // ----- simple commands -----

    @Test
    fun `firmware version is the one in the pump status`() {
        val response = connector.retrieveFirmwareVersion()

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value).isEqualTo(TandemPumpApiVersion.VERSION_3_5_MOBI)
        assertThat(sent).isEmpty()
    }

    @Test
    fun `history commands send nothing to the pump`() {
        assertThat(connector.getPumpHistory().isSuccess).isFalse()
        val filtered = connector.getFilteredPumpHistory(mock())
        assertThat(filtered.isSuccess).isTrue()
        assertThat(filtered.value).isEmpty()
        assertThat(sent).isEmpty()
    }

    @Test
    fun `supported commands contain the temp basal commands but not the bolus`() {
        val commands = connector.getSupportedCommands()

        assertThat(commands).containsAtLeast(
            PumpCommandType.SetTemporaryBasal, PumpCommandType.CancelTemporaryBasal, PumpCommandType.GetTemporaryBasal,
            PumpCommandType.GetTime, PumpCommandType.SetTime, PumpCommandType.GetBatteryStatus
        )
        assertThat(commands).doesNotContain(PumpCommandType.SetBolus)
    }

    @Test
    fun `object is written as json`() {
        assertThat(connector.getJsonStringFromObject(ControlCommandResponse(5, 0))).contains("5")
    }

    // ----- battery and insulin -----

    @Test
    fun `battery on a Mobi is read with the V2 request`() {
        responder = { CurrentBatteryV2Response(80, 75, 0, 0, 0, 0, 0) }

        val response = connector.retrieveBatteryStatus()

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value).isEqualTo(75)
        assertThat(sent.single()).isInstanceOf(CurrentBatteryV2Request::class.java)
    }

    @Test
    fun `battery on an old t slim is read with the V1 request`() {
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_2_1_to_2_4

        connector.retrieveBatteryStatus()

        assertThat(sent.single()).isInstanceOf(CurrentBatteryV1Request::class.java)
    }

    @Test
    fun `battery read with no answer fails`() {
        val response = connector.retrieveBatteryStatus()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.value).isNull()
        assertThat(response.errorDescription).contains("timeout")
    }

    @Test
    fun `remaining insulin is read from the insulin status`() {
        responder = { InsulinStatusResponse(123, 0, 20) }

        val response = connector.retrieveRemainingInsulin()

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value).isEqualTo(123.0)
        assertThat(sent.single()).isInstanceOf(InsulinStatusRequest::class.java)
    }

    @Test
    fun `remaining insulin with an error answer fails with the error name`() {
        responder = { ErrorResponse(0, 1) }

        val response = connector.retrieveRemainingInsulin()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).contains("CRC_MISMATCH")
    }

    // ----- temp basal: set -----

    @Test
    fun `temp basal is sent with duration and percent and gives the id of the pump`() {
        responder = { SetTempRateResponse(0, 4242) }

        val response = connector.sendTemporaryBasal(150, 30)

        val request = sentOf<SetTempRateRequest>().single()
        assertThat(request.minutes).isEqualTo(30)
        assertThat(request.percent).isEqualTo(150)
        assertThat(response.isSuccess).isTrue()
        assertThat(response.errorDescription).isNull()
        val tbr = response.value!!
        assertThat(tbr.id).isEqualTo(4242L)
        assertThat(tbr.insulinRate).isEqualTo(150.0)
        assertThat(tbr.isPercent).isTrue()
        assertThat(tbr.durationMinutes).isEqualTo(30)
    }

    @Test
    fun `temp basal refused by the pump fails`() {
        responder = { SetTempRateResponse(1, 4243) }

        val response = connector.sendTemporaryBasal(50, 60)

        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).contains("status=1")
    }

    @Test
    fun `temp basal with no answer fails with no value`() {
        val response = connector.sendTemporaryBasal(0, 15)

        assertThat(sentOf<SetTempRateRequest>()).hasSize(1)
        assertThat(response.isSuccess).isFalse()
        assertThat(response.value).isNull()
    }

    @Test
    fun `temp basal on a pump that is not a Mobi sends nothing and fails`() {
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_4

        val response = connector.sendTemporaryBasal(150, 30)

        assertThat(sent).isEmpty()
        assertThat(response.isSuccess).isFalse()
    }

    // ----- temp basal: cancel -----

    @Test
    fun `temp basal cancel gives the id and status of the pump`() {
        responder = { StopTempRateResponse(0, 4242) }

        val response = connector.cancelTemporaryBasal()

        assertThat(sent.single()).isInstanceOf(StopTempRateRequest::class.java)
        assertThat(response.isSuccess).isTrue()
        val value = response.value as ControlCommandResponse
        assertThat(value.id).isEqualTo(4242)
        assertThat(value.status).isEqualTo(0)
    }

    @Test
    fun `temp basal cancel refused by the pump fails`() {
        responder = { StopTempRateResponse(1, 4242) }

        val response = connector.cancelTemporaryBasal()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).contains("status=1")
    }

    @Test
    fun `temp basal cancel with no answer fails`() {
        val response = connector.cancelTemporaryBasal()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.value).isNull()
    }

    @Test
    fun `temp basal cancel on a pump that is not a Mobi sends nothing and fails`() {
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.Unknown

        val response = connector.cancelTemporaryBasal()

        assertThat(sent).isEmpty()
        assertThat(response.isSuccess).isFalse()
    }

    // ----- temp basal: read -----

    @Test
    fun `running temp basal is read with its id`() {
        val start = Instant.now().minusSeconds(600)
        responder = { tempRateStatus(active = true, id = 9001, percent = 80, start = start, durationSec = 1800) }

        val response = connector.retrieveTemporaryBasal()

        assertThat(sent.single()).isInstanceOf(TempRateStatusRequest::class.java)
        assertThat(response.isSuccess).isTrue()
        val tbr: TempBasalPair = response.value!!
        assertThat(tbr.id).isEqualTo(9001L)
        assertThat(tbr.insulinRate).isEqualTo(80.0)
        assertThat(tbr.durationMinutes).isEqualTo(30)
        assertThat(tbr.start).isEqualTo(start.epochSecond * 1000)
    }

    @Test
    fun `no running temp basal is a success with no value`() {
        responder = { tempRateStatus(active = false, id = 9001, percent = 0, start = Instant.now(), durationSec = 0) }

        val response = connector.retrieveTemporaryBasal()

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value).isNull()
        assertThat(sent).hasSize(1)
    }

    @Test
    fun `temp basal read falls back to the old request when the status has no answer`() {
        val start = Instant.now().minusSeconds(60)
        responder = {
            when (it) {
                is TempRateRequest -> TempRateResponse(true, 120, pumpSeconds(start), 3600)
                else               -> null
            }
        }

        val response = connector.retrieveTemporaryBasal()

        assertThat(sent.map { it.javaClass }).containsExactly(TempRateStatusRequest::class.java, TempRateRequest::class.java).inOrder()
        assertThat(response.isSuccess).isTrue()
        assertThat(response.value!!.insulinRate).isEqualTo(120.0)
        assertThat(response.value!!.durationMinutes).isEqualTo(60)
        // the old request does not give the id
        assertThat(response.value!!.id).isNull()
    }

    @Test
    fun `temp basal read with an error and then no answer fails, it is not taken as no temp basal`() {
        responder = {
            when (it) {
                is TempRateStatusRequest -> ErrorResponse(0, 0)
                else                     -> null
            }
        }

        val response = connector.retrieveTemporaryBasal()

        assertThat(sent).hasSize(2)
        assertThat(response.isSuccess).isFalse()
        assertThat(response.value).isNull()
    }

    // ----- time -----

    @Test
    fun `pump time is read and compared with the phone time`() {
        val pumpTime = Instant.now().minusSeconds(120)
        responder = { TimeSinceResetResponse(pumpSeconds(pumpTime), 1000) }

        val response = connector.getTime()

        assertThat(sent.single()).isInstanceOf(TimeSinceResetRequest::class.java)
        assertThat(response.isSuccess).isTrue()
        assertThat(response.value!!.pumpTime.toEpochMilliseconds()).isEqualTo(pumpTime.epochSecond * 1000)
    }

    @Test
    fun `pump time with no answer fails`() {
        val response = connector.getTime()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).contains("TimeSinceResetRequest")
    }


    @Test
    fun `set time sends the time and gives success when the pump accepts`() {
        responder = { ChangeTimeDateResponse(0) }

        val response = connector.setTime()

        assertThat(sent.single()).isInstanceOf(ChangeTimeDateRequest::class.java)
        assertThat(response.isSuccess).isTrue()
        assertThat(response.value).isTrue()
    }

    @Test
    fun `set time refused by the pump fails`() {
        responder = { ChangeTimeDateResponse(1) }

        val response = connector.setTime()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.value).isFalse()
    }

    @Test
    fun `set time with no answer fails`() {
        val response = connector.setTime()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.value).isFalse()
    }

    @Test
    fun `set time on a pump that is not a Mobi sends nothing`() {
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_2_5_OR_HIGHER

        val response = connector.setTime()

        assertThat(sent).isEmpty()
        assertThat(response.isSuccess).isFalse()
    }

    // ----- check response -----

    @Test
    fun `check response gives a text for no answer, an error and a refused status, and null for a good answer`() {
        assertThat(connector.checkResponse(null, "X")).contains("null")
        assertThat(connector.checkResponse(ErrorResponse(0, 1), "X")).contains("CRC_MISMATCH")
        assertThat(connector.checkResponse(ChangeTimeDateResponse(2), "X")).contains("not successful")
        assertThat(connector.checkResponse(ChangeTimeDateResponse(0), "X")).isNull()
        assertThat(connector.checkResponse(InsulinStatusResponse(1, 0, 0), "X")).isNull()
    }

    // ----- pump status -----

    @Test
    fun `pump status with no answer fails and changes nothing`() {
        pumpStatus.pumpRunningState = PumpRunningState.Running

        val response = connector.getPumpStatus()

        assertThat(sent.single()).isInstanceOf(HomeScreenMirrorRequest::class.java)
        assertThat(response.isSuccess).isFalse()
        assertThat(pumpStatus.pumpRunningState).isEqualTo(PumpRunningState.Running)
        assertThat(pumpStatus.pumpStatusMirror).isNull()
    }

    @Test
    fun `pump status with the suspend icon sets the pump to suspended`() {
        responder = { homeScreen(HomeScreenMirrorResponse.BasalStatusIcon.SUSPEND) }

        val response = connector.getPumpStatus()

        assertThat(response.isSuccess).isTrue()
        assertThat(pumpStatus.pumpRunningState).isEqualTo(PumpRunningState.Suspended)
        verify(dataStore).postPumpRunningState(PumpRunningState.Suspended)
        assertThat(pumpStatus.pumpStatusMirror).isNotNull()
    }

    @Test
    fun `pump status with a temp rate icon sets the pump to running and shows the temp basal`() {
        responder = { homeScreen(HomeScreenMirrorResponse.BasalStatusIcon.TEMP_RATE) }

        val response = connector.getPumpStatus()

        assertThat(pumpStatus.pumpRunningState).isEqualTo(PumpRunningState.Running)
        assertThat((response.value as HomeScreenMirrorDto).isTemporaryBasalRunning()).isTrue()
    }

    @Test
    fun `a good pump status repairs a stale connected flag and a latched error`() {
        responder = { homeScreen(HomeScreenMirrorResponse.BasalStatusIcon.BASAL) }
        pumpStatus.pumpConnectedFlow.value = false
        pumpUtil.errorDetails = "old error"
        PumpUtil.driverStatusInternal = PumpDriverState.ErrorCommunicatingWithPump

        connector.getPumpStatus()

        assertThat(pumpStatus.pumpConnectedFlow.value).isTrue()
        verify(dataStore).postPumpConnected(true)
        assertThat(pumpUtil.errorDetails).isEmpty()
        assertThat(pumpUtil.driverStatus).isEqualTo(PumpDriverState.Connected)
    }

    @Test
    fun `a good pump status with a good state does not post the connected flag again`() {
        responder = { homeScreen(HomeScreenMirrorResponse.BasalStatusIcon.BASAL) }
        pumpStatus.pumpConnectedFlow.value = true

        connector.getPumpStatus()

        verify(dataStore, never()).postPumpConnected(true)
    }

    // ----- configuration -----

    @Test
    fun `configuration of a Mobi reads all settings and the V2 features`() {
        responder = {
            when (it) {
                is ControlIQInfoV2Request        -> ControlIQInfoV2Response(true, 70, 0, 40, 0, 0, 0, 0, 0, 0, 0, 0)
                is BasalLimitSettingsRequest     -> BasalLimitSettingsResponse(3000, 5000)
                is GlobalMaxBolusSettingsRequest -> GlobalMaxBolusSettingsResponse(10000, 25000)
                is PumpGlobalsRequest            -> PumpGlobalsResponse(1, 500, 2000, 0, 0, 0, 0, 0, 0, 0, 0, 0)
                is PumpFeaturesV2Request         -> PumpFeaturesV2Response(0, 2, 0)
                else                             -> null
            }
        }

        val response = connector.retrieveConfiguration()

        assertThat(response.isSuccess).isTrue()
        val map = response.value!!
        assertThat(map[TandemPumpSettingType.CONTROL_IQ_ENABLED]).isEqualTo(true)
        assertThat(map[TandemPumpSettingType.BASAL_LIMIT]).isEqualTo(3000L)
        assertThat(map[TandemPumpSettingType.MAX_BOLUS]).isEqualTo(10000)
        assertThat(map[TandemPumpSettingType.QUICK_BOLUS]).isInstanceOf(PumpGlobalsResponse::class.java)
        assertThat(map).containsKey(TandemPumpSettingType.PUMP_FEATURES_2)
        assertThat(pumpStatus.featuresV2).isNotNull()
    }

    @Test
    fun `configuration of an old t slim uses the V1 requests and does not read known features again`() {
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_2_1_to_2_4
        pumpStatus.featuresV1 = PumpFeaturesV1Response(BigInteger.ZERO)
        responder = {
            when (it) {
                is ControlIQInfoV1Request        -> ControlIQInfoV1Response(false, 70, 0, 40, 0, 0, 0, 0, 0)
                is BasalLimitSettingsRequest     -> BasalLimitSettingsResponse(3000, 5000)
                is GlobalMaxBolusSettingsRequest -> GlobalMaxBolusSettingsResponse(10000, 25000)
                is PumpGlobalsRequest            -> PumpGlobalsResponse(1, 500, 2000, 0, 0, 0, 0, 0, 0, 0, 0, 0)
                else                             -> null
            }
        }

        val response = connector.retrieveConfiguration()

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value!![TandemPumpSettingType.CONTROL_IQ_ENABLED]).isEqualTo(false)
        assertThat(sentOf<PumpFeaturesV1Request>()).isEmpty()
        assertThat(sentOf<PumpFeaturesV2Request>()).isEmpty()
    }

    @Test
    fun `configuration with a missing answer fails`() {
        responder = {
            when (it) {
                is ControlIQInfoV2Request -> ControlIQInfoV2Response(true, 70, 0, 40, 0, 0, 0, 0, 0, 0, 0, 0)
                else                      -> null
            }
        }

        val response = connector.retrieveConfiguration()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).contains("BASAL_LIMIT")
    }

    @Test
    fun `configuration with an error answer fails`() {
        responder = { ErrorResponse(0, 1) }

        val response = connector.retrieveConfiguration()

        assertThat(response.isSuccess).isFalse()
        assertThat(sent).hasSize(1)
    }

    @Test
    fun `configuration with no manager fails`() {
        setCommunicationManager(null)

        val response = connector.retrieveConfiguration()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.value).isEmpty()
    }

    // ----- profile (TandemProfileManagement is mocked, it is not tested here) -----

    @Test
    fun `basal profile read that fails gives the error of the profile management`() {
        val dto = PumpProfileDto()
        dto.success = false
        dto.errorDescription = "no profile"
        whenever(profileManagement.getActiveBasalProfile()).thenReturn(dto)

        val response = connector.retrieveBasalProfile()

        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).isEqualTo("no profile")
    }

    @Test
    fun `basal profile read of a new pump gives an empty profile`() {
        val dto = PumpProfileDto()
        dto.isNewScenario = true
        whenever(profileManagement.getActiveBasalProfile()).thenReturn(dto)

        val response = connector.retrieveBasalProfile()

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value).isNotNull()
    }

    @Test
    fun `basal profile write is given to the profile management`() {
        val expected = DataCommandResponse<Boolean?>(
            PumpCommandType.SetBasalProfile, true, null, true
        )
        whenever(profileManagement.sendBasalProfile(any())).thenReturn(expected)

        assertThat(connector.sendBasalProfile(mock())).isSameInstanceAs(expected)
    }

    // ----- custom commands -----

    @Test
    fun `max bolus is sent in milliunits`() {
        responder = { SetMaxBolusLimitResponse(0) }

        val response = connector.executeCustomCommand(TandemCustomCommand.SET_MAX_BOLUS, 25)

        assertThat(sentOf<SetMaxBolusLimitRequest>().single().maxBolusMilliunits).isEqualTo(25000)
        assertThat(response.isSuccess).isTrue()
    }

    @Test
    fun `max bolus refused or with no answer fails`() {
        responder = { SetMaxBolusLimitResponse(1) }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.SET_MAX_BOLUS, 25).isSuccess).isFalse()

        responder = { null }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.SET_MAX_BOLUS, 25).isSuccess).isFalse()
    }

    @Test
    fun `max basal is sent in milliunits`() {
        responder = { SetMaxBasalLimitResponse(0) }

        val response = connector.executeCustomCommand(TandemCustomCommand.SET_MAX_BASAL, 3)

        assertThat(sentOf<SetMaxBasalLimitRequest>().single().maxHourlyBasalMilliunits).isEqualTo(3000L)
        assertThat(response.isSuccess).isTrue()
    }

    @Test
    fun `max basal refused or with no answer fails`() {
        responder = { SetMaxBasalLimitResponse(2) }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.SET_MAX_BASAL, 3).isSuccess).isFalse()

        responder = { null }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.SET_MAX_BASAL, 3).isSuccess).isFalse()
    }

    @Test
    fun `control iq is switched off`() {
        responder = { ChangeControlIQSettingsResponse(byteArrayOf(0, 0, 0)) }

        val response = connector.executeCustomCommand(TandemCustomCommand.SET_CONTROL_IQ, null)

        assertThat(sentOf<ChangeControlIQSettingsRequest>().single().isEnabled).isFalse()
        assertThat(response.isSuccess).isTrue()
    }

    @Test
    fun `control iq change refused or with no answer fails`() {
        responder = { ChangeControlIQSettingsResponse(byteArrayOf(1, 0, 0)) }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.SET_CONTROL_IQ, null).isSuccess).isFalse()

        responder = { null }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.SET_CONTROL_IQ, null).isSuccess).isFalse()
    }

    @Test
    fun `quick bolus setting is sent with the increment`() {
        responder = { SetQuickBolusSettingsResponse(byteArrayOf(0)) }

        val response = connector.executeCustomCommand(TandemCustomCommand.SET_QUICK_BOLUS, QuickBolusType.UNITS_1_0)

        assertThat(sentOf<SetQuickBolusSettingsRequest>().single().increment)
            .isEqualTo(SetQuickBolusSettingsRequest.QuickBolusIncrement.UNITS_1_0)
        assertThat(response.isSuccess).isTrue()
    }

    @Test
    fun `quick bolus setting refused or with no answer fails`() {
        responder = { SetQuickBolusSettingsResponse(byteArrayOf(1)) }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.SET_QUICK_BOLUS, QuickBolusType.CARBS_5G).isSuccess).isFalse()

        responder = { null }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.SET_QUICK_BOLUS, QuickBolusType.DISABLED).isSuccess).isFalse()
    }

    @Test
    fun `quick bolus setting of 2 units is sent`() {
        responder = { SetQuickBolusSettingsResponse(byteArrayOf(0)) }

        val response = connector.executeCustomCommand(TandemCustomCommand.SET_QUICK_BOLUS, QuickBolusType.UNITS_2_O)

        assertThat(sentOf<SetQuickBolusSettingsRequest>().single().increment)
            .isEqualTo(SetQuickBolusSettingsRequest.QuickBolusIncrement.UNITS_2_0)
        assertThat(response.isSuccess).isTrue()
    }

    @Test
    fun `pump info is read from the pump version`() {
        responder = { PumpVersionResponse(1, 2, 3, 4, 12345, 6, "A", 7, "B", 8) }

        val response = connector.executeCustomCommand(TandemCustomCommand.GET_PUMP_INFO, null)

        assertThat(sent.single()).isInstanceOf(PumpVersionRequest::class.java)
        assertThat(response.isSuccess).isTrue()
        assertThat((response.value as PumpVersionDto).serialNum).isEqualTo(12345L)
    }

    @Test
    fun `pump info with no answer fails`() {
        assertThat(connector.executeCustomCommand(TandemCustomCommand.GET_PUMP_INFO, null).isSuccess).isFalse()
    }

    @Test
    fun `alerts are read`() {
        responder = { AlertStatusResponse(BigInteger.ONE) }

        val response = connector.executeCustomCommand(TandemCustomCommand.GET_ALERTS, null)

        assertThat(sent.single()).isInstanceOf(AlertStatusRequest::class.java)
        assertThat(response.isSuccess).isTrue()
        assertThat((response.value as AlertStatusDto).intMap).isEqualTo(BigInteger.ONE)
    }

    @Test
    fun `alerts with no answer fail`() {
        assertThat(connector.executeCustomCommand(TandemCustomCommand.GET_ALERTS, null).isSuccess).isFalse()
    }

    @Test
    fun `alarms are read`() {
        responder = { AlarmStatusResponse(BigInteger.TWO) }

        val response = connector.executeCustomCommand(TandemCustomCommand.GET_ALARMS, null)

        assertThat(sent.single()).isInstanceOf(AlarmStatusRequest::class.java)
        assertThat(response.isSuccess).isTrue()
        assertThat((response.value as AlarmStatusDto).intMap).isEqualTo(BigInteger.TWO)
    }

    @Test
    fun `alarms with no answer fail`() {
        assertThat(connector.executeCustomCommand(TandemCustomCommand.GET_ALARMS, null).isSuccess).isFalse()
    }

    @Test
    fun `alert is dismissed with its id`() {
        responder = { DismissNotificationResponse(0) }

        val response = connector.executeCustomCommand(TandemCustomCommand.DISMISS_ALERT, 12L)

        val request = sentOf<DismissNotificationRequest>().single()
        assertThat(request.notificationId).isEqualTo(12L)
        assertThat(request.notificationType).isEqualTo(DismissNotificationRequest.NotificationType.ALERT)
        assertThat(response.isSuccess).isTrue()
    }

    @Test
    fun `alert dismiss refused or with no answer fails`() {
        responder = { DismissNotificationResponse(1) }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.DISMISS_ALERT, 12L).isSuccess).isFalse()

        responder = { null }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.DISMISS_ALERT, 12L).isSuccess).isFalse()
    }

    /** A pump with these active. The malfunction bits are read with the newer request, or with the older one when [newer] is false. */
    private fun pumpWith(highest: HighestAamResponse, alerts: Long = 0, alarms: Long = 0, malfunctions: Long = 0, newer: Boolean = true) {
        responder = {
            when (it) {
                is HighestAamRequest        -> highest
                is AlertStatusRequest       -> AlertStatusResponse(BigInteger.valueOf(alerts))
                is AlarmStatusRequest       -> AlarmStatusResponse(BigInteger.valueOf(alarms))
                is ActiveAamBitsRequest     -> if (newer) ActiveAamBitsResponse(BigInteger.ZERO, BigInteger.valueOf(malfunctions), AamType.MALFUNCTION) else null
                is MalfunctionStatusRequest -> MalfunctionBitmaskStatusResponse(BigInteger.valueOf(malfunctions))
                else                        -> null
            }
        }
    }

    private fun readMalfunction(): MalfunctionStatusDto =
        connector.executeCustomCommand(TandemCustomCommand.GET_MALFUNCTIONS, null).also { assertThat(it.isSuccess).isTrue() }.value as MalfunctionStatusDto

    @Test
    fun `a pump with nothing active has no malfunction, and one read says so`() {
        pumpWith(HighestAamResponse(0, 0, ByteArray(3)))

        assertThat(readMalfunction().code).isNull()
        assertThat(sent.map { it.javaClass }).containsExactly(HighestAamRequest::class.java)
    }

    /** The values of the test in pumpX2 (`NotificationBundleTest`). */
    @Test
    fun `a malfunction has the code that the pump shows`() {
        pumpWith(HighestAamResponse(12, 0x2071, byteArrayOf(4, -1, -1)), malfunctions = 1L shl 12)

        assertThat(readMalfunction().code).isEqualTo("12-0x2071")
        assertThat(sentOf<ActiveAamBitsRequest>().single().cargo).isEqualTo(byteArrayOf(4))
        assertThat(sentOf<MalfunctionStatusRequest>()).isEmpty()
    }

    @Test
    fun `a pump that does not know the newer request is asked with the older one`() {
        pumpWith(HighestAamResponse(12, 0x2071, byteArrayOf(4, -1, -1)), malfunctions = 1L shl 12, newer = false)

        assertThat(readMalfunction().code).isEqualTo("12-0x2071")
    }

    /** The same id is an alert, an alarm or a malfunction. */
    @Test
    fun `an active alert or alarm with the id is no malfunction`() {
        pumpWith(HighestAamResponse(2, 0x2001, ByteArray(3)), alarms = 1L shl 2)
        assertThat(readMalfunction().code).isNull()

        pumpWith(HighestAamResponse(2, 0x2001, ByteArray(3)), alerts = 1L shl 2)
        assertThat(readMalfunction().code).isNull()
    }

    @Test
    fun `an id that is not an active malfunction is none`() {
        pumpWith(HighestAamResponse(12, 0x2071, ByteArray(3)), malfunctions = 1L shl 3)

        assertThat(readMalfunction().code).isNull()
    }

    /** With one answer lost it is not known what the id is, so the alert of a malfunction must not end, and none may start. */
    @Test
    fun `malfunctions fail when one of the answers is lost`() {
        listOf(HighestAamRequest::class, AlertStatusRequest::class, AlarmStatusRequest::class).forEach { lost ->
            pumpWith(HighestAamResponse(12, 0x2071, byteArrayOf(4, -1, -1)), malfunctions = 1L shl 12)
            val answer = responder
            responder = { if (lost.isInstance(it)) null else answer(it) }

            assertWithMessage(lost.simpleName).that(connector.executeCustomCommand(TandemCustomCommand.GET_MALFUNCTIONS, null).isSuccess).isFalse()
        }
        pumpWith(HighestAamResponse(12, 0x2071, byteArrayOf(4, -1, -1)), malfunctions = 1L shl 12)
        val answer = responder
        responder = { if (it is ActiveAamBitsRequest || it is MalfunctionStatusRequest) null else answer(it) }
        assertThat(connector.executeCustomCommand(TandemCustomCommand.GET_MALFUNCTIONS, null).isSuccess).isFalse()
    }

    @Test
    fun `a custom command that is not handled fails and sends nothing`() {
        val response = connector.executeCustomCommand(TandemCustomCommand.SET_PUMP_SOUNDS, null)

        assertThat(response.isSuccess).isFalse()
        assertThat(sent).isEmpty()
    }

    // ----- helpers -----

    private fun tempRateStatus(active: Boolean, id: Int, percent: Int, start: Instant, durationSec: Long): TempRateStatusResponse {
        val raw = ByteArray(16)
        raw[0] = if (active) 1 else 0
        raw[1] = (id and 0xFF).toByte()
        raw[2] = ((id shr 8) and 0xFF).toByte()
        raw[3] = percent.toByte()
        writeUint32(raw, 4, pumpSeconds(start))
        writeUint32(raw, 8, 1000)
        writeUint32(raw, 12, durationSec)
        return TempRateStatusResponse(raw)
    }

    private fun writeUint32(raw: ByteArray, offset: Int, value: Long) {
        for (i in 0..3) raw[offset + i] = ((value shr (8 * i)) and 0xFF).toByte()
    }

    private fun homeScreen(basalIcon: HomeScreenMirrorResponse.BasalStatusIcon): HomeScreenMirrorResponse =
        HomeScreenMirrorResponse(0, 0, 0, 0, 0, basalIcon.id(), 0, false, false)

    companion object {

        private const val ADDRESS = "00:11:22:33:44:55"
    }
}
