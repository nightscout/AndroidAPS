package app.aaps.implementation.pump

import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.SentPumpModel
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.implementation.SilentLogger
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PumpModelsImplTest {

    private fun catalogue(vararg pumps: PumpModel) = object : PumpModelCatalogue {
        override val models: List<PumpModel> = pumps.toList()
    }

    private val sut = PumpModelsImpl(setOf(catalogue(PumpType.MEDTRONIC_640G), catalogue(PumpType.CELLNOVO, PumpType.YPSOPUMP)), SilentLogger())

    // As the master writes it
    private val json = Json { explicitNulls = false }
    private fun sent(model: SentPumpModel): String = json.encodeToString(SentPumpModel.serializer(), model)

    /** A pump of a driver that this client does not have. */
    private val newPump = SentPumpModel(PumpModelId("NEW_PUMP"), "New pump", "NewPump", PumpType.CELLNOVO.limits.copy(maxReservoirReading = 160))

    @Test
    fun thePumpsOfAllDriversAreInOneList() {
        assertEquals(setOf<PumpModel>(PumpType.MEDTRONIC_640G, PumpType.CELLNOVO, PumpType.YPSOPUMP), sut.all.toSet())
        assertEquals(PumpType.YPSOPUMP, sut.byDescription("YpsoPump"))
        assertNull(sut.byDescription("New pump"))
    }

    @Test
    fun aClientTakesTheLimitsThatTheMasterSent() {
        val model = sut.ofMaster("New pump", sent(newPump))

        assertEquals(newPump, model)
        assertEquals("NewPump", model.source.name)
    }

    /** The master may have a newer version, with other limits for a pump that this client knows too. */
    @Test
    fun theSentLimitsWinOverTheOwnOnes() {
        val changed = SentPumpModel(PumpType.MEDTRONIC_640G).copy(limits = PumpType.MEDTRONIC_640G.limits.copy(maxReservoirReading = 300))

        assertEquals(300, sut.ofMaster("Medtronic 640G", sent(changed)).limits.maxReservoirReading)
    }

    /** MDI has no temp basals and no extended bolus: the text leaves both out. */
    @Test
    fun everyPumpArrivesAsItWasSent() {
        for (type in PumpType.entries) assertEquals(type.limits, sut.ofMaster(type.description, sent(SentPumpModel(type))).limits, type.name)
    }

    @Test
    fun anOlderMasterSendsOnlyTheName() {
        assertEquals(PumpType.MEDTRONIC_640G, sut.ofMaster("Medtronic 640G", ""))
        assertEquals(PumpType.GENERIC_AAPS, sut.ofMaster("New pump", ""))
    }

    /** The limits of the pump before must not stay with the new one. */
    @Test
    fun theLimitsOfAnotherPumpAreNotUsed() {
        assertEquals(PumpType.MEDTRONIC_640G, sut.ofMaster("Medtronic 640G", sent(newPump)))
    }

    @Test
    fun whatCannotBeReadIsAsIfNotSent() {
        assertEquals(PumpType.MEDTRONIC_640G, sut.ofMaster("Medtronic 640G", "{\"id\":\"MEDTRONIC_640G\",\"description\":\"Medtronic 640G\"}"))
        assertEquals(PumpType.MEDTRONIC_640G, sut.ofMaster("Medtronic 640G", "no JSON"))
    }

    @Test
    fun aNewerMasterMaySendMore() {
        val text = sent(newPump).replaceFirst("{", "{\"addedLater\":1,").replaceFirst("\"limits\":{", "\"limits\":{\"alsoLater\":true,")

        assertEquals(newPump, sut.ofMaster("New pump", text))
    }
}
