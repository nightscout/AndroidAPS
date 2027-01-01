package app.aaps.pump.equil.database

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = TABLE_EQUIL_HISTORY_PUMP,
    indices = [Index("code", "timestamp", "eventTimestamp", "eventIndex")]
)
class EquilHistoryPump {

    @PrimaryKey(autoGenerate = true)
    var id: Long = 0
    var timestamp: Long = 0
    var code: Int = 0
    var battery: Int = 0
    var insulin: Int = 0
    var rate: Int = 0
    var largeRate: Int = 0
    var type: Int = 0
    var eventIndex: Int = 0
    var level: Int = 0
    var parm: Int = 0
    var port: Int = 0
    var eventTimestamp: Long = 0
    var serialNumber: String = ""

}
