package app.aaps.pump.insight.database

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = DATABASE_INSIGHT_PUMP_IDS,
    indices = [
        Index("timestamp"),
        Index("pumpSerial"),
        Index("eventType")
    ]
)
data class InsightPumpID(
    var timestamp: Long,
    var eventType: EventType = EventType.None,
    val pumpSerial: String? = null,
    @PrimaryKey
    var eventID: Long
) {

    enum class EventType {
        PumpStarted,
        PumpStopped,
        PumpPaused,
        StartOfTBR,
        EndOfTBR,
        None;
    }
}