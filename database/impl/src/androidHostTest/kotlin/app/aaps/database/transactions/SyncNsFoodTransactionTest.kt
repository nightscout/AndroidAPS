package app.aaps.database.transactions

import app.aaps.database.DelegatedAppDatabase
import app.aaps.database.daos.FoodDao
import app.aaps.database.entities.Food
import app.aaps.database.entities.embedments.InterfaceIDs
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class SyncNsFoodTransactionTest {

    private lateinit var database: DelegatedAppDatabase
    private lateinit var foodDao: FoodDao

    @BeforeEach
    fun setup() {
        foodDao = mock()
        database = mock()
        whenever(database.foodDao).thenReturn(foodDao)
        runTest { whenever(foodDao.getFoodData()).thenReturn(emptyList()) }
    }

    /**
     * The master uploads a new food, and Nightscout sends the echo before the upload stored the new id. The echo must
     * give the id to that food, not add the food a second time (seen on a test master, 2026-12-17).
     */
    @Test
    fun `the echo of an uploaded food gives it the id instead of adding it again`() = runTest {
        val echo = createFood(id = 0, nsId = "ns-123", name = "Apple", carbs = 15.0)
        val uploaded = createFood(id = 7, nsId = null, name = "Apple", carbs = 15.0)
        whenever(foodDao.findByNSId("ns-123")).thenReturn(null)
        whenever(foodDao.getFoodData()).thenReturn(listOf(uploaded))

        val transaction = SyncNsFoodTransaction(listOf(echo))
        transaction.database = database
        val result = transaction.run()

        assertThat(result.updatedNsId).containsExactly(uploaded)
        assertThat(uploaded.interfaceIDs.nightscoutId).isEqualTo("ns-123")
        assertThat(result.inserted).isEmpty()
        verify(foodDao).updateExistingEntry(uploaded)
        verify(foodDao, never()).insertNewEntry(any())
    }

    /** Only a food without an id can be the echo: two foods with the same values in Nightscout stay two foods. */
    @Test
    fun `a food with the same values that already has an id is not taken`() = runTest {
        val incoming = createFood(id = 0, nsId = "ns-2", name = "Apple", carbs = 15.0)
        val other = createFood(id = 7, nsId = "ns-1", name = "Apple", carbs = 15.0)
        whenever(foodDao.findByNSId("ns-2")).thenReturn(null)
        whenever(foodDao.getFoodData()).thenReturn(listOf(other))

        val transaction = SyncNsFoodTransaction(listOf(incoming))
        transaction.database = database
        val result = transaction.run()

        assertThat(result.inserted).containsExactly(incoming)
        assertThat(other.interfaceIDs.nightscoutId).isEqualTo("ns-1")
    }

    @Test
    fun `a food without an id but with other values is not taken`() = runTest {
        val incoming = createFood(id = 0, nsId = "ns-2", name = "Apple", carbs = 15.0)
        val other = createFood(id = 7, nsId = null, name = "Apple", carbs = 16.0)
        whenever(foodDao.findByNSId("ns-2")).thenReturn(null)
        whenever(foodDao.getFoodData()).thenReturn(listOf(other))

        val transaction = SyncNsFoodTransaction(listOf(incoming))
        transaction.database = database
        val result = transaction.run()

        assertThat(result.inserted).containsExactly(incoming)
        assertThat(other.interfaceIDs.nightscoutId).isNull()
    }

    @Test
    fun `inserts new food when nsId not found`() = runTest {
        val food = createFood(id = 0, nsId = "ns-123", name = "Apple", carbs = 15.0)

        whenever(foodDao.findByNSId("ns-123")).thenReturn(null)

        val transaction = SyncNsFoodTransaction(listOf(food))
        transaction.database = database
        val result = transaction.run()

        assertThat(result.inserted).hasSize(1)
        assertThat(result.inserted[0]).isEqualTo(food)
        assertThat(result.updated).isEmpty()
        assertThat(result.invalidated).isEmpty()

        verify(foodDao).insertNewEntry(food)
    }

    @Test
    fun `updates food when content changes`() = runTest {
        val food = createFood(id = 0, nsId = "ns-123", name = "Apple", carbs = 20.0)
        val existing = createFood(id = 1, nsId = "ns-123", name = "Apple", carbs = 15.0)

        whenever(foodDao.findByNSId("ns-123")).thenReturn(existing)

        val transaction = SyncNsFoodTransaction(listOf(food))
        transaction.database = database
        val result = transaction.run()

        assertThat(result.updated).hasSize(1)
        assertThat(result.updated[0]).isEqualTo(existing)
        assertThat(result.inserted).isEmpty()
        assertThat(result.invalidated).isEmpty()

        verify(foodDao).updateExistingEntry(existing)
        verify(foodDao, never()).insertNewEntry(any())
    }

    @Test
    fun `invalidates food when valid becomes invalid`() = runTest {
        val food = createFood(id = 0, nsId = "ns-123", name = "Apple", carbs = 15.0, isValid = false)
        val existing = createFood(id = 1, nsId = "ns-123", name = "Apple", carbs = 15.0, isValid = true)

        whenever(foodDao.findByNSId("ns-123")).thenReturn(existing)

        val transaction = SyncNsFoodTransaction(listOf(food))
        transaction.database = database
        val result = transaction.run()

        assertThat(result.invalidated).hasSize(1)
        assertThat(result.invalidated[0]).isEqualTo(existing)
        assertThat(result.updated).isEmpty()
        assertThat(result.inserted).isEmpty()

        verify(foodDao).updateExistingEntry(existing)
    }

    @Test
    fun `does not update when content is same`() = runTest {
        val food = createFood(id = 0, nsId = "ns-123", name = "Apple", carbs = 15.0)
        val existing = createFood(id = 1, nsId = "ns-123", name = "Apple", carbs = 15.0)

        whenever(foodDao.findByNSId("ns-123")).thenReturn(existing)

        val transaction = SyncNsFoodTransaction(listOf(food))
        transaction.database = database
        val result = transaction.run()

        assertThat(result.updated).isEmpty()
        assertThat(result.invalidated).isEmpty()
        assertThat(result.inserted).isEmpty()

        verify(foodDao, never()).updateExistingEntry(any())
        verify(foodDao, never()).insertNewEntry(any())
    }

    @Test
    fun `handles multiple foods`() = runTest {
        val food1 = createFood(id = 0, nsId = "ns-1", name = "Apple", carbs = 15.0)
        val food2 = createFood(id = 0, nsId = "ns-2", name = "Banana", carbs = 25.0)

        whenever(foodDao.findByNSId("ns-1")).thenReturn(null)
        whenever(foodDao.findByNSId("ns-2")).thenReturn(null)

        val transaction = SyncNsFoodTransaction(listOf(food1, food2))
        transaction.database = database
        val result = transaction.run()

        assertThat(result.inserted).hasSize(2)
    }

    @Test
    fun `barcode, picture, note, fiber and sugars come from Nightscout like the other fields`() = runTest {
        fun withNewFields(id: Long, barcode: String?, note: String?) = createFood(id = id, nsId = "ns-123", name = "Apple", carbs = 15.0).apply {
            this.barcode = barcode
            image = "https://example.org/apple.jpg"
            this.note = note
            fiber = 2.4
            sugars = 10.4
        }
        val existing = withNewFields(id = 1, barcode = "3017620422003", note = "green ones only")
        whenever(foodDao.findByNSId("ns-123")).thenReturn(existing)

        // The same food: nothing to write.
        val same = SyncNsFoodTransaction(listOf(withNewFields(id = 0, barcode = "3017620422003", note = "green ones only")))
        same.database = database
        assertThat(same.run().updated).isEmpty()
        verify(foodDao, never()).updateExistingEntry(any())

        // Only the note changed in Nightscout: the food is updated, and the note is removed.
        val changed = SyncNsFoodTransaction(listOf(withNewFields(id = 0, barcode = "3017620422003", note = null)))
        changed.database = database
        changed.run()

        verify(foodDao).updateExistingEntry(existing)
        assertThat(existing.note).isNull()
        assertThat(existing.barcode).isEqualTo("3017620422003")
        assertThat(existing.image).isEqualTo("https://example.org/apple.jpg")
        assertThat(existing.fiber).isEqualTo(2.4)
        assertThat(existing.sugars).isEqualTo(10.4)
    }

    private fun createFood(
        id: Long,
        nsId: String?,
        name: String,
        carbs: Double,
        isValid: Boolean = true
    ): Food = Food(
        name = name,
        category = "Test",
        subCategory = "Test",
        portion = 100.0,
        carbs = carbs,
        fat = 0.0,
        protein = 0.0,
        energy = 0.0,
        unit = "g",
        gi = null,
        isValid = isValid,
        interfaceIDs_backing = InterfaceIDs(nightscoutId = nsId),
    ).also { it.id = id }
}
