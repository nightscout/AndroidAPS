package app.aaps.pump.insight.database

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = DATABASE_INSIGHT_HISTORY_OFFSETS,
    indices = [Index("pumpSerial")]
)
data class InsightHistoryOffset(
    @PrimaryKey val pumpSerial: String,
    var offset: Long
)
