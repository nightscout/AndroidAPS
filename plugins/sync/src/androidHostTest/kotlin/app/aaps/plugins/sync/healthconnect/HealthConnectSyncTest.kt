package app.aaps.plugins.sync.healthconnect

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.sync.healthconnect.HealthConnectState.Status
import app.aaps.plugins.sync.healthconnect.keys.HealthConnectLongKey
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import java.io.IOException

/** [HealthConnectSync] over a list that behaves as the table of glucose values does. */
class HealthConnectSyncTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var dateUtil: DateUtil

    private class FakeStore : HealthGlucoseStore {

        val records = sortedMapOf<Long, Double>()
        val writes = mutableListOf<Int>()
        var available = true
        var permission = true
        var failure: Exception? = null
        var refused: Double? = null

        override fun isAvailable() = available
        override suspend fun hasPermission() = permission

        override suspend fun write(values: List<GV>) {
            check()
            if (values.any { it.value == refused }) throw IllegalArgumentException("refused")
            writes += values.size
            values.forEach { records[it.timestamp] = it.value }
        }

        override suspend fun remove(value: GV) {
            check()
            records.remove(value.timestamp)
        }

        private fun check() {
            if (!permission) throw SecurityException("no permission")
            failure?.let { throw it }
        }
    }

    private val store = FakeStore()
    private val table = mutableListOf<GV>()
    private val stored = mutableMapOf<HealthConnectLongKey, Long>()
    private lateinit var sut: HealthConnectSync

    @BeforeEach
    fun setUp() {
        whenever(preferences.get(any<HealthConnectLongKey>())).thenAnswer { stored[it.getArgument(0)] ?: 0L }
        whenever(preferences.put(any<HealthConnectLongKey>(), any<Long>())).thenAnswer { stored[it.getArgument(0)] = it.getArgument(1); Unit }
        whenever(dateUtil.now()).thenReturn(NOW)
        runBlocking {
            whenever(persistenceLayer.getLastGlucoseValueId()).thenAnswer { table.maxOfOrNull { it.id } }
            whenever(persistenceLayer.getNextSyncElementGlucoseValue(any())).thenAnswer { call ->
                table.sortedBy { it.id }.firstOrNull { it.id > call.getArgument<Long>(0) }
                    ?.let { next -> (next.referenceId?.let { id -> table.first { it.id == id } } ?: next) to next }
            }
        }
        sut = HealthConnectSync(aapsLogger, preferences, persistenceLayer, store, dateUtil)
    }

    private fun nextId() = (table.maxOfOrNull { it.id } ?: 0L) + 1

    private fun add(timestamp: Long, value: Double = 100.0, sensor: SourceSensor = SourceSensor.DEXCOM_G7) =
        GV(id = nextId(), timestamp = timestamp, raw = null, value = value, trendArrow = TrendArrow.FLAT, noise = null, sourceSensor = sensor).also { table += it }

    /** As the database does it: the record keeps its id, and the old content gets a new row that points to it. */
    private fun change(current: GV, change: GV.() -> Unit) {
        table += current.copy(id = nextId(), referenceId = current.id)
        current.version++
        current.change()
    }

    @Test
    fun `values of every source are written, but not the ones from before it was turned on`() = runTest {
        add(NOW - 10)
        sut.start()
        add(NOW + 1, 110.0)
        add(NOW + 2, 120.0, SourceSensor.LIBRE_2)
        // An old value that comes in later, such as a backfill
        add(NOW - 5, 90.0)

        sut.sync()

        assertThat(store.records).containsExactly(NOW + 1, 110.0, NOW + 2, 120.0)
        assertThat(sut.state.value).isEqualTo(HealthConnectState(Status.READY, NOW + 2))
    }

    @Test
    fun `an app start goes on where it was, and turning it on again does not`() = runTest {
        sut.start()
        add(NOW + 1)
        sut.start()
        sut.sync()
        assertThat(store.records.keys).containsExactly(NOW + 1)

        sut.stop()
        add(NOW + 2)
        whenever(dateUtil.now()).thenReturn(NOW + 3)
        sut.start()
        add(NOW + 4)
        sut.sync()

        assertThat(store.records.keys).containsExactly(NOW + 1, NOW + 4)
    }

    @Test
    fun `a changed value is replaced and a removed one is removed`() = runTest {
        sut.start()
        val changed = add(NOW + 1, 110.0)
        val removed = add(NOW + 2, 120.0)
        sut.sync()

        change(changed) { value = 115.0 }
        change(removed) { isValid = false }
        sut.sync()

        assertThat(store.records).containsExactly(NOW + 1, 115.0)
    }

    @Test
    fun `nothing is written twice`() = runTest {
        sut.start()
        add(NOW + 1)
        sut.sync()
        sut.sync()

        assertThat(store.writes).containsExactly(1)
    }

    @Test
    fun `after an error the values are tried again`() = runTest {
        sut.start()
        add(NOW + 1)
        store.failure = IOException("busy")
        sut.sync()
        assertThat(store.records).isEmpty()
        assertThat(sut.state.value.status).isEqualTo(Status.FAILED)

        store.failure = null
        add(NOW + 2)
        sut.sync()

        assertThat(store.records.keys).containsExactly(NOW + 1, NOW + 2)
        assertThat(sut.state.value.status).isEqualTo(Status.READY)
    }

    @Test
    fun `the values of the time without the permission are written once it is given`() = runTest {
        sut.start()
        store.permission = false
        add(NOW + 1)
        sut.sync()
        assertThat(sut.state.value.status).isEqualTo(Status.NO_PERMISSION)

        store.permission = true
        sut.sync()

        assertThat(store.records.keys).containsExactly(NOW + 1)
    }

    @Test
    fun `without Health Connect nothing is written`() = runTest {
        sut.start()
        store.available = false
        add(NOW + 1)
        sut.sync()

        assertThat(store.records).isEmpty()
        assertThat(sut.state.value.status).isEqualTo(Status.NOT_AVAILABLE)
    }

    @Test
    fun `a value that is refused does not hold up the others`() = runTest {
        sut.start()
        store.refused = 666.0
        add(NOW + 1)
        add(NOW + 2, 666.0)
        add(NOW + 3)
        sut.sync()

        assertThat(store.records.keys).containsExactly(NOW + 1, NOW + 3)
    }

    @Test
    fun `error codes and test values are not written`() = runTest {
        sut.start()
        add(NOW + 1, 38.0)
        add(NOW + 2, 901.0)
        add(NOW + 3, sensor = SourceSensor.RANDOM)
        add(NOW + 4, 39.0)
        sut.sync()

        assertThat(store.records.keys).containsExactly(NOW + 4)
    }

    @Test
    fun `many values go in more than one write`() = runTest {
        sut.start()
        repeat(250) { add(NOW + it) }
        sut.sync()

        assertThat(store.records).hasSize(250)
        assertThat(store.writes).containsExactly(100, 100, 50).inOrder()
    }

    @Test
    fun `after the database was cleared the new values are written`() = runTest {
        sut.start()
        repeat(5) { add(NOW + it) }
        sut.sync()
        table.clear()
        add(NOW + 10)
        sut.sync()

        assertThat(store.records.keys).contains(NOW + 10)
    }

    @Test
    fun `the access is read for the screen`() = runTest {
        sut.checkAccess()
        assertThat(sut.state.value.status).isEqualTo(Status.READY)
        store.permission = false
        sut.checkAccess()
        assertThat(sut.state.value.status).isEqualTo(Status.NO_PERMISSION)
        store.available = false
        sut.checkAccess()
        assertThat(sut.state.value.status).isEqualTo(Status.NOT_AVAILABLE)
    }

    private companion object {

        const val NOW = 1_700_000_000_000L
    }
}
