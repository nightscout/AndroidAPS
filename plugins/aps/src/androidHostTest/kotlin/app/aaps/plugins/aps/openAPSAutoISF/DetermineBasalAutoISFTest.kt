package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.data.configuration.Constants
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.AutosensResult
import app.aaps.core.interfaces.aps.CurrentTemp
import app.aaps.core.interfaces.aps.GlucoseStatusSMB
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.aps.MealData
import app.aaps.core.interfaces.aps.OapsProfileAutoIsf
import app.aaps.core.interfaces.aps.RT
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Twin of `DetermineBasalSMBTest`. The two algorithms share this code almost line for line, but only
 * the SMB copy was hardened against non-finite values earlier, so AutoISF is the one where a NaN used
 * to reach rT.insulinReq and rT.rate and crash RT.serialize.
 */
class DetermineBasalAutoISFTest : TestBaseWithProfile() {

    private lateinit var sut: DetermineBasalAutoISF

    private val currentTime = 1656358822000L

    @BeforeEach
    fun setup() {
        sut = DetermineBasalAutoISF(profileUtil)
    }

    private fun glucoseStatus() = GlucoseStatusSMB(
        glucose = 150.0,
        noise = 0.0,
        delta = 5.0,
        shortAvgDelta = 5.0,
        longAvgDelta = 5.0,
        date = currentTime
    )

    private fun iobArray() = Array(48) { i ->
        val time = currentTime + i * 5 * 60000L
        IobTotal(
            time = time,
            iob = 1.0,
            activity = 0.0,
            lastBolusTime = currentTime - 3600000L,
            iobWithZeroTemp = IobTotal(time = time, iob = 1.0, activity = 0.0)
        )
    }

    private fun profile() = OapsProfileAutoIsf(
        dia = 0.0,
        min_5m_carbimpact = 0.0,
        max_iob = 7.0,
        max_daily_basal = 1.0,
        max_basal = 4.0,
        min_bg = 100.0,
        max_bg = 100.0,
        target_bg = 100.0,
        carb_ratio = 10.0,
        sens = 50.0,
        autosens_adjust_targets = false,
        max_daily_safety_multiplier = 3.0,
        current_basal_safety_multiplier = 4.0,
        high_temptarget_raises_sensitivity = false,
        low_temptarget_lowers_sensitivity = false,
        sensitivity_raises_target = false,
        resistance_lowers_target = false,
        adv_target_adjustments = false,
        exercise_mode = false,
        half_basal_exercise_target = 160,
        maxCOB = 120,
        skip_neutral_temps = false,
        remainingCarbsCap = 90,
        enableUAM = true,
        A52_risk_enable = false,
        SMBInterval = 3,
        enableSMB_with_COB = false,
        enableSMB_with_temptarget = false,
        allowSMB_with_high_temptarget = false,
        enableSMB_always = false,
        enableSMB_after_carbs = false,
        maxSMBBasalMinutes = 30,
        maxUAMSMBBasalMinutes = 30,
        bolus_increment = 0.1,
        carbsReqThreshold = 1,
        current_basal = 1.0,
        temptargetSet = false,
        autosens_max = 1.2,
        out_units = "mg/dl",
        lgsThreshold = null,
        variable_sens = 50.0,
        autoISF_version = "3.0",
        enable_autoISF = false,
        autoISF_max = 1.0,
        autoISF_min = 1.0,
        bgAccel_ISF_weight = 0.0,
        bgBrake_ISF_weight = 0.0,
        pp_ISF_weight = 0.0,
        lower_ISFrange_weight = 0.0,
        higher_ISFrange_weight = 0.0,
        dura_ISF_weight = 0.0,
        smb_delivery_ratio = 0.5,
        smb_delivery_ratio_min = 0.5,
        smb_delivery_ratio_max = 0.5,
        smb_delivery_ratio_bg_range = 0.0,
        smb_max_range_extension = 1.0,
        enableSMB_EvenOn_OddOff_always = false,
        iob_threshold_percent = 100,
        profile_percentage = 100
    )

    private fun run(mealData: MealData, currentTemp: CurrentTemp = CurrentTemp(0, 0.0, null), flatBGsDetected: Boolean = false): RT =
        sut.determine_basal(
            glucose_status = glucoseStatus(),
            currenttemp = currentTemp,
            iob_data_array = iobArray(),
            profile = profile(),
            autosens_data = AutosensResult(ratio = 1.0),
            meal_data = mealData,
            microBolusAllowed = false,
            currentTime = currentTime,
            flatBGsDetected = flatBGsDetected,
            autoIsfMode = false,
            loop_wanted_smb = "AAPS",
            profile_percentage = 100,
            smb_ratio = 0.5,
            smb_max_range_extension = 1.0,
            iob_threshold_percent = 100,
            auto_isf_consoleError = mutableListOf(),
            auto_isf_consoleLog = mutableListOf()
        )

    private fun RT.console(): String = (consoleLog.orEmpty() + consoleError.orEmpty()).joinToString(" ")

    private fun runAt(bg: Double, delta: Double, currentBasal: Double = 1.0, activity: Double = 0.0): RT =
        sut.determine_basal(
            glucose_status = GlucoseStatusSMB(glucose = bg, noise = 0.0, delta = delta, shortAvgDelta = delta, longAvgDelta = delta, date = currentTime),
            currenttemp = CurrentTemp(0, 0.0, null),
            iob_data_array = iobArray().also { ticks -> ticks.forEach { it.activity = activity } },
            profile = profile().copy(current_basal = currentBasal),
            autosens_data = AutosensResult(ratio = 1.0),
            meal_data = noMeal(),
            microBolusAllowed = false,
            currentTime = currentTime,
            flatBGsDetected = false,
            autoIsfMode = false,
            loop_wanted_smb = "AAPS",
            profile_percentage = 100,
            smb_ratio = 0.5,
            smb_max_range_extension = 1.0,
            iob_threshold_percent = 100,
            auto_isf_consoleError = mutableListOf(),
            auto_isf_consoleLog = mutableListOf()
        )

    /** Dividing by the basal gave Infinity, and every such loop run was reported as a non-finite value. */
    @Test
    fun `a basal of 0 is not reported as a non-finite value and still gives a zero temp`() {
        listOf(100.0 to 0.0, 100.0 to -5.0, 60.0 to -5.0).forEach { (bg, delta) ->
            val rT = runAt(bg, delta, currentBasal = 0.0)

            assertThat(rT.toString()).doesNotContain("roundNonFinite")
            assertThat(rT.rate).isEqualTo(0.0)
            assertThat(rT.duration).isEqualTo(30)
        }
    }

    /** `round()` is called from many places. A report must say which value broke, or it cannot find the bug. */
    @Test
    fun `a non-finite value is reported with the name of the value`() {
        assertThat(runAt(150.0, 5.0, activity = Double.NaN).toString()).contains("roundNonFinite_deviation=NaN")
    }

    /**
     * `DetermineBasalResult.stoppedEarly` takes a result without eventual BG for the return of the CGM data
     * checks, and such a result is not stored (#5413). That return has none, a full run has one.
     */
    @Test
    fun `only the return of the CGM data checks has no eventual BG`() {
        val noMeal = MealData(
            carbs = 0.0,
            mealCOB = 0.0,
            slopeFromMaxDeviation = 0.0,
            slopeFromMinDeviation = 0.0,
            lastBolusTime = currentTime - 3600000L,
            lastCarbTime = currentTime - 4 * 3600000L
        )

        val flat = run(noMeal, flatBGsDetected = true)
        assertThat(flat.reason.toString()).contains("CGM data is unchanged")
        assertThat(flat.eventualBG).isNull()
        assertThat(run(noMeal).eventualBG).isNotNull()
    }

    @Test
    fun `COB left after carbs aged out does not poison the prediction blend`() {
        val rT = run(
            MealData(
                carbs = 0.0,
                mealCOB = 20.0,
                slopeFromMaxDeviation = 0.0,
                slopeFromMinDeviation = 0.0,
                lastBolusTime = currentTime - 3600000L,
                lastCarbTime = currentTime - 4 * 3600000L
            )
        )

        assertThat(rT.console()).contains("minCOBPredBG")
        assertThat(rT.console()).contains("minUAMPredBG")

        assertThat(rT.console()).doesNotContain("avgPredBG: NaN")
        assertThat(rT.insulinReq).isNotNull()
        assertThat(rT.insulinReq!!.isFinite()).isTrue()
        assertThat(rT.rate?.isFinite() ?: true).isTrue()
    }

    @Test
    fun `non-finite COB aborts the run instead of dosing`() {
        val rT = run(
            MealData(
                carbs = 20.0,
                mealCOB = Double.POSITIVE_INFINITY,
                slopeFromMaxDeviation = 0.0,
                slopeFromMinDeviation = 0.0,
                lastBolusTime = currentTime - 3600000L,
                lastCarbTime = currentTime - 3600000L
            )
        )

        assertThat(rT.reason.toString()).contains("Aborting run:")
        assertThat(rT.rate).isNull()
        assertThat(rT.duration).isNull()
        assertThat(rT.units).isNull()
    }

    @Test
    fun `non-finite COB replaces a running high temp with a neutral temp`() {
        val rT = run(
            MealData(
                carbs = 20.0,
                mealCOB = Double.POSITIVE_INFINITY,
                slopeFromMaxDeviation = 0.0,
                slopeFromMinDeviation = 0.0,
                lastBolusTime = currentTime - 3600000L,
                lastCarbTime = currentTime - 3600000L
            ),
            currentTemp = CurrentTemp(duration = 30, rate = 3.0, minutesrunning = 5)
        )

        assertThat(rT.reason.toString()).contains("Aborting run:")
        assertThat(rT.rate).isEqualTo(1.0)
        assertThat(rT.duration).isEqualTo(30)
    }

    @Test
    fun `setTempBasal falls back to profile basal for a non-finite rate`() {
        val rT = RT(algorithm = APSResult.Algorithm.AUTO_ISF, runningDynamicIsf = false)

        val result = sut.setTempBasal(Double.NaN, 30, profile(), rT, CurrentTemp(0, 0.0, null))

        assertThat(result.rate).isEqualTo(1.0)
        assertThat(result.rate).isNotEqualTo(0.0)
        assertThat(result.duration).isEqualTo(30)
        assertThat(result.reason.toString()).contains("Setting neutral temp basal")
    }

    /**
     * The same rule as in `DetermineBasalSMBTest` - issue #5082. AutoISF carries its own copy of the
     * low temp branch, so it needs its own guard: a fix applied to only one of the two files would
     * otherwise go unnoticed here.
     */
    @Test
    fun `a zero temp shorter than 30 minutes keeps only the basal that was not withheld`() {
        val rT = runWithSmb()

        assertThat(rT.reason.toString()).contains("30m low temp")

        assertThat(rT.rate).isEqualTo(0.03)
        assertThat(rT.duration).isEqualTo(30)
    }

    /** BG high and rising so a bolus is wanted, with enough insulin acting that the worst case lands below target. */
    private fun runWithSmb(): RT {
        val iobs = Array(48) { i ->
            val time = currentTime + i * 5 * 60000L
            IobTotal(
                time = time,
                iob = 1.3,
                activity = 0.0105,
                lastBolusTime = currentTime - 3600000L,
                iobWithZeroTemp = IobTotal(time = time, iob = 1.3, activity = 0.0105)
            )
        }
        return sut.determine_basal(
            glucose_status = glucoseStatus(),
            currenttemp = CurrentTemp(0, 0.0, null),
            iob_data_array = iobs,
            profile = profile().copy(enableSMB_always = true),
            autosens_data = AutosensResult(ratio = 1.0),
            meal_data = noMeal(),
            microBolusAllowed = true,
            currentTime = currentTime,
            flatBGsDetected = false,
            autoIsfMode = false,
            loop_wanted_smb = "AAPS",
            profile_percentage = 100,
            smb_ratio = 0.5,
            smb_max_range_extension = 1.0,
            iob_threshold_percent = 100,
            auto_isf_consoleError = mutableListOf(),
            auto_isf_consoleLog = mutableListOf()
        )
    }

    private fun noMeal() = MealData(
        carbs = 0.0,
        mealCOB = 0.0,
        slopeFromMaxDeviation = 0.0,
        slopeFromMinDeviation = 0.0,
        lastBolusTime = currentTime - 3600000L,
        lastCarbTime = currentTime - 4 * 3600000L
    )

    /** "Always enable SMB" on, "with high temp targets" off: only a high temp target turns SMB off here. */
    private fun enableSmbAlwaysWithTempTarget(targetMgdl: Double): Boolean =
        sut.enable_smb(
            profile = profile().copy(temptargetSet = true, enableSMB_always = true, allowSMB_with_high_temptarget = false),
            microBolusAllowed = true,
            meal_data = noMeal(),
            target_bg = targetMgdl
        )

    /**
     * The same line as in `DetermineBasalSMBTest`: 99 mg/dL and 5.5 mmol/L are normal, 100 mg/dL and 5.6 mmol/L
     * are high. AutoISF used 100 here before, so a 100 mg/dL temp target kept SMB while it already counted as
     * high for the sensitivity.
     */
    @Test
    fun `a high temp target disables SMB at the same line as in SMB`() {
        assertThat(enableSmbAlwaysWithTempTarget(99.0)).isTrue()
        assertThat(enableSmbAlwaysWithTempTarget(5.5 * Constants.MMOLL_TO_MGDL)).isTrue()
        assertThat(enableSmbAlwaysWithTempTarget(5.5 * 18.0)).isTrue()
        assertThat(enableSmbAlwaysWithTempTarget(100.0)).isFalse()
        assertThat(enableSmbAlwaysWithTempTarget(5.6 * Constants.MMOLL_TO_MGDL)).isFalse()
    }

    // --- RT.smbAllowed, which the SMB triangle of the overview shows ----------------------------

    /** SMB always on and allowed, BG steady above the target, with a temp target of [tempTargetMgdl] when given */
    private fun smbAllowed(loopWantedSmb: String = "AAPS", tempTargetMgdl: Double? = null, microBolusAllowed: Boolean = true, delta: Double = 0.0): Boolean? {
        val always = profile().copy(enableSMB_always = true, allowSMB_with_high_temptarget = false)
        return sut.determine_basal(
            glucose_status = glucoseStatus().copy(delta = delta, shortAvgDelta = delta, longAvgDelta = delta),
            currenttemp = CurrentTemp(0, 0.0, null),
            iob_data_array = iobArray(),
            profile = tempTargetMgdl?.let { always.copy(temptargetSet = true, min_bg = it, max_bg = it, target_bg = it) } ?: always,
            autosens_data = AutosensResult(ratio = 1.0),
            meal_data = noMeal(),
            microBolusAllowed = microBolusAllowed,
            currentTime = currentTime,
            flatBGsDetected = false,
            autoIsfMode = false,
            loop_wanted_smb = loopWantedSmb,
            profile_percentage = 100,
            smb_ratio = 0.5,
            smb_max_range_extension = 1.0,
            iob_threshold_percent = 100,
            auto_isf_consoleError = mutableListOf(),
            auto_isf_consoleLog = mutableListOf()
        ).smbAllowed
    }

    @Test
    fun `the run says if it allowed SMB, as in SMB`() {
        assertThat(smbAllowed()).isTrue()
        assertThat(smbAllowed(tempTargetMgdl = 140.0)).isFalse()
        assertThat(smbAllowed(microBolusAllowed = false)).isFalse()
        assertThat(smbAllowed(delta = 40.0)).isFalse()
    }

    /**
     * With "Enable SMB on even target" the target decides and not the temp target rule: an even high temp target
     * keeps SMB, an odd target stops it also without a temp target. See `OpenAPSAutoISFPlugin.loop_smb`.
     */
    @Test
    fun `with SMB on even target the target decides`() {
        assertThat(smbAllowed(loopWantedSmb = "enforced", tempTargetMgdl = 120.0)).isTrue()
        assertThat(smbAllowed(loopWantedSmb = "blocked")).isFalse()
        assertThat(smbAllowed(loopWantedSmb = "iobTH")).isFalse()
    }
}
