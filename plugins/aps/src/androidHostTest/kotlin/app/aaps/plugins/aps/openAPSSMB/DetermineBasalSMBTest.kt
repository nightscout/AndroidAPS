package app.aaps.plugins.aps.openAPSSMB

import app.aaps.core.data.configuration.Constants
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.AutosensResult
import app.aaps.core.interfaces.aps.CurrentTemp
import app.aaps.core.interfaces.aps.GlucoseStatusSMB
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.aps.MealData
import app.aaps.core.interfaces.aps.OapsProfile
import app.aaps.core.interfaces.aps.RT
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Guards against non-finite values escaping the algorithm.
 *
 * These are the first tests that run `determine_basal` itself - the plugin tests mock this class out,
 * and every replay fixture in `app/src/androidTest/assets/results/` has both carbs and mealCOB at 0,
 * so the whole COB prediction path had no coverage at all.
 */
class DetermineBasalSMBTest : TestBaseWithProfile() {

    private lateinit var sut: DetermineBasalSMB

    private val currentTime = 1656358822000L

    @BeforeEach
    fun setup() {
        sut = DetermineBasalSMB(profileUtil, fabricPrivacy)
    }

    // BG well above target and steady, timestamped now so the bad-CGM guard does not return early.
    private fun glucoseStatus() = GlucoseStatusSMB(
        glucose = 150.0,
        noise = 0.0,
        delta = 5.0,
        shortAvgDelta = 5.0,
        longAvgDelta = 5.0,
        date = currentTime
    )

    // 48 ticks is what IobCobCalculatorPlugin.calculateIobArrayForSMB produces. The COB prediction
    // only lowers minCOBPredBG after 18 ticks and UAM after 12, so a shorter array would silently
    // skip the blend this test is about. Every tick needs iobWithZeroTemp or determine_basal throws.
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

    private fun profile() = OapsProfile(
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
        insulinDivisor = 75,
        TDD = 40.0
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
            dynIsfMode = false
        )

    private fun runAt(bg: Double, delta: Double, profile: OapsProfile = profile(), iob: Array<IobTotal> = iobArray()): RT =
        sut.determine_basal(
            glucose_status = GlucoseStatusSMB(glucose = bg, noise = 0.0, delta = delta, shortAvgDelta = delta, longAvgDelta = delta, date = currentTime),
            currenttemp = CurrentTemp(0, 0.0, null),
            iob_data_array = iob,
            profile = profile,
            autosens_data = AutosensResult(ratio = 1.0),
            meal_data = MealData(
                carbs = 0.0,
                mealCOB = 0.0,
                slopeFromMaxDeviation = 0.0,
                slopeFromMinDeviation = 0.0,
                lastBolusTime = currentTime - 3600000L,
                lastCarbTime = currentTime - 4 * 3600000L
            ),
            microBolusAllowed = false,
            currentTime = currentTime,
            flatBGsDetected = false,
            dynIsfMode = false
        )

    /** Dividing by the basal gave Infinity, and every such loop run was reported as a non-finite value. */
    @Test
    fun `a basal of 0 is not reported as a non-finite value and still gives a zero temp`() {
        listOf(100.0 to 0.0, 100.0 to -5.0, 60.0 to -5.0).forEach { (bg, delta) ->
            val rT = runAt(bg, delta, profile().copy(current_basal = 0.0))

            assertThat(rT.toString()).doesNotContain("roundNonFinite")
            assertThat(rT.rate).isEqualTo(0.0)
            assertThat(rT.duration).isEqualTo(30)
        }
    }

    /** `round()` is called from many places. A report must say which value broke, or it cannot find the bug. */
    @Test
    fun `a non-finite value is reported with the name of the value`() {
        val badActivity = iobArray().also { ticks -> ticks.forEach { it.activity = Double.NaN } }

        assertThat(runAt(150.0, 5.0, iob = badActivity).toString()).contains("roundNonFinite_deviation=NaN")
    }

    /** SMB logs the two min*PredBG lines to consoleLog, AutoISF to consoleError - join both. */
    private fun RT.console(): String = (consoleLog.orEmpty() + consoleError.orEmpty()).joinToString(" ")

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
        // carbs is summed over a window measured from now, mealCOB comes from the last autosens
        // bucket, so carbs can reach 0 while COB is still on board. mealCOB / 0 used to be Infinity,
        // and (1 - Infinity) * UAMpredBG + Infinity * COBpredBG is NaN.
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

        // Fail loudly if the fixture stopped reaching the blend, otherwise this test would pass for
        // the wrong reason.
        assertThat(rT.console()).contains("minCOBPredBG")
        assertThat(rT.console()).contains("minUAMPredBG")

        assertThat(rT.console()).doesNotContain("avgPredBG: NaN")
        assertThat(rT.insulinReq).isNotNull()
        assertThat(rT.insulinReq!!.isFinite()).isTrue()
    }

    @Test
    fun `non-finite COB aborts the run instead of dosing`() {
        // An infinite mealCOB poisons the carb absorption math and then the minGuardBG blend. The
        // assertion is deliberately not tied to one guard - whichever fires first is fine, the point is
        // that the run stops. Without the aborts, NaN makes every "<" comparison false, so the SMB
        // suppression and the predictive low glucose suspend would be skipped in silence.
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
        // No temp is running, so the abort must leave the pump alone rather than invent a dose.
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
        assertThat(rT.rate).isEqualTo(1.0) // profile basal, not a zero temp
        assertThat(rT.duration).isEqualTo(30)
    }

    @Test
    fun `setTempBasal falls back to profile basal for a non-finite rate`() {
        // A NaN rate passes both clamps untouched, because every comparison with NaN is false, and
        // DetermineBasalResult turns rT.rate into a real pump command. Zero would be worse than the
        // fallback: it withholds basal for the whole duration.
        val rT = RT(algorithm = APSResult.Algorithm.SMB, runningDynamicIsf = false)

        val result = sut.setTempBasal(Double.NaN, 30, profile(), rT, CurrentTemp(0, 0.0, null))

        assertThat(result.rate).isEqualTo(1.0)
        assertThat(result.rate).isNotEqualTo(0.0)
        assertThat(result.duration).isEqualTo(30)
        assertThat(result.reason.toString()).contains("Setting neutral temp basal")
    }

    /**
     * A zero temp shorter than 30 minutes becomes a 30 minute temp, and the rate has to be the basal
     * that was NOT withheld - issue #5082.
     *
     * The pump is given 30 minutes because a shorter zero temp is not worth setting, so to hold back
     * `durationReq` minutes of basal the rate must deliver the other `30 - durationReq` minutes spread
     * over the whole half hour. oref computes `basal * durationReq / 30`, which is the complement of
     * that, so asking to hold back nearly the whole 30 minutes delivered nearly the whole basal
     * instead - in the one case where the algorithm has just decided a low is coming.
     *
     * The fixture puts the worst case far enough below target to want 29 of the 30 minutes held back,
     * so the correct rate is 1/30 of a 1.0 U/h basal. The inverted form returns 0.97 here.
     */
    @Test
    fun `a zero temp shorter than 30 minutes keeps only the basal that was not withheld`() {
        val rT = runWithSmb()

        // Fail loudly if the fixture stopped reaching the branch, otherwise this test passes for the
        // wrong reason - the >= 30 branch also reports a "30m low temp", but always at 0 U/h.
        assertThat(rT.reason.toString()).contains("30m low temp")

        assertThat(rT.rate).isEqualTo(0.03)
        assertThat(rT.duration).isEqualTo(30)
    }

    /**
     * The SMB path with a worst case below target: BG high and rising, so a bolus is wanted, while
     * enough insulin is already acting that the naive and minIOB predictions land under target and a
     * zero temp is wanted too. That combination is what reaches the low temp branch above; the plain
     * [run] fixture cannot, because it disallows microboluses.
     */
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
            meal_data = MealData(
                carbs = 0.0,
                mealCOB = 0.0,
                slopeFromMaxDeviation = 0.0,
                slopeFromMinDeviation = 0.0,
                lastBolusTime = currentTime - 3600000L,
                lastCarbTime = currentTime - 4 * 3600000L
            ),
            microBolusAllowed = true,
            currentTime = currentTime,
            flatBGsDetected = false,
            dynIsfMode = false
        )
    }

    // --- enable_smb and the temp target thresholds ---------------------------------------------

    private fun noMeal() = MealData(
        carbs = 0.0,
        mealCOB = 0.0,
        slopeFromMaxDeviation = 0.0,
        slopeFromMinDeviation = 0.0,
        lastBolusTime = currentTime - 3600000L,
        lastCarbTime = currentTime - 4 * 3600000L
    )

    /** "Enable SMB with temp targets" on, "with high temp targets" off: the common setup for an eating soon target. */
    private fun enableSmbWithTempTarget(targetMgdl: Double): Boolean =
        sut.enable_smb(
            profile = profile().copy(temptargetSet = true, enableSMB_with_temptarget = true, allowSMB_with_high_temptarget = false),
            microBolusAllowed = true,
            meal_data = noMeal(),
            target_bg = targetMgdl
        )

    /**
     * 5.5 mmol/L is 99.09 mg/dL with the 18.01559 factor. It is the normal target, not a high one, and
     * it was 99.0 with the old factor, so it enabled SMB. 5.6 mmol/L is above the normal target and
     * disables SMB, as before.
     */
    @Test
    fun `a 5_5 mmol temp target keeps SMB and 5_6 disables it`() {
        assertThat(enableSmbWithTempTarget(5.5 * Constants.MMOLL_TO_MGDL)).isTrue()
        assertThat(enableSmbWithTempTarget(5.6 * Constants.MMOLL_TO_MGDL)).isFalse()
    }

    /** A 5.5 mmol/L row stored by 3.4, with the 18.0 factor, reads 99.0 and must behave the same. */
    @Test
    fun `a temp target stored with the old factor behaves like the new one`() {
        assertThat(enableSmbWithTempTarget(5.5 * 18.0)).isTrue()
        assertThat(enableSmbWithTempTarget(5.6 * 18.0)).isFalse()
    }

    @Test
    fun `99 mg_dL keeps SMB and 100 disables it`() {
        assertThat(enableSmbWithTempTarget(99.0)).isTrue()
        assertThat(enableSmbWithTempTarget(100.0)).isFalse()
    }

    // --- RT.smbAllowed, which the SMB triangle of the overview shows ----------------------------

    /** SMB always on and allowed, BG steady above the target. Each test changes the one thing that stops SMB. */
    private fun smbAllowed(
        profile: OapsProfile = profile().copy(enableSMB_always = true),
        microBolusAllowed: Boolean = true,
        bg: Double = 150.0,
        delta: Double = 0.0,
        noise: Double = 0.0,
        mealData: MealData = noMeal(),
        iob: Array<IobTotal> = iobArray()
    ): Boolean? = sut.determine_basal(
        glucose_status = GlucoseStatusSMB(glucose = bg, noise = noise, delta = delta, shortAvgDelta = delta, longAvgDelta = delta, date = currentTime),
        currenttemp = CurrentTemp(0, 0.0, null),
        iob_data_array = iob,
        profile = profile,
        autosens_data = AutosensResult(ratio = 1.0),
        meal_data = mealData,
        microBolusAllowed = microBolusAllowed,
        currentTime = currentTime,
        flatBGsDetected = false,
        dynIsfMode = false
    ).smbAllowed

    /** A temp target of [mgdl], as the plugin passes it */
    private fun OapsProfile.withTempTarget(mgdl: Double) = copy(temptargetSet = true, min_bg = mgdl, max_bg = mgdl, target_bg = mgdl)

    @Test
    fun `a run that could give an SMB says so, also when it needs no insulin`() {
        assertThat(smbAllowed()).isTrue()
        // At the target and steady: nothing to correct, but SMB is in use
        assertThat(smbAllowed(bg = 100.0, iob = Array(48) { i ->
            val time = currentTime + i * 5 * 60000L
            IobTotal(time = time, iob = 0.0, activity = 0.0, lastBolusTime = currentTime - 3600000L, iobWithZeroTemp = IobTotal(time = time, iob = 0.0, activity = 0.0))
        })).isTrue()
    }

    @Test
    fun `a high temp target stops SMB unless the user allows it`() {
        val always = profile().copy(enableSMB_always = true)
        assertThat(smbAllowed(profile = always.withTempTarget(140.0))).isFalse()
        assertThat(smbAllowed(profile = always.copy(allowSMB_with_high_temptarget = true).withTempTarget(140.0))).isTrue()
        assertThat(smbAllowed(profile = always.withTempTarget(5.5 * Constants.MMOLL_TO_MGDL))).isTrue()
        assertThat(smbAllowed(profile = always.withTempTarget(80.0))).isTrue()
    }

    @Test
    fun `a constraint stops SMB`() {
        assertThat(smbAllowed(microBolusAllowed = false)).isFalse()
    }

    @Test
    fun `without SMB always it needs carbs on board`() {
        val withCob = profile().copy(enableSMB_with_COB = true)
        assertThat(smbAllowed(profile = withCob)).isFalse()
        assertThat(smbAllowed(profile = withCob, mealData = noMeal().copy(carbs = 30.0, mealCOB = 20.0))).isTrue()
    }

    @Test
    fun `a low predicted glucose, a fast rise and a low glucose stop SMB`() {
        // A lot of insulin on board: the prediction goes under the threshold
        assertThat(smbAllowed(iob = Array(48) { i ->
            val time = currentTime + i * 5 * 60000L
            IobTotal(time = time, iob = 5.0, activity = 0.05, lastBolusTime = currentTime - 3600000L, iobWithZeroTemp = IobTotal(time = time, iob = 5.0, activity = 0.05))
        })).isFalse()
        // More than 20 % of the glucose in 5 minutes
        assertThat(smbAllowed(delta = 40.0)).isFalse()
        assertThat(smbAllowed(bg = 60.0)).isFalse()
    }

    @Test
    fun `a run that ends early on a bad reading gives no SMB`() {
        assertThat(smbAllowed(noise = 3.0)).isFalse()
    }
}
