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

    private val sut = PumpModelsImpl(setOf(catalogue(PumpType.EOFLOW_EOPATCH2), catalogue(PumpType.DANA_RS, PumpType.DANA_I)), SilentLogger())

    // As the master writes it
    private val json = Json { explicitNulls = false }
    private fun sent(model: SentPumpModel): String = json.encodeToString(SentPumpModel.serializer(), model)

    /** A pump of a driver that this client does not have. */
    private val newPump = SentPumpModel(PumpModelId("NEW_PUMP"), "New pump", "NewPump", PumpType.DANA_RS.limits.copy(maxReservoirReading = 160))

    @Test
    fun thePumpsOfAllDriversAreInOneList() {
        assertEquals(setOf<PumpModel>(PumpType.EOFLOW_EOPATCH2, PumpType.DANA_RS, PumpType.DANA_I), sut.all.toSet())
        assertEquals(PumpType.DANA_I, sut.byDescription("DanaI"))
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
        val changed = SentPumpModel(PumpType.EOFLOW_EOPATCH2).copy(limits = PumpType.EOFLOW_EOPATCH2.limits.copy(maxReservoirReading = 300))

        assertEquals(300, sut.ofMaster("Eoflow Eopatch2", sent(changed)).limits.maxReservoirReading)
    }

    /** MDI has no temp basals and no extended bolus: the text leaves both out. */
    @Test
    fun everyPumpArrivesAsItWasSent() {
        for (type in PumpType.entries) assertEquals(type.limits, sut.ofMaster(type.description, sent(SentPumpModel(type))).limits, type.name)
    }

    @Test
    fun anOlderMasterSendsOnlyTheName() {
        assertEquals(PumpType.EOFLOW_EOPATCH2, sut.ofMaster("Eoflow Eopatch2", ""))
        assertEquals(PumpType.GENERIC_AAPS, sut.ofMaster("New pump", ""))
    }

    /** The limits of the pump before must not stay with the new one. */
    @Test
    fun theLimitsOfAnotherPumpAreNotUsed() {
        assertEquals(PumpType.EOFLOW_EOPATCH2, sut.ofMaster("Eoflow Eopatch2", sent(newPump)))
    }

    @Test
    fun whatCannotBeReadIsAsIfNotSent() {
        assertEquals(PumpType.EOFLOW_EOPATCH2, sut.ofMaster("Eoflow Eopatch2", "{\"id\":\"EOFLOW_EOPATCH2\",\"description\":\"Eoflow Eopatch2\"}"))
        assertEquals(PumpType.EOFLOW_EOPATCH2, sut.ofMaster("Eoflow Eopatch2", "no JSON"))
    }

    @Test
    fun aNewerMasterMaySendMore() {
        val text = sent(newPump).replaceFirst("{", "{\"addedLater\":1,").replaceFirst("\"limits\":{", "\"limits\":{\"alsoLater\":true,")

        assertEquals(newPump, sut.ofMaster("New pump", text))
    }
}
