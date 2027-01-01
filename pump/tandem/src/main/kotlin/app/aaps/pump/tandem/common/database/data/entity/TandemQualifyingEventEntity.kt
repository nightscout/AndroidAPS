package app.aaps.pump.tandem.common.database.data.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(tableName = "qualifying_events",
        indices = [
            Index(name = "idx_qualifying_events_dateTime", value = ["dateTime"])
        ]
)
data class TandemQualifyingEventEntity(
    @PrimaryKey(autoGenerate = true)
    var id: Long = 0,
    var pumpSerial: Int,
    var dateTime: Long,   // EpochInMillis
    var name: String, // coresponds to type
    var description: String? = null // additional info
)
