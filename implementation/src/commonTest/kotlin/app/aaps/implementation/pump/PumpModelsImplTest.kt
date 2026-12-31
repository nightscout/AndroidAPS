package app.aaps.implementation.pump

import app.aaps.core.data.pump.defs.GenericPump
import app.aaps.core.data.pump.defs.PumpLimits
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpModelId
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

    private fun pump(id: String, description: String, limits: PumpLimits = GenericPump.limits) = SentPumpModel(PumpModelId(id), description, "Test", limits)

    private val first = pump("FIRST", "First pump")
    private val second = pump("SECOND", "Second pump", GenericPump.limits.copy(extendedBolus = null, tempBasal = null))
    private val third = pump("THIRD", "Third pump")

    private val sut = PumpModelsImpl(setOf(catalogue(first), catalogue(second, third)), SilentLogger())

    // As the master writes it
    private val json = Json { explicitNulls = false }
    private fun sent(model: SentPumpModel): String = json.encodeToString(SentPumpModel.serializer(), model)

    /** A pump of a driver that this client does not have. */
    private val newPump = SentPumpModel(PumpModelId("NEW_PUMP"), "New pump", "NewPump", GenericPump.limits.copy(maxReservoirReading = 160))

    @Test
    fun thePumpsOfAllDriversAreInOneList() {
        assertEquals(setOf<PumpModel>(first, second, third), sut.all.toSet())
        assertEquals(third, sut.byDescription("Third pump"))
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
        val changed = first.copy(limits = first.limits.copy(maxReservoirReading = 300))

        assertEquals(300, sut.ofMaster("First pump", sent(changed)).limits.maxReservoirReading)
    }

    /** The second pump has no temp basals and no extended bolus: the text leaves both out. */
    @Test
    fun everyPumpArrivesAsItWasSent() {
        for (pump in listOf(first, second, third)) assertEquals(pump.limits, sut.ofMaster(pump.description, sent(pump)).limits, pump.description)
    }

    @Test
    fun anOlderMasterSendsOnlyTheName() {
        assertEquals(first, sut.ofMaster("First pump", ""))
        assertEquals(GenericPump, sut.ofMaster("New pump", ""))
    }

    /** The limits of the pump before must not stay with the new one. */
    @Test
    fun theLimitsOfAnotherPumpAreNotUsed() {
        assertEquals(first, sut.ofMaster("First pump", sent(newPump)))
    }

    @Test
    fun whatCannotBeReadIsAsIfNotSent() {
        assertEquals(first, sut.ofMaster("First pump", "{\"id\":\"FIRST\",\"description\":\"First pump\"}"))
        assertEquals(first, sut.ofMaster("First pump", "no JSON"))
    }

    @Test
    fun aNewerMasterMaySendMore() {
        val text = sent(newPump).replaceFirst("{", "{\"addedLater\":1,").replaceFirst("\"limits\":{", "\"limits\":{\"alsoLater\":true,")

        assertEquals(newPump, sut.ofMaster("New pump", text))
    }
}
