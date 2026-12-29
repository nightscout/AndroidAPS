package app.aaps.shared.tests

import android.app.Application
import android.content.res.Resources
import android.content.res.TypedArray
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.PS
import app.aaps.core.data.model.RM
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey
import app.aaps.core.keys.interfaces.DoubleNonPreferenceKey
import app.aaps.core.keys.interfaces.IntNonPreferenceKey
import app.aaps.core.keys.interfaces.LongNonPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.UnitDoublePreferenceKey
import app.aaps.core.objects.extensions.pureProfileFromJson
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.ui.R
import app.aaps.implementation.aps.DetermineBasalResult
import app.aaps.implementation.profile.ProfileStoreObject
import app.aaps.implementation.profile.ProfileUtilImpl
import app.aaps.implementation.pump.PumpEnactResultObject
import app.aaps.implementation.utils.DecimalFormatterImpl
import app.aaps.plugins.aps.openAPS.DeltaCalculator
import app.aaps.plugins.aps.openAPSSMB.GlucoseStatusCalculatorSMB
import app.aaps.shared.impl.utils.DateUtilImpl
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject
import org.junit.jupiter.api.BeforeEach
import org.mockito.ArgumentMatchers.anyDouble
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mock
import org.mockito.invocation.InvocationOnMock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.spy
import org.mockito.kotlin.whenever

@Suppress("SpellCheckingInspection")
open class TestBaseWithProfile : TestBase() {

    @Mock lateinit var activePlugin: ActivePlugin
    @Mock lateinit var rh: ResourceHelper

    /**
     * Real English for the five owners `:shared:tests` can see, for the collaborators this base builds
     * itself. They take a [app.aaps.core.interfaces.resources.TextResolver], and handing them the mocked
     * [rh] meant an unstubbed string came back as its own name - that is how `result.comment` read
     * "alreadyset" instead of "Already set".
     *
     * A subclass that needs a sixth owner builds its own with
     * `generatedTextResolver("<owner>" to <Owner>StringsValues::textOf)`; its property initialiser runs
     * after this one, so its registration wins.
     */
    val baseText: TextResolver = generatedTextResolver()
    @Mock lateinit var iobCobCalculator: IobCobCalculator
    @Mock lateinit var processedTbrEbData: ProcessedTbrEbData
    @Mock lateinit var fabricPrivacy: FabricPrivacy
    @Mock lateinit var profileFunction: ProfileFunction
    @Mock lateinit var config: Config
    @Mock lateinit var context: Application
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var constraintsChecker: ConstraintsChecker
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var theme: Resources.Theme
    @Mock lateinit var typedArray: TypedArray
    @Mock lateinit var profileRepository: ProfileRepository
    @Mock lateinit var ch: ConcentrationHelper

    /** Only for [apsResultProvider]: it gives the running mode. Many tests have their own `persistenceLayer`. */
    @Mock lateinit var apsResultPersistenceLayer: PersistenceLayer

    lateinit var dateUtil: DateUtil
    lateinit var profileUtil: ProfileUtil
    lateinit var decimalFormatter: DecimalFormatter
    lateinit var hardLimits: HardLimits
    lateinit var pumpEnactResultProvider: () -> PumpEnactResult
    lateinit var profileStoreProvider: () -> ProfileStore
    lateinit var glucoseStatusCalculatorSMB: GlucoseStatusCalculatorSMB
    lateinit var deltaCalculator: DeltaCalculator
    lateinit var apsResultProvider: () -> APSResult

    val someICfg = ICfg(insulinLabel = "Fake", insulinEndTime = 9 * 3600 * 1000, insulinPeakTime = 60 * 60 * 1000, concentration = 1.0)

    val smbGlucoseStatusProvider = object : GlucoseStatusProvider {
        override val glucoseStatusData: GlucoseStatus?
            get() = getGlucoseStatusData(false)

        override fun getGlucoseStatusData(allowOldData: Boolean): GlucoseStatus? = glucoseStatusCalculatorSMB.getGlucoseStatusData(allowOldData)

    }

    /** The SMB switch with no scene running: the "Enable SMB" checkbox, which tests stub on [preferences] */
    val smbSwitch = object : SmbSwitch {
        override fun inForce(): SmbSwitch.State = SmbSwitch.State(preferences.get(BooleanKey.ApsUseSmb), sceneName = null)
        override fun observe(): Flow<SmbSwitch.State> = flowOf(inForce())
    }

    private val injectors = mutableListOf<(Any) -> Unit>()
    fun addInjector(fn: (Any) -> Unit) {
        injectors.add(fn)
    }

    val injector = MetroMemberInjector {
            injectors.forEach { fn -> fn(it) }
            true
    }

    private lateinit var validProfileJSON: String
    private lateinit var invalidProfileJSON: String
    lateinit var validProfile: ProfileSealed.Pure
    lateinit var effectiveProfile: ProfileSealed.EPS
    lateinit var effectiveProfileSwitch: EPS
    lateinit var profileSwitch: PS
    lateinit var testPumpPlugin: TestPumpPlugin

    var now = 1656358822000L

    @Suppress("PropertyName") val TESTPROFILENAME = "someProfile"

    @BeforeEach
    fun prepareMock() {
        validProfileJSON = "{\"carbratio\":[{\"time\":\"00:00\",\"value\":\"30\"}],\"carbs_hr\":\"20\",\"delay\":\"20\",\"sens\":[{\"time\":\"00:00\",\"value\":\"3\"}," +
            "{\"time\":\"2:00\",\"value\":\"3.4\"}],\"timezone\":\"UTC\",\"basal\":[{\"time\":\"00:00\",\"value\":\"1\"}],\"target_low\":[{\"time\":\"00:00\",\"value\":\"4.5\"}]," +
            "\"target_high\":[{\"time\":\"00:00\",\"value\":\"7\"}],\"startDate\":\"1970-01-01T00:00:00.000Z\",\"units\":\"mmol\"}"
        invalidProfileJSON = "{\"carbratio\":[{\"time\":\"00:00\",\"value\":\"200\"}],\"carbs_hr\":\"20\",\"delay\":\"20\",\"sens\":[{\"time\":\"00:00\",\"value\":\"3\"}," +
            "{\"time\":\"2:00\",\"value\":\"3.4\"}],\"timezone\":\"UTC\",\"basal\":[{\"time\":\"00:00\",\"value\":\"1\"}],\"target_low\":[{\"time\":\"00:00\",\"value\":\"4.5\"}]," +
            "\"target_high\":[{\"time\":\"00:00\",\"value\":\"7\"}],\"startDate\":\"1970-01-01T00:00:00.000Z\",\"units\":\"mmol\"}"

        dateUtil = spy(DateUtilImpl(context))
        decimalFormatter = DecimalFormatterImpl(rh)
        profileUtil = ProfileUtilImpl(preferences, decimalFormatter, rh)
        testPumpPlugin = TestPumpPlugin(rh)
        hardLimits = HardLimitsMock(preferences, rh)
        whenever(context.applicationContext).thenReturn(context)
        whenever(context.theme).thenReturn(theme)
        whenever(context.obtainStyledAttributes(anyOrNull(), any(), any(), any())).thenReturn(typedArray)
        whenever(dateUtil.now()).thenReturn(now)
        whenever(activePlugin.activePump).thenReturn(testPumpPlugin)
        // And the driver itself, as in the app. Code that works in pump units asks it (Pump.bolusStepSize).
        whenever(activePlugin.activePumpInternal).thenReturn(testPumpPlugin)
        // Synchronous mirror of the running profile's insulin. Non-null by default so the many non-suspend
        // readers (concentration conversions) behave as if a profile is running; stub it to a StateFlow of
        // null in a test that needs the "nothing in force" path.
        whenever(profileFunction.runningICfg).thenReturn(MutableStateFlow(someICfg))
        whenever(preferences.get(StringKey.GeneralUnits)).thenReturn(GlucoseUnit.MGDL.asText)
        whenever(preferences.observe(any<BooleanNonPreferenceKey>())).thenReturn(MutableStateFlow(false))
        whenever(preferences.observe(any<StringNonPreferenceKey>())).thenReturn(MutableStateFlow(""))
        whenever(preferences.observe(any<DoubleNonPreferenceKey>())).thenReturn(MutableStateFlow(0.0))
        whenever(preferences.observe(any<UnitDoublePreferenceKey>())).thenReturn(MutableStateFlow(0.0))
        whenever(preferences.observe(any<IntNonPreferenceKey>())).thenReturn(MutableStateFlow(0))
        whenever(preferences.observe(any<LongNonPreferenceKey>())).thenReturn(MutableStateFlow(0L))
        whenever(profileRepository.profiles).thenReturn(MutableStateFlow(emptyList()))
        whenever(profileRepository.revision).thenReturn(MutableStateFlow(0L))
        whenever(profileRepository.profile).thenReturn(MutableStateFlow(getValidProfileStore()))
        deltaCalculator = DeltaCalculator(aapsLogger)
        apsResultProvider = { DetermineBasalResult(aapsLogger, fabricPrivacy, constraintsChecker, preferences, activePlugin, processedTbrEbData, profileFunction, rh, decimalFormatter, dateUtil, { apsResultProvider() }, ch, apsResultPersistenceLayer) }
        runBlocking {
            whenever(apsResultPersistenceLayer.getRunningModeActiveAt(any())).thenReturn(RM(timestamp = 0, mode = RM.Mode.CLOSED_LOOP, duration = 0))
        }
        validProfile = ProfileSealed.Pure(pureProfileFromJson(validProfileJSON, dateUtil)!!, activePlugin)
        effectiveProfileSwitch = EPS(
            timestamp = dateUtil.now(),
            basalBlocks = validProfile.basalBlocks,
            isfBlocks = validProfile.isfBlocks,
            icBlocks = validProfile.icBlocks,
            targetBlocks = validProfile.targetBlocks,
            glucoseUnit = GlucoseUnit.MMOL,
            originalProfileName = "",
            originalCustomizedName = "",
            originalTimeshift = 0,
            originalPercentage = 100,
            iCfg = someICfg
        )
        effectiveProfile = ProfileSealed.EPS(effectiveProfileSwitch, activePlugin)
        profileSwitch = PS(
            timestamp = dateUtil.now(),
            basalBlocks = validProfile.basalBlocks,
            isfBlocks = validProfile.isfBlocks,
            icBlocks = validProfile.icBlocks,
            targetBlocks = validProfile.targetBlocks,
            glucoseUnit = GlucoseUnit.MMOL,
            profileName = "",
            timeshift = 0,
            percentage = 100,
            duration = 0,
            iCfg = ICfg("", 0, 0)
        )

        // Every host test runs as the Android shell unless it says otherwise. Without this an
        // unstubbed enum comes back null from Mockito and anything reading it - the preference
        // platform filter, for one - fails on a non-null type rather than on its own logic.
        whenever(config.platform).thenReturn(AppPlatform.Android)
        // Same reason, one type along: `appName` is a non-null TextRef, and `CommandExecutor` passes it
        // straight into `rh.gs(...)`. The mocked resolver tolerated the null because a mock does not
        // enforce parameter nullability; a real one throws on the way in. Stubbed here rather than in the
        // one test that noticed, because every test that reaches that line has the same hole.
        whenever(config.appName).thenReturn(TextRef.Literal("AAPS"))

        whenever(rh.gs(R.string.ok)).thenReturn("OK")
        whenever(rh.gs(R.string.error)).thenReturn("Error")
        whenever(rh.gs(R.string.mgdl)).thenReturn("mg/dl")
        whenever(rh.gs(R.string.mmol)).thenReturn("mmol/l")

        // Default ConcentrationHelper stubs so BolusProgressData.updateProgress() doesn't NPE
        // when pump tests trigger progress updates with a mocked ch.
        whenever(ch.bolusProgressString(any<PumpInsulin>(), any<Boolean>())).thenReturn("")
        whenever(ch.bolusProgressString(any<PumpInsulin>(), any<Double>(), any<Boolean>())).thenReturn("")
        whenever(ch.fromPump(any<PumpInsulin>(), any<Boolean>())).thenAnswer { it.getArgument<PumpInsulin>(0).cU }
        whenever(ch.fromPump(any<PumpRate>())).thenAnswer { it.getArgument<PumpRate>(0).cU }
        // Default U100 (concentration 1.0): IU<->cU conversions are identity so constraint/pump tests keep their
        // real-value expectations. ConstraintsChecker folds pump cU caps via toPump/fromPump.
        whenever(ch.concentration).thenReturn(1.0)
        whenever(ch.toPump(any<Double>())).thenAnswer { PumpInsulin(it.getArgument<Double>(0)) }
        whenever(ch.toPumpRate(any<Double>())).thenAnswer { PumpRate(it.getArgument<Double>(0)) }
        // Deliverable IU step: delegate to the active pump's configured bolusStep (U100 identity; tests that
        // need a specific step set testPumpPlugin.pumpDescription.bolusStep). The real one asks the active pump.
        whenever(ch.bolusStep(any<Double>())).thenAnswer { activePlugin.activePump.pumpDescription.bolusStep }

        // The TextRef counterpart of the gs(anyInt(), ...) table below. One helper covers both
        // argument shapes and routes them back to these same id stubs.
        stubTextRefResolution(rh)

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<Int?>(1)
            String.format(rh.gs(string), arg1)
        }.whenever(rh).gs(anyInt(), anyInt())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<Double?>(1)
            String.format(rh.gs(string), arg1)
        }.whenever(rh).gs(anyInt(), anyDouble())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<String?>(1)
            String.format(rh.gs(string), arg1)
        }.whenever(rh).gs(anyInt(), anyString())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<String?>(1)
            val arg2 = invocation.getArgument<String?>(2)
            String.format(rh.gs(string), arg1, arg2)
        }.whenever(rh).gs(anyInt(), anyString(), anyString())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<String?>(1)
            val arg2 = invocation.getArgument<Int?>(2)
            String.format(rh.gs(string), arg1, arg2)
        }.whenever(rh).gs(anyInt(), anyString(), anyInt())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<Double?>(1)
            val arg2 = invocation.getArgument<String?>(2)

            // Use the safe call operator to handle potential null
            @Suppress("USELESS_ELVIS")
            val formattedString = rh.gs(string) ?: ""

            // Use a default value or handle null appropriately
            String.format(formattedString, arg1, arg2)
        }.whenever(rh).gs(anyInt(), anyDouble(), anyString())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<Double?>(1)
            val arg2 = invocation.getArgument<Int?>(2)
            String.format(rh.gs(string), arg1, arg2)
        }.whenever(rh).gs(anyInt(), anyDouble(), anyInt())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<Int?>(1)
            val arg2 = invocation.getArgument<Int?>(2)
            String.format(rh.gs(string), arg1, arg2)
        }.whenever(rh).gs(anyInt(), anyInt(), anyInt())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<Int?>(1)
            val arg2 = invocation.getArgument<String?>(2)
            String.format(rh.gs(string), arg1, arg2)
        }.whenever(rh).gs(anyInt(), anyInt(), anyString())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<Int?>(1)
            val arg2 = invocation.getArgument<Int?>(2)
            val arg3 = invocation.getArgument<String?>(3)
            String.format(rh.gs(string), arg1, arg2, arg3)
        }.whenever(rh).gs(anyInt(), anyInt(), anyInt(), anyString())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<Int?>(1)
            val arg2 = invocation.getArgument<String?>(2)
            val arg3 = invocation.getArgument<String?>(3)
            String.format(rh.gs(string), arg1, arg2, arg3)
        }.whenever(rh).gs(anyInt(), anyInt(), anyString(), anyString())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<Double?>(1)
            val arg2 = invocation.getArgument<Int?>(2)
            val arg3 = invocation.getArgument<String?>(3)
            String.format(rh.gs(string), arg1, arg2, arg3)
        }.whenever(rh).gs(anyInt(), anyDouble(), anyInt(), anyString())

        doAnswer { invocation: InvocationOnMock ->
            val string = invocation.getArgument<Int>(0)
            val arg1 = invocation.getArgument<String?>(1)
            val arg2 = invocation.getArgument<Int?>(2)
            val arg3 = invocation.getArgument<String?>(3)
            String.format(rh.gs(string), arg1, arg2, arg3)
        }.whenever(rh).gs(anyInt(), anyString(), anyInt(), anyString())
        pumpEnactResultProvider = { PumpEnactResultObject(baseText) }
        profileStoreProvider = { ProfileStoreObject(aapsLogger, activePlugin, baseText, hardLimits, dateUtil) }
        glucoseStatusCalculatorSMB = GlucoseStatusCalculatorSMB(aapsLogger, iobCobCalculator, dateUtil, decimalFormatter, DeltaCalculator(aapsLogger))

        whenever(ch.bolusProgressString(any<PumpInsulin>(), any<Boolean>())).thenReturn("AnyString")
        whenever(ch.fromPump(any<PumpRate>())).thenAnswer { invocation ->
            (invocation.arguments[0] as PumpRate).cU
        }
        whenever(ch.fromPump(any<PumpInsulin>(), any<Boolean>())).thenAnswer { invocation ->
            (invocation.arguments[0] as PumpInsulin).cU
        }
    }

    fun getValidProfileStore(): ProfileStore {
        val json = JSONObject()
        val store = JSONObject()
        store.put(TESTPROFILENAME, JSONObject(validProfileJSON))
        json.put("defaultProfile", TESTPROFILENAME)
        json.put("store", store)
        return ProfileStoreObject(aapsLogger, activePlugin, baseText, hardLimits, dateUtil).with(Json.parseToJsonElement(json.toString()).jsonObject)
    }

    fun getInvalidProfileStore1(): ProfileStore {
        val json = JSONObject()
        val store = JSONObject()
        store.put(TESTPROFILENAME, JSONObject(invalidProfileJSON))
        json.put("defaultProfile", TESTPROFILENAME)
        json.put("store", store)
        return ProfileStoreObject(aapsLogger, activePlugin, baseText, hardLimits, dateUtil).with(Json.parseToJsonElement(json.toString()).jsonObject)
    }

    fun getInvalidProfileStore2(): ProfileStore {
        val json = JSONObject()
        val store = JSONObject()
        store.put(TESTPROFILENAME, JSONObject(validProfileJSON))
        store.put("invalid", JSONObject(invalidProfileJSON))
        json.put("defaultProfile", TESTPROFILENAME + "invalid")
        json.put("store", store)
        return ProfileStoreObject(aapsLogger, activePlugin, baseText, hardLimits, dateUtil).with(Json.parseToJsonElement(json.toString()).jsonObject)
    }
}
