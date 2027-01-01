package app.aaps.pump.insight.database

import androidx.room3.ColumnTypeConverter

class Converters {

    @ColumnTypeConverter
    fun fromEventType(evenType: InsightPumpID.EventType) = evenType.name

    @ColumnTypeConverter
    fun toEventType(evenType: String?) = evenType?.let { InsightPumpID.EventType.valueOf(it) }
}