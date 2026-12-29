package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.data.model.BCR
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.alerts.NightscoutAnnouncements
import app.aaps.core.interfaces.insulin.InsulinType
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.sync.DataSyncSelector
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.nssdk.localmodel.entry.Direction
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.entry.NSMbgV3
import app.aaps.core.nssdk.localmodel.entry.NSSgvV3
import app.aaps.core.nssdk.localmodel.entry.NsUnits
import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.localmodel.treatment.EventType
import app.aaps.core.nssdk.localmodel.treatment.NSBolus
import app.aaps.core.nssdk.localmodel.treatment.NSCarbs
import app.aaps.core.nssdk.localmodel.treatment.NSEffectiveProfileSwitch
import app.aaps.core.nssdk.localmodel.treatment.NSExtendedBolus
import app.aaps.core.nssdk.localmodel.treatment.NSICfg
import app.aaps.core.nssdk.localmodel.treatment.NSOfflineEvent
import app.aaps.core.nssdk.localmodel.treatment.NSProfileSwitch
import app.aaps.core.nssdk.localmodel.treatment.NSTemporaryBasal
import app.aaps.core.nssdk.localmodel.treatment.NSTemporaryTarget
import app.aaps.core.nssdk.localmodel.treatment.NSTherapyEvent
import app.aaps.core.nssdk.localmodel.treatment.NSTreatment
import app.aaps.core.nssdk.mapper.toNSTreatment
import app.aaps.plugins.sync.nsclientV3.extensions.toNSBolusWizard
import app.aaps.plugins.sync.nsclientV3.extensions.toNSTherapyEvent
import app.aaps.shared.tests.TestBaseWithProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

class NsIncomingDataProcessorTest : TestBaseWithProfile() {

    private companion object {

        /** The subject (token name) this master writes with, and one of an earlier phone. */
        const val MASTER = "aaps-master"
        const val OLD_MASTER = "old-phone"
    }

    private lateinit var processor: NsIncomingDataProcessor
    private lateinit var fullSyncSources: FullSyncSources

    // Mock all dependencies
    @Mock lateinit var nsClientSource: NSClientSource
    @Mock lateinit var storeDataForDb: StoreDataForDb
    @Mock lateinit var nsClientRepository: NSClientRepository
    @Mock lateinit var nsClient: NsClient
    @Mock lateinit var dataSyncSelector: DataSyncSelector
    @Mock lateinit var nightscoutAnnouncements: NightscoutAnnouncements
    private val nsiCfg = NSICfg(insulinLabel = "Fake", insulinEndTime = 9 * 3600 * 1000, insulinPeakTime = 60 * 60 * 1000, concentration = 1.0)

    @BeforeEach
    fun setUp() {
        // Default: a client, which takes every treatment from Nightscout. The master tests switch it off.
        whenever(config.AAPSCLIENT).thenReturn(true)
        // Default NSClient to be enabled
        whenever(nsClientSource.isEnabled()).thenReturn(true)
        whenever(nsClient.dataSyncSelector).thenReturn(dataSyncSelector)

        fullSyncSources = FullSyncSources(aapsLogger, config, nsClientRepository)
        processor = NsIncomingDataProcessor(
            aapsLogger = aapsLogger,
            nsClientSource = nsClientSource,
            preferences = preferences,
            dateUtil = dateUtil,
            nsClient = nsClient,
            profileFunction = profileFunction,
            profileRepository = profileRepository,
            storeDataForDb = storeDataForDb,
            config = config,
            profileStoreProvider = { profileStoreProvider() },
            nightscoutAnnouncements = { nightscoutAnnouncements },
            nsClientRepository = nsClientRepository,
            rh = baseText,
            fullSyncSources = fullSyncSources
        )
    }

    /** A Full sync on a master, with [subjects] as the masters Nightscout knows. The fake answers like Nightscout. */
    private fun fullSyncOnMasterWith(vararg subjects: String) = runBlocking {
        whenever(config.AAPSCLIENT).thenReturn(false)
        val client = mock<NSAndroidClient>()
        whenever(client.findPumpRecordSubject(any())).thenAnswer { call -> subjects.firstOrNull { it !in call.getArgument<List<String>>(0) } }
        fullSyncSources.load(client)
    }

    @Test
    fun `processSgvs with V3 valid data stores glucose values`() {
        val sgvTime = now - T.mins(2).msecs()
        val sgvList = listOf(
            NSSgvV3(
                device = "share2",
                date = sgvTime,
                identifier = "abcdef",
                utcOffset = null,
                isValid = true,
                units = NsUnits.MG_DL,
                sgv = 130.0,
                direction = Direction.FORTY_FIVE_UP,
                noise = 1.0,
                filtered = 132.0,
                unfiltered = 131.0
            )
        )

        val result = processor.processSgvs(sgvList, doFullSync = false)
        assertTrue(result)
        verify(storeDataForDb).addToGlucoseValues(argThat {
            size == 1 &&
                get(0).value == 130.0 &&
                get(0).timestamp == sgvTime &&
                get(0).trendArrow == TrendArrow.FORTY_FIVE_UP
        })
    }

    /**
     * The first-load cursor moves only when the caller asks for it.
     *
     * The REST load pages forward through history and must move it, so the next page starts after
     * this one. A live websocket record must not: it carries the time of "now", so during a first
     * load it would make the next page start at now and the history behind it would never be read.
     */
    @Test
    fun `processSgvs moves the first load cursor only when asked`() {
        val sgvTime = now - T.mins(2).msecs()
        val sgvList = listOf(sgvAt(sgvTime))

        processor.processSgvs(sgvList, doFullSync = false, advanceInitialLoadCursor = false)
        verify(nsClient, never()).updateLatestBgReceivedIfNewer(any())

        processor.processSgvs(sgvList, doFullSync = false, advanceInitialLoadCursor = true)
        verify(nsClient).updateLatestBgReceivedIfNewer(sgvTime)
    }

    /**
     * The REST load after the first one (entries/history) comes in the order Nightscout stored the records
     * (srvModified), not in reading time. A backfilled reading, or a change to an older one (a new value, a
     * removal), comes after a newer reading. Such readings were dropped, and the load cursor moved past them (#5664).
     */
    @Test
    fun `processSgvs keeps readings that are older than a reading before them`() {
        val newest = now - T.mins(1).msecs()
        val backfilled1 = now - T.mins(25).msecs()
        val backfilled2 = now - T.mins(20).msecs()

        val result = processor.processSgvs(listOf(sgvAt(newest), sgvAt(backfilled1), sgvAt(backfilled2)), doFullSync = false, advanceInitialLoadCursor = true)

        assertTrue(result)
        verify(storeDataForDb).addToGlucoseValues(argThat { map { it.timestamp } == listOf(newest, backfilled1, backfilled2) })
        // The newest time still moves the cursor, wherever it is in the list. Nightscout's own alarms, which this once
        // ended too, are gone: every phone has its own BG alarms.
        verify(nsClient).updateLatestBgReceivedIfNewer(newest)
    }

    @Test
    fun `processSgvs drops only the readings with a wrong time from a list`() {
        val good = now - T.mins(5).msecs()

        val result = processor.processSgvs(listOf(sgvAt(now + T.mins(5).msecs()), sgvAt(0), sgvAt(good)), doFullSync = false, advanceInitialLoadCursor = true)

        assertTrue(result)
        verify(storeDataForDb).addToGlucoseValues(argThat { map { it.timestamp } == listOf(good) })
        verify(nsClient).updateLatestBgReceivedIfNewer(good)
    }

    @Test
    fun `processTreatments moves the first load cursor only when asked`() {
        val carbTime = now - T.mins(10).msecs()
        val treatments = listOf<NSTreatment>(carbsAt(carbTime))

        processor.processTreatments(treatments, doFullSync = false, advanceInitialLoadCursor = false)
        verify(nsClient, never()).updateLatestTreatmentReceivedIfNewer(any())

        processor.processTreatments(treatments, doFullSync = false, advanceInitialLoadCursor = true)
        verify(nsClient).updateLatestTreatmentReceivedIfNewer(carbTime)
    }

    private fun sgvAt(time: Long, subject: String? = MASTER) = NSSgvV3(
        subject = subject,
        device = "share2",
        date = time,
        identifier = "cursor_sgv",
        utcOffset = null,
        isValid = true,
        units = NsUnits.MG_DL,
        sgv = 130.0,
        direction = Direction.FORTY_FIVE_UP,
        noise = 1.0,
        filtered = 132.0,
        unfiltered = 131.0
    )

    private fun carbsAt(time: Long) = NSCarbs(
        identifier = "cursor_carb",
        date = time,
        carbs = 20.0,
        duration = 0,
        utcOffset = null,
        isValid = true,
        eventType = EventType.CARBS_CORRECTION,
        notes = null,
        pumpId = null,
        endId = null,
        pumpType = null,
        pumpSerial = null
    )

    // BG from Nightscout, new readings and removed ones alike, is taken when Nightscout is the BG source or in a full sync.
    @Test
    fun `acceptsGlucose when Nightscout is the BG source`() {
        assertTrue(processor.acceptsGlucose(doFullSync = false))
    }

    /** A master with another BG source takes BG from Nightscout only in a full sync. */
    @Test
    fun `acceptsGlucose during a full sync only otherwise`() {
        whenever(config.AAPSCLIENT).thenReturn(false)
        whenever(nsClientSource.isEnabled()).thenReturn(false)
        assertFalse(processor.acceptsGlucose(doFullSync = false))
        assertTrue(processor.acceptsGlucose(doFullSync = true))
    }

    /** A master with another BG source and no full sync: a reading from Nightscout is not stored. */
    @Test
    fun `processSgvs returns false when NSClient is disabled and not full sync`() {
        whenever(config.AAPSCLIENT).thenReturn(false)
        whenever(nsClientSource.isEnabled()).thenReturn(false)
        val sgvList = listOf(sgvAt(now - T.mins(2).msecs()))

        val result = processor.processSgvs(sgvList, doFullSync = false)
        assertFalse(result)
        verify(storeDataForDb, never()).addToGlucoseValues(any())
    }

    @Test
    fun `processSgvs ignores SGV with future timestamp`() {
        val futureTime = now + T.mins(5).msecs()
        val sgvList = listOf(
            NSSgvV3(
                device = "share2",
                date = futureTime,
                identifier = "abcdef",
                utcOffset = null,
                isValid = true,
                units = NsUnits.MG_DL,
                sgv = 140.0,
                direction = Direction.FORTY_FIVE_UP,
                noise = 1.0,
                filtered = 132.0,
                unfiltered = 131.0
            )
        )

        val result = processor.processSgvs(sgvList, doFullSync = false)
        assertFalse(result)
        verify(storeDataForDb, never()).addToGlucoseValues(any())
    }

    @Test
    fun `processTreatments with valid carb entry stores it`() {
        val carbTime = now - T.mins(10).msecs()
        val treatments = listOf<NSTreatment>(
            NSCarbs(
                identifier = "carb_id",
                date = carbTime,
                carbs = 20.0,
                duration = 0,
                utcOffset = null,
                isValid = true,
                eventType = EventType.CARBS_CORRECTION,
                notes = null,
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null
            )
        )

        val result = processor.processTreatments(treatments, doFullSync = false)
        assertTrue(result)
        verify(storeDataForDb).addToCarbs(argThat {
            amount == 20.0 && timestamp == carbTime
        })
    }

    @Test
    fun `processTreatments with valid bolus entry stores it`() {
        val bolusTime = now - T.mins(20).msecs()
        val treatments = listOf<NSTreatment>(
            NSBolus(
                identifier = "bolus_id",
                date = bolusTime,
                insulin = 2.5,
                utcOffset = null,
                isValid = true,
                eventType = EventType.CORRECTION_BOLUS,
                notes = "Manual bolus",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                type = NSBolus.BolusType.NORMAL,
                isBasalInsulin = false,
                iCfg = nsiCfg
            )
        )

        val result = processor.processTreatments(treatments, doFullSync = false)
        assertTrue(result)
        verify(storeDataForDb).addToBoluses(argThat {
            amount == 2.5 && timestamp == bolusTime
        })
    }

    // A record uploaded by an older AAPS or a non-AAPS client carries no iCfg, and BS.iCfg is non-null — so the
    // choice is guess or discard, and discarding loses the user's history on a restore. The running profile is
    // the best available answer.
    @Test
    fun `bolus arriving without an iCfg is stamped with the running profile's insulin`() {
        val treatments = listOf<NSTreatment>(bolusWithoutICfg())

        processor.processTreatments(treatments, doFullSync = false)

        verify(storeDataForDb).addToBoluses(argThat { iCfg == someICfg })
    }

    // The fresh-install full sync: nothing is in force yet because the very profile switches that would
    // establish it are arriving in this same batch. Falls back to the seeded default rather than dropping,
    // with its translated name: the enum name used to land on the record, and users saw "OREF_RAPID_ACTING".
    @Test
    fun `bolus arriving without an iCfg falls back to the seeded default when nothing is in force`() {
        whenever(profileFunction.runningICfg).thenReturn(MutableStateFlow(null))
        val treatments = listOf<NSTreatment>(bolusWithoutICfg())

        processor.processTreatments(treatments, doFullSync = false)

        verify(storeDataForDb).addToBoluses(argThat {
            iCfg == InsulinType.OREF_RAPID_ACTING.getICfg(baseText) && iCfg.insulinLabel != InsulinType.OREF_RAPID_ACTING.name
        })
    }

    /**
     * A profile switch from AAPS 3.x has no insulin, but its profile JSON carries the DIA it was dosed with. That
     * DIA wins over the running insulin's. The name follows the peak, because the running insulin's name
     * carries its own curve, and the concentration is 1.0, because 3.x is older than concentration (#5625).
     */
    @Test
    fun `an effective profile switch from 3x keeps its own DIA`() {
        whenever(profileFunction.runningICfg).thenReturn(MutableStateFlow(someICfg.deepClone().also { it.concentration = 2.0 }))

        processor.processTreatments(listOf<NSTreatment>(effectiveProfileSwitchFrom3x(dia = 5.0)), doFullSync = false)

        verify(storeDataForDb).addToEffectiveProfileSwitches(argThat {
            iCfg.insulinEndTime == 5L * 3600 * 1000 && iCfg.insulinPeakTime == someICfg.insulinPeakTime && iCfg.concentration == 1.0 &&
                iCfg.insulinLabel == baseText.gs(InsulinType.fromPeak(someICfg.insulinPeakTime).label)
        })
    }

    /** The case of #5625: nothing is in force yet. Rapid-Acting with its translated name, and still the record's own DIA. */
    @Test
    fun `a profile switch from 3x keeps its own DIA when nothing is in force`() {
        whenever(profileFunction.runningICfg).thenReturn(MutableStateFlow(null))

        processor.processTreatments(listOf<NSTreatment>(profileSwitchFrom3x(dia = 5.0)), doFullSync = false)

        verify(storeDataForDb).addToProfileSwitches(argThat {
            iCfg == ICfg(baseText.gs(InsulinType.OREF_RAPID_ACTING.label), 5L * 3600 * 1000, InsulinType.OREF_RAPID_ACTING.insulinPeakTime, 1.0)
        })
    }

    /**
     * A document exactly as AAPS 3.x left it in Nightscout, the shape of the 3.x samples in the SDK's `examples.json`:
     * no `iCfg`, and the profile JSON as a string with Java's escaped slashes and `"dia":5`. Read with the SDK's own
     * parser, as a page from Nightscout is, so the DIA has to come through the real format. Nothing is in force,
     * which is the start of an upgraded client (#5625).
     */
    @Test
    fun `an effective profile switch document from 3x keeps its own DIA`() {
        whenever(profileFunction.runningICfg).thenReturn(MutableStateFlow(null))
        val date = now - T.hours(1).msecs()
        val profileJson = """{\"units\":\"mg\\/dl\",\"dia\":5,\"timezone\":\"Europe\\/Prague\",""" +
            """\"sens\":[{\"time\":\"00:00\",\"timeAsSeconds\":0,\"value\":50}],\"carbratio\":[{\"time\":\"00:00\",\"timeAsSeconds\":0,\"value\":10}],""" +
            """\"basal\":[{\"time\":\"00:00\",\"timeAsSeconds\":0,\"value\":1}],\"target_low\":[{\"time\":\"00:00\",\"timeAsSeconds\":0,\"value\":100}],""" +
            """\"target_high\":[{\"time\":\"00:00\",\"timeAsSeconds\":0,\"value\":100}]}"""
        val document = """{"identifier":"eps-from-3x","eventType":"Note","date":$date,"utcOffset":60,"isValid":true,"app":"AAPS",""" +
            """"originalProfileName":"Adult","originalCustomizedName":"Adult","originalTimeshift":0,"originalPercentage":100,""" +
            """"originalDuration":0,"originalEnd":$date,"notes":"Adult","profileJson":"$profileJson"}"""

        val treatment = requireNotNull(document.toNSTreatment())
        assertTrue(treatment is NSEffectiveProfileSwitch)
        processor.processTreatments(listOf(treatment), doFullSync = false)

        verify(storeDataForDb).addToEffectiveProfileSwitches(argThat {
            iCfg == ICfg(baseText.gs(InsulinType.OREF_RAPID_ACTING.label), 5L * 3600 * 1000, InsulinType.OREF_RAPID_ACTING.insulinPeakTime, 1.0)
        })
    }

    /** A profile switch without an insulin and without a DIA in its JSON takes the running insulin as it is. */
    @Test
    fun `a profile switch without its own DIA takes the running insulin`() {
        processor.processTreatments(listOf<NSTreatment>(profileSwitchFrom3x(dia = null)), doFullSync = false)

        verify(storeDataForDb).addToProfileSwitches(argThat { iCfg == someICfg })
    }

    /** The profile JSON as AAPS 3.x uploaded it: the DIA belonged to the profile then. */
    private fun profileJsonFrom3x(dia: Double?): String =
        JsonObject(effectiveProfile.toPureNsJson(dateUtil) + listOfNotNull(dia?.let { "dia" to JsonPrimitive(it) })).toString()

    private fun effectiveProfileSwitchFrom3x(dia: Double?) = NSEffectiveProfileSwitch(
        identifier = "eps_from_3x", date = now - T.hours(1).msecs(), isValid = true, eventType = EventType.NOTE,
        originalProfileName = "Adult", originalCustomizedName = "Adult", originalDuration = 0, originalTimeshift = 0,
        originalEnd = 0, originalPercentage = 100, utcOffset = null, notes = null, pumpId = null, endId = null,
        pumpType = null, pumpSerial = null, profileJson = profileJsonFrom3x(dia), iCfg = null
    )

    private fun profileSwitchFrom3x(dia: Double?) = NSProfileSwitch(
        identifier = "ps_from_3x", date = now - T.hours(1).msecs(), isValid = true, eventType = EventType.PROFILE_SWITCH,
        utcOffset = null, pumpId = null, endId = null, pumpType = null, pumpSerial = null, profileJson = profileJsonFrom3x(dia),
        profile = "Adult", originalProfileName = "Adult", timeShift = 0, percentage = 100, duration = 0, originalDuration = 0, iCfg = null
    )

    private fun bolusWithoutICfg() = NSBolus(
        subject = MASTER,
        identifier = "legacy_bolus", date = now - T.mins(20).msecs(), insulin = 2.5, utcOffset = null, isValid = true,
        eventType = EventType.CORRECTION_BOLUS, notes = null, pumpId = null, endId = null, pumpType = null,
        pumpSerial = null, type = NSBolus.BolusType.NORMAL, isBasalInsulin = false, iCfg = null
    )

    // A bolus wizard result follows the same rule as every other treatment: a client takes it, a master only in a
    // full sync.
    @Test
    fun `processTreatments on a client stores a bolus wizard result`() {
        processor.processTreatments(listOf(bolusWizard()), doFullSync = false)
        verify(storeDataForDb).addToBolusCalculatorResults(any())
    }

    @Test
    fun `processTreatments on a master ignores a bolus wizard result outside a full sync`() {
        whenever(config.AAPSCLIENT).thenReturn(false)
        processor.processTreatments(listOf(bolusWizard()), doFullSync = false)
        verify(storeDataForDb, never()).addToBolusCalculatorResults(any())
    }

    @Test
    fun `processTreatments on a master takes a bolus wizard result in a full sync`() {
        fullSyncOnMasterWith(MASTER)
        processor.processTreatments(listOf(bolusWizard()), doFullSync = true)
        verify(storeDataForDb).addToBolusCalculatorResults(any())
    }

    /** A bolus and a therapy event: a client takes them, a master only in a full sync. */
    @Test
    fun `processTreatments takes a bolus and a therapy event on a client and on a master only in a full sync`() {
        val treatments = listOf(bolusWithoutICfg(), noteTherapyEvent())

        fullSyncOnMasterWith(MASTER)
        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToBoluses(any())
        verify(storeDataForDb, never()).addToTherapyEvents(any())

        processor.processTreatments(treatments, doFullSync = true)
        verify(storeDataForDb, times(1)).addToBoluses(any())
        verify(storeDataForDb, times(1)).addToTherapyEvents(any())

        whenever(config.AAPSCLIENT).thenReturn(true)
        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, times(2)).addToBoluses(any())
        verify(storeDataForDb, times(2)).addToTherapyEvents(any())
    }

    private fun noteTherapyEvent(): NSTreatment =
        TE(timestamp = now - T.mins(5).msecs(), type = TE.Type.NOTE, note = "Note", glucoseUnit = GlucoseUnit.MGDL).toNSTherapyEvent().copy(subject = MASTER)

    /** Calibrations are for a client that re-fits the master's curve. A master takes them only in a full sync. */
    @Test
    fun `processCalibrations on a client stores them`() {
        val result = processor.processCalibrations(listOf(calibrationAt(now - T.mins(5).msecs())), doFullSync = false)

        assertTrue(result)
        verify(storeDataForDb).addToCalibrationEntries(argThat { size == 1 && get(0).fingerstickMgdl == 120.0 })
    }

    @Test
    fun `processCalibrations on a master only in a full sync`() {
        fullSyncOnMasterWith(MASTER)
        val calibrations = listOf(calibrationAt(now - T.mins(5).msecs()))

        assertFalse(processor.processCalibrations(calibrations, doFullSync = false))
        verify(storeDataForDb, never()).addToCalibrationEntries(any())

        assertTrue(processor.processCalibrations(calibrations, doFullSync = true))
        verify(storeDataForDb).addToCalibrationEntries(any())
    }

    private fun calibrationAt(time: Long, subject: String? = MASTER) = NSMbgV3(
        subject = subject,
        date = time, identifier = "calibration_id", utcOffset = null, isValid = true, mbg = 120.0, sensorMgdlAtPairing = 110.0, units = NsUnits.MG_DL
    )

    private fun bolusWizard(): NSTreatment = BCR(
        timestamp = now - T.mins(5).msecs(), isValid = true, targetBGLow = 110.0, targetBGHigh = 120.0, isf = 30.0, ic = 2.0,
        bolusIOB = 1.1, wasBolusIOBUsed = true, basalIOB = 1.2, wasBasalIOBUsed = true, glucoseValue = 150.0, wasGlucoseUsed = true,
        glucoseDifference = 30.0, glucoseInsulin = 1.3, glucoseTrend = 15.0, wasTrendUsed = true, trendInsulin = 1.4, cob = 24.0,
        wasCOBUsed = true, cobInsulin = 1.5, carbs = 36.0, wereCarbsUsed = true, carbsInsulin = 1.6, otherCorrection = 1.7,
        wasSuperbolusUsed = false, superbolusInsulin = 0.0, wasTempTargetUsed = false, totalInsulin = 9.1, percentageCorrection = 100,
        profileName = "Test", note = ""
    ).toNSBolusWizard().copy(subject = MASTER)

    @Test
    fun `processTreatments on a master ignores carbs outside a full sync and takes them in one`() {
        fullSyncOnMasterWith(MASTER)
        val treatments = listOf<NSTreatment>(
            NSCarbs(
                identifier = "carb_id",
                date = now,
                carbs = 20.0,
                duration = 0,
                utcOffset = null,
                isValid = true,
                eventType = EventType.CARBS_CORRECTION,
                notes = null,
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                subject = MASTER
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToCarbs(any())

        processor.processTreatments(treatments, doFullSync = true)
        verify(storeDataForDb).addToCarbs(any())
    }

    /** A full sync is how a new main phone gets the profiles. */
    @Test
    fun `processProfile on a master loads a newer remote profile in a full sync`() = runTest {
        fullSyncOnMasterWith(MASTER)
        val localProfileTime = now - T.days(1).msecs()
        val profileJson = JsonObject(mapOf("subject" to JsonPrimitive(MASTER)))
        whenever(preferences.get(LongNonKey.LocalProfileLastChange)).thenReturn(localProfileTime)

        processor.processProfile(profileJson, doFullSync = true)
        verifyBlocking(profileRepository) { loadFromNs(any()) }
    }

    @Test
    fun `processProfile on a master does not load outside a full sync`() = runTest {
        whenever(config.AAPSCLIENT).thenReturn(false)
        val localProfileTime = now - T.days(1).msecs()
        val profileJson = JsonObject(emptyMap())
        whenever(preferences.get(LongNonKey.LocalProfileLastChange)).thenReturn(localProfileTime)

        processor.processProfile(profileJson, doFullSync = false)
        verifyBlocking(profileRepository, never()) { loadFromNs(any()) }
    }

    @Test
    fun `an unpaired client takes the profile store from Nightscout`() = runTest {
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(nsClient.masterOrPairedClientFlow).thenReturn(MutableStateFlow(false))
        whenever(preferences.get(LongNonKey.LocalProfileLastChange)).thenReturn(now - T.days(1).msecs())

        processor.processProfile(JsonObject(emptyMap()), doFullSync = false)

        // It has no master to receive profiles from, and it still needs them to display and calculate.
        verifyBlocking(profileRepository) { loadFromNs(any()) }
    }

    @Test
    fun `a paired client ignores the profile store from Nightscout`() = runTest {
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(nsClient.masterOrPairedClientFlow).thenReturn(MutableStateFlow(true))
        whenever(preferences.get(LongNonKey.LocalProfileLastChange)).thenReturn(now - T.days(1).msecs())

        processor.processProfile(JsonObject(emptyMap()), doFullSync = false)
        // Also not in a full sync: that is a master's way to get profiles, not a paired client's.
        processor.processProfile(JsonObject(emptyMap()), doFullSync = true)

        // Profiles arrive from the master over the sync channel; taking the Nightscout copy as well
        // would give one list two writers, fighting through LocalProfileLastChange.
        verifyBlocking(profileRepository, never()) { loadFromNs(any()) }
    }

    // ---- A Full sync on a master takes only what an AAPS master wrote ----

    private fun carbsBy(subject: String?, id: String) = NSCarbs(
        identifier = id, date = now - T.mins(10).msecs(), carbs = 20.0, duration = 0, utcOffset = null, isValid = true,
        eventType = EventType.CARBS_CORRECTION, notes = null, pumpId = null, endId = null, pumpType = null, pumpSerial = null,
        subject = subject
    )

    /** Carbs typed on the website or written by another app are not the master's history. */
    @Test
    fun `a full sync on a master leaves out treatments of other writers and those without a writer`() {
        fullSyncOnMasterWith(MASTER, OLD_MASTER)

        processor.processTreatments(listOf(carbsBy("website", "a"), carbsBy(null, "b"), carbsBy(MASTER, "c"), carbsBy(OLD_MASTER, "d")), doFullSync = true)

        verify(storeDataForDb, times(2)).addToCarbs(any())
        verify(storeDataForDb).addToCarbs(argThat { ids.nightscoutId == "c" })
        verify(storeDataForDb).addToCarbs(argThat { ids.nightscoutId == "d" })
    }

    /** Before the masters are known nothing is taken: the loads look for them first. */
    @Test
    fun `a full sync on a master takes nothing before the masters are known`() {
        whenever(config.AAPSCLIENT).thenReturn(false)

        processor.processTreatments(listOf(carbsBy(MASTER, "c")), doFullSync = true)

        verify(storeDataForDb, never()).addToCarbs(any())
    }

    /** A page of other readings only is still a page: the load goes on to the next one. */
    @Test
    fun `a full sync on a master takes only the readings of a master and still pages on`() {
        fullSyncOnMasterWith(MASTER)
        whenever(nsClientSource.isEnabled()).thenReturn(false)

        assertTrue(processor.processSgvs(listOf(sgvAt(now - T.mins(10).msecs()), sgvAt(now - T.mins(5).msecs(), subject = "xdrip")), doFullSync = true))
        verify(storeDataForDb).addToGlucoseValues(argThat { size == 1 })

        assertTrue(processor.processSgvs(listOf(sgvAt(now - T.mins(20).msecs(), subject = "xdrip"), sgvAt(now - T.mins(25).msecs(), subject = null)), doFullSync = true))
        verify(storeDataForDb, times(1)).addToGlucoseValues(any())
    }

    /** Nightscout as the BG source takes every reading, in a Full sync too: that is what the source is for. */
    @Test
    fun `with Nightscout as the BG source a full sync takes every reading`() {
        fullSyncOnMasterWith(MASTER)
        whenever(nsClientSource.isEnabled()).thenReturn(true)

        processor.processSgvs(listOf(sgvAt(now - T.mins(5).msecs(), subject = "xdrip")), doFullSync = true)

        verify(storeDataForDb).addToGlucoseValues(argThat { size == 1 })
    }

    @Test
    fun `a full sync on a master leaves out calibrations of other writers`() {
        fullSyncOnMasterWith(MASTER)

        assertFalse(processor.processCalibrations(listOf(calibrationAt(now - T.mins(5).msecs(), subject = "xdrip")), doFullSync = true))
        verify(storeDataForDb, never()).addToCalibrationEntries(any())
    }

    /** A profile saved on the website (API v1, no writer) or by another app is not loaded into the master. */
    @Test
    fun `a full sync on a master does not load a profile another writer saved`() = runTest {
        fullSyncOnMasterWith(MASTER)
        whenever(preferences.get(LongNonKey.LocalProfileLastChange)).thenReturn(now - T.days(1).msecs())

        processor.processProfile(JsonObject(mapOf("subject" to JsonPrimitive("website"))), doFullSync = true)
        processor.processProfile(JsonObject(emptyMap()), doFullSync = true)

        verifyBlocking(profileRepository, never()) { loadFromNs(any()) }
    }

    /** A client takes everything, in a Full sync too, whoever wrote it. */
    @Test
    fun `a client takes treatments of every writer`() {
        processor.processTreatments(listOf(carbsBy("website", "a"), carbsBy(null, "b")), doFullSync = true)

        verify(storeDataForDb, times(2)).addToCarbs(any())
    }

    @Test
    fun `processTreatments with valid temp target stores it`() {
        val ttTime = now - T.mins(30).msecs()
        val treatments = listOf<NSTreatment>(
            NSTemporaryTarget(
                identifier = "tt_id",
                date = ttTime,
                isValid = true,
                eventType = EventType.TEMPORARY_TARGET,
                notes = "Exercise TT",
                targetTop = 140.0,
                targetBottom = 140.0,
                duration = 3600 * 1000, // minutes
                utcOffset = null,
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                units = NsUnits.MG_DL,
                reason = NSTemporaryTarget.Reason.ACTIVITY
            )
        )

        val result = processor.processTreatments(treatments, doFullSync = false)
        assertTrue(result)
        verify(storeDataForDb).addToTemporaryTargets(argThat {
            highTarget == 140.0 &&
                lowTarget == 140.0 &&
                timestamp == ttTime &&
                duration == 3600 * 1000L
        })
    }

    @Test
    fun `processTreatments with invalid temp target is ignored`() {
        val ttTime = now - T.mins(30).msecs()
        val treatments = listOf<NSTreatment>(
            NSTemporaryTarget(
                identifier = "tt_id",
                date = ttTime,
                isValid = true,
                eventType = EventType.TEMPORARY_TARGET,
                notes = "Exercise TT",
                targetTop = 0.0,
                targetBottom = 140.0,
                duration = 3600 * 1000, // minutes
                utcOffset = null,
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                units = NsUnits.MG_DL,
                reason = NSTemporaryTarget.Reason.ACTIVITY
            )
        )

        val result = processor.processTreatments(treatments, doFullSync = false)
        assertTrue(result)
        verify(storeDataForDb, never()).addToTemporaryTargets(any())
    }

    @Test
    fun `processTreatments on a master ignores temp target outside a full sync and takes it in one`() {
        fullSyncOnMasterWith(MASTER)
        val ttTime = now - T.mins(30).msecs()
        val treatments = listOf<NSTreatment>(
            NSTemporaryTarget(
                identifier = "tt_id",
                subject = MASTER,
                date = ttTime,
                isValid = true,
                eventType = EventType.TEMPORARY_TARGET,
                targetTop = 150.0,
                targetBottom = 150.0,
                duration = 30,
                utcOffset = null,
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                notes = null,
                units = NsUnits.MG_DL,
                reason = NSTemporaryTarget.Reason.ACTIVITY
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToTemporaryTargets(any())

        processor.processTreatments(treatments, doFullSync = true)
        verify(storeDataForDb).addToTemporaryTargets(any())
    }

    @Test
    fun `processTreatments with valid temp basal stores it`() {
        val basalTime = now - T.mins(45).msecs()
        val treatments = listOf<NSTreatment>(
            NSTemporaryBasal(
                identifier = "basal_id",
                date = basalTime,
                isValid = true,
                eventType = EventType.TEMPORARY_BASAL,
                notes = "Activity basal",
                duration = 30 * 60000,
                absolute = 0.5,
                percent = 0.0,
                rate = 0.5,
                utcOffset = null,
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                isAbsolute = true,
                type = NSTemporaryBasal.Type.NORMAL
            )
        )

        val result = processor.processTreatments(treatments, doFullSync = false)
        assertTrue(result)
        verify(storeDataForDb).addToTemporaryBasals(argThat {
            rate == 0.5 && timestamp == basalTime && duration == 30 * 60000L
        })
    }

    @Test
    fun `processTreatments with zero temp basal stores it`() {
        val basalTime = now - T.mins(40).msecs()
        val treatments = listOf<NSTreatment>(
            NSTemporaryBasal(
                identifier = "basal_id_zero",
                date = basalTime,
                isValid = true,
                eventType = EventType.TEMPORARY_BASAL,
                notes = "Suspend",
                duration = 30 * 60000,
                absolute = 0.0,
                percent = -100.0, // Zero basal
                rate = 0.0,
                utcOffset = null,
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                isAbsolute = false,
                type = NSTemporaryBasal.Type.NORMAL
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb).addToTemporaryBasals(argThat {
            !isAbsolute && rate == 0.0 && timestamp == basalTime && duration == 30 * 60000L
        })
    }

    @Test
    fun `processTreatments on a master ignores temp basal outside a full sync and takes it in one`() {
        fullSyncOnMasterWith(MASTER)
        val basalTime = now - T.mins(45).msecs()
        val treatments = listOf<NSTreatment>(
            NSTemporaryBasal(
                identifier = "basal_id",
                subject = MASTER,
                date = basalTime,
                isValid = true,
                eventType = EventType.TEMPORARY_BASAL,
                duration = 30,
                absolute = 0.5,
                percent = 0.0,
                rate = 0.0,
                utcOffset = null,
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                notes = null,
                isAbsolute = true,
                type = NSTemporaryBasal.Type.NORMAL
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToTemporaryBasals(any())

        processor.processTreatments(treatments, doFullSync = true)
        verify(storeDataForDb).addToTemporaryBasals(any())
    }

    @Test
    fun `processTreatments with valid effective profile switch stores it`() {
        val switchTime = now - T.hours(1).msecs()
        val treatments = listOf<NSTreatment>(
            NSEffectiveProfileSwitch(
                identifier = "profile_switch_id",
                date = switchTime,
                isValid = true,
                eventType = EventType.PROFILE_SWITCH,
                originalProfileName = "Workout",
                originalCustomizedName = "Workout",
                originalDuration = 0, // A duration of 0 means a permanent switch
                originalTimeshift = 0,
                originalEnd = 0,
                originalPercentage = 100,
                utcOffset = null,
                notes = "Switched to Workout profile",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                profileJson = effectiveProfile.toPureNsJson(dateUtil).toString(),
                iCfg = nsiCfg
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb).addToEffectiveProfileSwitches(argThat {
            originalProfileName == "Workout" && timestamp == switchTime
        })
    }

    @Test
    fun `processTreatments on a master ignores effective profile switch outside a full sync and takes it in one`() {
        fullSyncOnMasterWith(MASTER)
        val switchTime = now - T.hours(1).msecs()
        val treatments = listOf<NSTreatment>(
            NSEffectiveProfileSwitch(
                identifier = "profile_switch_id",
                subject = MASTER,
                date = switchTime,
                isValid = true,
                eventType = EventType.PROFILE_SWITCH,
                originalProfileName = "Workout",
                originalCustomizedName = "Workout",
                originalDuration = 0, // A duration of 0 means a permanent switch
                originalTimeshift = 0,
                originalEnd = 0,
                originalPercentage = 100,
                utcOffset = null,
                notes = "Switched to Workout profile",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                profileJson = effectiveProfile.toPureNsJson(dateUtil).toString(),
                iCfg = nsiCfg
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToEffectiveProfileSwitches(any())

        processor.processTreatments(treatments, doFullSync = true)
        verify(storeDataForDb).addToEffectiveProfileSwitches(any())
    }

    @Test
    fun `processTreatments ignores invalid effective profile switch`() {
        val switchTime = now - T.hours(1).msecs()
        val treatments = listOf<NSTreatment>(
            NSEffectiveProfileSwitch(
                identifier = "profile_switch_id",
                date = switchTime,
                isValid = true,
                eventType = EventType.PROFILE_SWITCH,
                originalProfileName = "Workout",
                originalCustomizedName = "Workout",
                originalDuration = 0, // A duration of 0 means a permanent switch
                originalTimeshift = 0,
                originalEnd = 0,
                originalPercentage = 100,
                utcOffset = null,
                notes = "Switched to Workout profile",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                profileJson = JSONObject().toString(),
                iCfg = nsiCfg
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToEffectiveProfileSwitches(any())
    }

    @Test
    fun `processTreatments with valid profile switch stores it`() {
        val switchTime = now - T.hours(1).msecs()
        val treatments = listOf<NSTreatment>(
            NSProfileSwitch(
                identifier = "profile_switch_id",
                date = switchTime,
                isValid = true,
                eventType = EventType.PROFILE_SWITCH,
                profile = "Workout",
                originalProfileName = "Workout",
                originalDuration = 0, // A duration of 0 means a permanent switch
                timeShift = 0,
                percentage = 100,
                duration = 0,
                utcOffset = null,
                notes = "Switched to Workout profile",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                profileJson = effectiveProfile.toPureNsJson(dateUtil).toString(),
                iCfg = nsiCfg
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb).addToProfileSwitches(argThat {
            profileName == "Workout" && timestamp == switchTime
        })
    }

    @Test
    fun `processTreatments on a master ignores profile switch outside a full sync and takes it in one`() {
        fullSyncOnMasterWith(MASTER)
        val switchTime = now - T.hours(1).msecs()
        val treatments = listOf<NSTreatment>(
            NSProfileSwitch(
                identifier = "profile_switch_id",
                subject = MASTER,
                date = switchTime,
                isValid = true,
                eventType = EventType.PROFILE_SWITCH,
                profile = "Workout",
                originalProfileName = "Workout",
                originalDuration = 0, // A duration of 0 means a permanent switch
                timeShift = 0,
                percentage = 100,
                duration = 0,
                utcOffset = null,
                notes = "Switched to Workout profile",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                profileJson = effectiveProfile.toPureNsJson(dateUtil).toString(),
                iCfg = nsiCfg
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToProfileSwitches(any())

        processor.processTreatments(treatments, doFullSync = true)
        verify(storeDataForDb).addToProfileSwitches(any())
    }

    @Test
    fun `processTreatments ignores invalid profile switch`() {
        val switchTime = now - T.hours(1).msecs()
        val treatments = listOf<NSTreatment>(
            NSProfileSwitch(
                identifier = "profile_switch_id",
                date = switchTime,
                isValid = true,
                eventType = EventType.PROFILE_SWITCH,
                profile = "Workout",
                originalProfileName = "Workout",
                originalDuration = 0, // A duration of 0 means a permanent switch
                timeShift = 0,
                percentage = 100,
                duration = 0,
                utcOffset = null,
                notes = "Switched to Workout profile",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                profileJson = JSONObject().toString(),
                iCfg = nsiCfg
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToProfileSwitches(any())
    }

    @Test
    fun `processTreatments with valid offline event stores it`() {
        val eventTime = now - T.days(1).msecs()
        val treatments = listOf<NSTreatment>(
            NSOfflineEvent(
                identifier = "offline_id",
                date = eventTime,
                isValid = true,
                eventType = EventType.APS_OFFLINE,
                utcOffset = null,
                notes = "Device was offline",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                duration = 60000L,
                originalDuration = 60000,
                reason = NSOfflineEvent.Reason.OTHER,
                mode = NSOfflineEvent.Mode.UNKNOWN,
                autoForced = false,
                reasons = null
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb).addToRunningModes(argThat {
            timestamp == eventTime
        })
    }

    @Test
    fun `processTreatments on a master ignores offline event outside a full sync and takes it in one`() {
        fullSyncOnMasterWith(MASTER)
        val eventTime = now - T.days(1).msecs()
        val treatments = listOf<NSTreatment>(
            NSOfflineEvent(
                identifier = "offline_id",
                subject = MASTER,
                date = eventTime,
                isValid = true,
                eventType = EventType.APS_OFFLINE,
                utcOffset = null,
                notes = "Device was offline",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                duration = 60000L,
                originalDuration = 60000,
                reason = NSOfflineEvent.Reason.OTHER,
                mode = NSOfflineEvent.Mode.UNKNOWN,
                autoForced = false,
                reasons = null
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToRunningModes(any())

        processor.processTreatments(treatments, doFullSync = true)
        verify(storeDataForDb).addToRunningModes(any())
    }

    @Test
    fun `processTreatments with valid extended bolus stores it`() {
        val extendedBolusTime = now - T.hours(2).msecs()
        val treatments = listOf<NSTreatment>(
            NSExtendedBolus(
                identifier = "extended_bolus_id",
                date = extendedBolusTime,
                isValid = true,
                eventType = EventType.COMBO_BOLUS,
                enteredinsulin = 3.0,
                duration = 120 * 60000L,
                utcOffset = null,
                notes = "Pizza bolus",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                isEmulatingTempBasal = false,
                rate = 1.5
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb).addToExtendedBoluses(argThat {
            amount == 3.0 && timestamp == extendedBolusTime && this.duration == 120 * 60000L
        })
    }

    @Test
    fun `processTreatments on a master ignores extended bolus outside a full sync and takes it in one`() {
        fullSyncOnMasterWith(MASTER)
        val extendedBolusTime = now - T.hours(2).msecs()
        val treatments = listOf<NSTreatment>(
            NSExtendedBolus(
                identifier = "extended_bolus_id",
                subject = MASTER,
                date = extendedBolusTime,
                isValid = true,
                eventType = EventType.COMBO_BOLUS,
                enteredinsulin = 3.0,
                duration = 120 * 60000L,
                utcOffset = null,
                notes = "Pizza bolus",
                pumpId = null,
                endId = null,
                pumpType = null,
                pumpSerial = null,
                isEmulatingTempBasal = false,
                rate = 1.5
            )
        )

        processor.processTreatments(treatments, doFullSync = false)
        verify(storeDataForDb, never()).addToExtendedBoluses(any())

        processor.processTreatments(treatments, doFullSync = true)
        verify(storeDataForDb).addToExtendedBoluses(any())
    }

    @Test
    fun `processFood with V3 list data stores it`() {
        val foodTime = now - T.mins(30).msecs()
        val foodList = listOf(
            NSFood(
                identifier = "food_id_1",
                date = foodTime,
                isValid = true,
                carbs = 30.0,
                name = "sandwich",
                portion = 1.0,
                unit = "piece"
            )
        )

        processor.processFood(foodList)
        verify(storeDataForDb).addToFoods(argThat {
            this.size == 1 && this[0].carbs == 30.0 && this[0].name == "sandwich"
        })
    }

    @Test
    fun `processFood handles empty list and array without error`() {
        val emptyList = emptyList<NSFood>()
        val emptyArray = JSONArray()

        processor.processFood(emptyList)
        processor.processFood(emptyArray)

        verify(storeDataForDb, times(2)).addToFoods(argThat { isEmpty() })
    }

    // ---- announcements (_docs/ALARMS.md, step 3) ----------------------------------------------

    private fun announcement(at: Long, note: String = "Hello") = NSTherapyEvent(
        date = at, identifier = "ann_$at", units = null, utcOffset = null, isValid = true, eventType = EventType.ANNOUNCEMENT,
        notes = note, pumpId = null, endId = null, pumpType = null, pumpSerial = null, duration = 0L
    )

    @Test
    fun `an announcement is raised with its time and text`() {
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)
        val at = now - T.mins(2).msecs()

        processor.processTreatments(listOf(announcement(at, "Dinner ready")), doFullSync = false)

        verify(nightscoutAnnouncements).announce(at, "Dinner ready")
    }

    @Test
    fun `an announcement that arrives again does not ring again`() {
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)
        val at = now - T.mins(2).msecs()

        processor.processTreatments(listOf(announcement(at)), doFullSync = false)
        processor.processTreatments(listOf(announcement(at)), doFullSync = false)

        verify(nightscoutAnnouncements, times(1)).announce(any(), any())
    }

    @Test
    fun `two announcements are two alerts`() {
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)

        processor.processTreatments(listOf(announcement(now - T.mins(5).msecs()), announcement(now - T.mins(1).msecs())), doFullSync = false)

        verify(nightscoutAnnouncements, times(2)).announce(any(), any())

    }

    @Test
    fun `an announcement older than an hour is history and does not ring`() {
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)

        processor.processTreatments(listOf(announcement(now - T.mins(61).msecs())), doFullSync = false)

        verify(nightscoutAnnouncements, never()).announce(any(), any())
    }

    @Test
    fun `no announcement rings when the user does not take them`() {
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(false)

        processor.processTreatments(listOf(announcement(now - T.mins(1).msecs())), doFullSync = false)

        verify(nightscoutAnnouncements, never()).announce(any(), any())
    }

    /**
     * The alarm socket is gone, so a treatment is the only way an announcement arrives. A master without a full
     * sync does not store therapy events from Nightscout.
     */
    @Test
    fun `an announcement rings also when therapy events are not stored`() {
        whenever(config.AAPSCLIENT).thenReturn(false)
        whenever(preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)).thenReturn(true)

        processor.processTreatments(listOf(announcement(now - T.mins(1).msecs())), doFullSync = false)

        verify(nightscoutAnnouncements).announce(any(), any())
        verify(storeDataForDb, never()).addToTherapyEvents(any())
    }
}
