package app.aaps.database

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/**
 * [deleteByDay], driven with a plain list in place of a table.
 *
 * The point is the size of each single delete: a big one needs so much memory that it can stop the whole
 * process (#5697). A database test sees only the end result, which is the same with one big delete.
 */
class DeleteByDayTest {

    private val fiveMinutes = 5.minutes.inWholeMilliseconds
    private val day = 1.days.inWholeMilliseconds
    private val start = 1_000 * day

    private val table = mutableListOf<Long>()
    private val deletes = mutableListOf<Int>()

    private suspend fun delete(than: Long): Int = deleteByDay(
        than = than,
        oldest = { table.minOrNull() },
        deleteOlderThan = { limit ->
            val count = table.count { it < limit }
            table.removeAll { it < limit }
            deletes.add(count)
            count
        }
    )

    @Test
    fun `no single delete takes more than one day`() = runTest {
        val perDay = (day / fiveMinutes).toInt()
        repeat(100 * perDay) { table.add(start + it * fiveMinutes) }

        assertThat(delete(than = start + 90 * day)).isEqualTo(90 * perDay)

        assertThat(deletes).hasSize(90)
        assertThat(deletes.max()).isEqualTo(perDay)
        assertThat(table).hasSize(10 * perDay)
    }

    @Test
    fun `the record at the limit stays`() = runTest {
        table.addAll(listOf(start - 1, start, start + 1))

        assertThat(delete(than = start)).isEqualTo(1)

        assertThat(table).containsExactly(start, start + 1)
    }

    /** A record with the time 0 must not lead to a delete for each day since 1970. */
    @Test
    fun `a gap is skipped`() = runTest {
        table.addAll(listOf(0L, start, start + 2 * day))

        assertThat(delete(than = start + day)).isEqualTo(2)

        assertThat(deletes).hasSize(2)
        assertThat(table).containsExactly(start + 2 * day)
    }

    @Test
    fun `nothing is deleted when nothing is old`() = runTest {
        assertThat(delete(than = start)).isEqualTo(0)
        table.add(start)
        assertThat(delete(than = start)).isEqualTo(0)

        assertThat(deletes).isEmpty()
    }
}
