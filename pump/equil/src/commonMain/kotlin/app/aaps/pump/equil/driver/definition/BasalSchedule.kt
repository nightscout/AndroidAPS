package app.aaps.pump.equil.driver.definition

import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.equil.manager.OrNullSerializer
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

@Serializable
class BasalSchedule(private val entries: List<BasalScheduleEntry>) {

    init {
        require(entries.isNotEmpty()) { "Entries can not be empty" }
        require(entries[0].startTime == Duration.ZERO) { "First basal schedule entry should have 0 offset" }
    }

    fun rateAt(offset: Duration): Double = lookup(offset).basalScheduleEntry.rate
    fun getEntries(): List<BasalScheduleEntry> = ArrayList(entries)

    private fun lookup(offset: Duration): BasalScheduleLookupResult {
        require(offset in Duration.ZERO..DAY) { "Invalid duration" }
        val reversedBasalScheduleEntries = reversedBasalScheduleEntries()
        var last = DAY
        for ((index, entry) in reversedBasalScheduleEntries.withIndex()) {
            if (entry.startTime <= offset)
                return BasalScheduleLookupResult(reversedBasalScheduleEntries.size - (index + 1), entry, entry.startTime, last - entry.startTime)
            last = entry.startTime
        }
        throw IllegalArgumentException("Basal schedule incomplete")
    }

    private fun reversedBasalScheduleEntries(): List<BasalScheduleEntry> = entries.reversed()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BasalSchedule) return false
        return entries == other.entries
    }

    override fun hashCode(): Int = entries.hashCode()

    class BasalScheduleLookupResult internal constructor(val index: Int, val basalScheduleEntry: BasalScheduleEntry, val startTime: Duration, val duration: Duration)
    companion object {

        private val DAY = 24.hours

        fun mapProfileToBasalSchedule(profile: Profile): BasalSchedule {
            val entries = ArrayList<BasalScheduleEntry>()
            for (i in 0..23) {
                val value = profile.getBasalTimeFromMidnight(i * 60 * 60)
                val basalScheduleEntry = BasalScheduleEntry(value, (i * 60 * 60).seconds)
                entries.add(basalScheduleEntry)
            }
            return BasalSchedule(entries)
        }
    }
}

/** The basal schedule of the saved pump state, null when it cannot be read. */
object BasalScheduleOrNull : OrNullSerializer<BasalSchedule>(BasalSchedule.serializer())
