package app.aaps.database.entities

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import app.aaps.database.entities.interfaces.DBEntry
import app.aaps.database.entities.interfaces.DBEntryWithTime

@Entity(tableName = TABLE_PREFERENCE_CHANGES)
data class PreferenceChange(
    @PrimaryKey(autoGenerate = true)
    override var id: Long = 0L,
    override var timestamp: Long,
    override var utcOffset: Long = defaultUtcOffset(timestamp),
    var key: String,
    var value: String
) : DBEntry, DBEntryWithTime