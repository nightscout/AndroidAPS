package app.aaps.pump.dana.database

import androidx.room3.Entity
import androidx.room3.Ignore
import androidx.room3.Index
import androidx.room3.PrimaryKey
import app.aaps.core.ui.compose.pump.PumpHistoryRecord

const val TABLE_DANA_HISTORY = "danaHistory"

@Entity(
    tableName = TABLE_DANA_HISTORY,
    indices = [Index("code", "timestamp")]
)
data class DanaHistoryRecord(
    @PrimaryKey override var timestamp: Long,
    override var code: Byte = 0x0F,
    override var value: Double = 0.0,
    override var bolusType: String = "None",
    override var stringValue: String = "",
    var duration: Long = 0,
    override var dailyBasal: Double = 0.0,
    override var dailyBolus: Double = 0.0,
    override var alarm: String = ""
) : PumpHistoryRecord {

    @get:Ignore
    override val durationMinutes: Int get() = duration.toInt()
}
