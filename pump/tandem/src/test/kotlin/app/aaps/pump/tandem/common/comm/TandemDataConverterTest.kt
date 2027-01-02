package app.aaps.pump.tandem.common.comm

import android.content.Context
import app.aaps.core.interfaces.aps.APS
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.objects.extensions.pureProfileFromJson
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.pump.tandem.common.data.BasalProfileDto
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.common.driver.connector.defs.PumpCommandType
import app.aaps.pump.tandem.common.defs.BolusType
import app.aaps.pump.tandem.TandemMobiPumpModel
import app.aaps.pump.tandem.common.data.IDPSegmentDto
import app.aaps.pump.tandem.common.data.PumpProfileDto
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.impl.utils.DateUtilImpl
import app.aaps.shared.tests.TestBase
import app.aaps.shared.tests.TestPumpPlugin
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBatteryAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBatteryV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.InsulinStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateResponse
import java.time.Instant
import org.json.JSONObject
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertNotNull
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.anyString
import org.mockito.Mockito.`when`
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TandemDataConverterTest : TestBase() {

    private companion object {

        const val BOLUS_ID = 1234
        const val BOLUS_PUMP_SECONDS = 600_000_000L
        val TANDEM_EPOCH: Instant = Instant.parse("2008-01-01T00:00:00Z")
    }

    @Mock lateinit var activePlugin: ActivePlugin
    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var context: Context
    @Mock lateinit var aps: APS
    @Mock lateinit var tandemPumpStatus: TandemPumpStatus
    @Mock lateinit var tandemPumpUtil : TandemPumpUtil


    var dateUtil : DateUtil? = null
    var unitToTest: TandemDataConverter? = null
    val gson : Gson = GsonBuilder().setPrettyPrinting().create()

    @BeforeEach
    fun prepare() {
        val testPumpPlugin = TestPumpPlugin(rh)

        tandemPumpUtil = Mockito.mock(TandemPumpUtil::class.java)
        tandemPumpStatus = Mockito.mock(TandemPumpStatus::class.java)


        unitToTest = TandemDataConverter(aapsLogger = aapsLogger,
                              pumpStatus = tandemPumpStatus,
                              pumpUtil = tandemPumpUtil)
        dateUtil = DateUtilImpl(context)
        `when`(activePlugin.activePump).thenReturn(testPumpPlugin)
        `when`(rh.gs(anyInt(), anyString())).thenReturn("")
        `when`(activePlugin.activeAPS).thenReturn(aps)
        `when`(tandemPumpUtil.gson).thenReturn(gson)
        `when`(tandemPumpStatus.pumpType).thenReturn(TandemMobiPumpModel)

    }


    @Test
    fun getInsulinStatus() {
        // The pump gives the reservoir in whole units.
        val insulinStatus = this.unitToTest!!.getInsulinStatus(InsulinStatusResponse(150, 0, 20))

        assertTrue(insulinStatus.isSuccess)
        assertEquals(150.0, insulinStatus.value!!, 0.001)
    }

    @Test
    fun getBolus() {
        // As the captured SMB of 2026-12-09 (status=1, bolusStatusId=3, delivered=130, requested=130, bolusSourceId=8),
        // with a bolus id and a time. Volumes are in milliunits, the time in seconds since 2008-01-01 (pump time).
        val bolus = this.unitToTest!!.getBolus(LastBolusStatusV2Response(1, BOLUS_ID, BOLUS_PUMP_SECONDS, 130, 3, 8, 0, 0, 130))

        assertTrue(bolus.isSuccess)
        val bolusData = bolus.value!!
        assertEquals(BOLUS_ID.toLong(), bolusData.bolusId)
        assertEquals(0.13, bolusData.amountImmediateDelivered!!, 0.0001)
        assertEquals(0.13, bolusData.amountImmediateRequested!!, 0.0001)
        assertTrue(bolusData.fullyDelivered)
        assertEquals(BolusType.NORMAL, bolusData.bolusType)
        assertEquals(TANDEM_EPOCH.plusSeconds(BOLUS_PUMP_SECONDS).toEpochMilli(), bolusData.timestamp)
    }

    @Test
    fun getBolusThePumpStopped() {
        // 0.5 U of 2.0 U given: the pump stopped the bolus (an occlusion, for example).
        val bolusData = this.unitToTest!!.getBolus(LastBolusStatusV2Response(1, BOLUS_ID, BOLUS_PUMP_SECONDS, 500, 3, 8, 0, 0, 2000)).value!!

        assertEquals(0.5, bolusData.amountImmediateDelivered!!, 0.0001)
        assertEquals(2.0, bolusData.amountImmediateRequested!!, 0.0001)
        assertFalse(bolusData.fullyDelivered)
    }

    /** 285 * 0.001 is 0.28500000000000003, which is 0.29 U on two decimals. The pump gave 0.285 U. */
    @Test
    fun getBolusGivesTheExactAmount() {
        val bolusData = this.unitToTest!!.getBolus(LastBolusStatusV2Response(1, BOLUS_ID, BOLUS_PUMP_SECONDS, 285, 3, 8, 0, 0, 1230)).value!!

        assertEquals(0.285, bolusData.amountImmediateDelivered)
        assertEquals(1.23, bolusData.amountImmediateRequested)
    }

    @Test
    fun getTempBasalRate() {
        // The pump gives the duration in seconds: 1800 s is 30 min.
        val tempRateResponse = this.unitToTest!!.getTempBasalRate(TempRateResponse(true, 150, 0L, 1800))

        assertNotNull(tempRateResponse)
        assertNotNull(tempRateResponse.value)
        val tempPair = tempRateResponse.value!!
        assertEquals(150.0, tempPair.insulinRate, 0.1)
        assertEquals(30, tempPair.durationMinutes)
    }

    @Test
    fun getBasalProfileResponse() {

        val settings = IDPSettingsResponse(1, "Basic", 6, 6, 25, true)
        val segments : MutableMap<Int, IDPSegmentResponse> = mutableMapOf()

        segments.put(0, IDPSegmentResponse(1, 0, 0, 800, 0, 0, 0, 0));
        segments.put(1, IDPSegmentResponse(1, 1, 5*60, 900, 0, 0, 0, 0));
        segments.put(2, IDPSegmentResponse(1, 2, 7*60, 1200, 0, 0, 0, 0));
        segments.put(3, IDPSegmentResponse(1, 3, 13*60, 1400, 0, 0, 0, 0));
        segments.put(4, IDPSegmentResponse(1, 4, 18*60, 2200, 0, 0, 0, 0));
        segments.put(5, IDPSegmentResponse(1, 5, 20*60, 3000, 0, 0, 0, 0));

        val profile = PumpProfileDto()

        profile.idpSettingsResponse = settings
        profile.mapSegments = segments


        val idpSegmentsFromProfile: DataCommandResponse<BasalProfileDto?> =
            this.unitToTest!!.getBasalProfileResponse(profile)

        val basalPatterns = idpSegmentsFromProfile.value!!.basalPatterns!!

        assertEquals(basalPatterns[0], 0.8)
        assertEquals(basalPatterns[1], 0.8)
        assertEquals(basalPatterns[2], 0.8)
        assertEquals(basalPatterns[3], 0.8)
        assertEquals(basalPatterns[4], 0.8)
        assertEquals(basalPatterns[5], 0.9)
        assertEquals(basalPatterns[6], 0.9)
        assertEquals(basalPatterns[7], 1.2)
        assertEquals(basalPatterns[8], 1.2)
        assertEquals(basalPatterns[9], 1.2)
        assertEquals(basalPatterns[10], 1.2)
        assertEquals(basalPatterns[11], 1.2)
        assertEquals(basalPatterns[12], 1.2)
        assertEquals(basalPatterns[13], 1.4)
        assertEquals(basalPatterns[14], 1.4)
        assertEquals(basalPatterns[15], 1.4)
        assertEquals(basalPatterns[16], 1.4)
        assertEquals(basalPatterns[17], 1.4)
        assertEquals(basalPatterns[18], 2.2)
        assertEquals(basalPatterns[19], 2.2)
        assertEquals(basalPatterns[20], 3.0)
        assertEquals(basalPatterns[21], 3.0)
        assertEquals(basalPatterns[22], 3.0)
        assertEquals(basalPatterns[23], 3.0)
    }

    private var okProfile = "{\"dia\":\"5\"," +
        "\"carbratio\":[{\"time\":\"00:00\",\"value\":\"30\"}," +
        "          {\"time\":\"08:00\",\"value\":\"50\"}," +
        "          {\"time\":\"12:00\",\"value\":\"20\"}," +
        "          {\"time\":\"19:00\",\"value\":\"60\"}]," +
        "\"sens\":[{\"time\":\"00:00\",\"value\":\"6\"}," +
        "          {\"time\":\"08:00\",\"value\":\"6.5\"}," +
        "          {\"time\":\"12:00\",\"value\":\"7\"}," +
        "          {\"time\":\"15:00\",\"value\":\"7.1\"}," +
        "          {\"time\":\"19:00\",\"value\":\"8\"}" +
        "]," +
        "\"timezone\":\"GMT\"," +
        "\"basal\":[{\"time\":\"00:00\",\"value\":\"0.8\"}," +
        "           {\"time\":\"05:00\",\"value\":\"0.9\"}," +
        "           {\"time\":\"07:00\",\"value\":\"1.2\"}," +
        "           {\"time\":\"13:00\",\"value\":\"1.4\"}," +
        "           {\"time\":\"18:00\",\"value\":\"2.2\"}," +
        "           {\"time\":\"20:00\",\"value\":\"3\"}" +
        "]," +
        "\"target_low\":[{\"time\":\"00:00\",\"value\":\"8\"}," +
        "                 {\"time\":\"06:00\",\"value\":\"6\"}," +
        "                 {\"time\":\"12:00\",\"value\":\"5\"}," +
        "                 {\"time\":\"19:00\",\"value\":\"6\"}]," +
        "\"target_high\":[{\"time\":\"00:00\",\"value\":\"8\"}," +
        "                 {\"time\":\"06:00\",\"value\":\"6\"}," +
        "                 {\"time\":\"12:00\",\"value\":\"5\"}," +
        "                 {\"time\":\"19:00\",\"value\":\"6\"}]," +
        "\"startDate\":\"1970-01-01T00:00:00.000Z\",\"units\":\"mmol\"}"



    @Test
    fun getIDPSegmentsFromProfile() {

        var profile = ProfileSealed.Pure(pureProfileFromJson(JSONObject(okProfile), dateUtil!!)!!, activePlugin)

        System.out.println("Profile ICS: ${profile.getIcsValues()}")

        val idpSegmentsFromProfile = this.unitToTest!!.getIDPSegmentsFromProfile(profile)

        assertTrue { idpSegmentsFromProfile.size == 6 }

            //val segment : IDPSegmentDto = idpSegmentsFromProfile[0]

        val gson : Gson = GsonBuilder().setPrettyPrinting().create();
        val strinJson : String  = gson.toJson(profile.getIsfsMgdlValues())

        System.out.println("ICS: ${strinJson}")

        checkSegment(segment = idpSegmentsFromProfile[0], timeAsHours = 0,
                     basalRate = 800, targetBg = 144, index = 0, sensitivity = 108, carbRatio = 30000)
        checkSegment(segment = idpSegmentsFromProfile[1], timeAsHours = 5,
                     basalRate = 900, targetBg = 144, index = 1, sensitivity = 108, carbRatio = 30000)
        checkSegment(segment = idpSegmentsFromProfile[2], timeAsHours = 7,
                     basalRate = 1200, targetBg = 108, index = 2, sensitivity = 108, carbRatio = 30000)
        checkSegment(segment = idpSegmentsFromProfile[3], timeAsHours = 13,
                     basalRate = 1400, targetBg = 90, index = 3, sensitivity = 126, carbRatio = 20000)
        // ISF 7.1 mmol/L is 127.93 mg/dL: rounded to 128, not cut to 127 (D5 in _docs/PUMP_DRIVER_ACCEPTANCE.md)
        checkSegment(segment = idpSegmentsFromProfile[4], timeAsHours = 18,
                     basalRate = 2200, targetBg = 90, index = 4, sensitivity = 128, carbRatio = 20000)
        checkSegment(segment = idpSegmentsFromProfile[5], timeAsHours = 20,
                     basalRate = 3000, targetBg = 108, index = 5, sensitivity = 144, carbRatio = 60000)

        // "\"sens\":[{\"time\":\"00:00\",\"value\":\"6\"}," +
        //     "          {\"time\":\"08:00\",\"value\":\"6.5\"}," +
        //     "          {\"time\":\"12:00\",\"value\":\"7\"}," +
        //     "          {\"time\":\"15:00\",\"value\":\"7.1\"}," +
        //     "          {\"time\":\"19:00\",\"value\":\"8\"}" +
        //     "]," +


    }

    fun checkSegment(segment : IDPSegmentDto, index: Int, timeAsHours: Int, basalRate: Int, targetBg: Int, sensitivity: Int, carbRatio: Long) {
        assertEquals(timeAsHours*60, segment.profileStartTime)
        assertEquals(basalRate, segment.profileBasalRate)
        assertEquals(targetBg, segment.profileTargetBG)
        assertEquals(index, segment.segmentIndex)
        assertEquals(sensitivity, segment.profileISF)
        assertEquals(carbRatio, segment.profileCarbRatio)
    }


    @Test
    fun getBatteryResponse() {
        val batteryResponse = this.unitToTest!!.getBatteryResponse(CurrentBatteryV2Response(0, 54, 0, 0, 0, 0, 0))

        assertNotNull(batteryResponse)
        assertEquals(54, batteryResponse.value)
    }




}