package app.aaps.database

import androidx.room3.ColumnTypeConverter
import app.aaps.database.entities.APSResult
import app.aaps.database.entities.Bolus
import app.aaps.database.entities.GlucoseValue
import app.aaps.database.entities.RunningMode
import app.aaps.database.entities.TemporaryBasal
import app.aaps.database.entities.TemporaryTarget
import app.aaps.database.entities.TherapyEvent
import app.aaps.database.entities.UserEntry.Action
import app.aaps.database.entities.ValueWithUnit
import app.aaps.database.entities.data.Block
import app.aaps.database.entities.data.GlucoseUnit
import app.aaps.database.entities.data.TargetBlock
import app.aaps.database.entities.embedments.InterfaceIDs
import app.aaps.database.serialisation.ValueWithUnitSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class Converters {

    private val json = Json

    @ColumnTypeConverter
    fun fromAction(action: Action?) = action?.name

    @ColumnTypeConverter
    fun toAction(action: String?) = action?.let { Action.valueOf(it) }

    @ColumnTypeConverter
    fun fromListOfValueWithUnit(values: List<ValueWithUnit>): String =
        json.encodeToString(values.map(::ValueWithUnitWrapper))

    @ColumnTypeConverter
    fun toMutableListOfValueWithUnit(string: String): List<ValueWithUnit> =
        json.decodeFromString<List<ValueWithUnitWrapper>>(string).map { it.wrapped }

    /**
     * The `wrapped` layer is part of the stored format - Gson wrote this class, not the sealed class
     * itself - so it stays, and its property name is as load bearing as the subtype names are.
     */
    @Serializable
    private class ValueWithUnitWrapper(@Serializable(with = ValueWithUnitSerializer::class) val wrapped: ValueWithUnit)

    @ColumnTypeConverter
    fun fromBolusType(bolusType: Bolus.Type?) = bolusType?.name

    @ColumnTypeConverter
    fun toBolusType(bolusType: String?) = bolusType?.let { Bolus.Type.valueOf(it) }

    @ColumnTypeConverter
    fun fromTrendArrow(trendArrow: GlucoseValue.TrendArrow?) = trendArrow?.name

    @ColumnTypeConverter
    fun toTrendArrow(trendArrow: String?) = trendArrow?.let { GlucoseValue.TrendArrow.valueOf(it) }

    @ColumnTypeConverter
    fun fromSourceSensor(sourceSensor: GlucoseValue.SourceSensor?) = sourceSensor?.name

    @ColumnTypeConverter
    fun toSourceSensor(sourceSensor: String?): GlucoseValue.SourceSensor? {
        return sourceSensor?.let {
            GlucoseValue.SourceSensor.entries.firstOrNull { enumValue -> enumValue.name == it }
                ?: LEGACY_SOURCE_SENSOR_NAMES[it]
                ?: GlucoseValue.SourceSensor.UNKNOWN
        }
    }

    @ColumnTypeConverter
    fun fromTBRType(tbrType: TemporaryBasal.Type?) = tbrType?.name

    @ColumnTypeConverter
    fun toTBRType(tbrType: String?) = tbrType?.let { TemporaryBasal.Type.valueOf(it) }

    @ColumnTypeConverter
    fun fromTempTargetReason(tempTargetReason: TemporaryTarget.Reason?) = tempTargetReason?.name

    @ColumnTypeConverter
    fun toTempTargetReason(tempTargetReason: String?) = tempTargetReason?.let { TemporaryTarget.Reason.valueOf(it) }

    @ColumnTypeConverter
    fun fromTherapyEventType(therapyEventType: TherapyEvent.Type?) = therapyEventType?.name

    @ColumnTypeConverter
    fun toTherapyEventType(therapyEventType: String?) = therapyEventType?.let { TherapyEvent.Type.valueOf(it) }

    @ColumnTypeConverter
    fun fromTherapyEventLocation(therapyEventLocation: TherapyEvent.Location?) = therapyEventLocation?.name

    @ColumnTypeConverter
    fun toTherapyEventLocation(therapyEventLocation: String?): TherapyEvent.Location? = therapyEventLocation?.let { TherapyEvent.Location.valueOf(it) }

    @ColumnTypeConverter
    fun fromTherapyEventArrow(therapyEventArrow: TherapyEvent.Arrow?) = therapyEventArrow?.name

    @ColumnTypeConverter
    fun toTherapyEventArrow(therapyEventArrow: String?): TherapyEvent.Arrow? = therapyEventArrow?.let { TherapyEvent.Arrow.valueOf(it) }

    @ColumnTypeConverter
    fun fromGlucoseType(meterType: TherapyEvent.MeterType?) = meterType?.name

    @ColumnTypeConverter
    fun toGlucoseType(meterType: String?) = meterType?.let { TherapyEvent.MeterType.valueOf(it) }

    @ColumnTypeConverter
    fun fromGlucoseUnit(glucoseUnit: GlucoseUnit?) = glucoseUnit?.name

    @ColumnTypeConverter
    fun toGlucoseUnit(glucoseUnit: String?) = glucoseUnit?.let { GlucoseUnit.valueOf(it) }

    @ColumnTypeConverter
    fun fromAlgorithm(algorithm: APSResult.Algorithm?) = algorithm?.name

    @ColumnTypeConverter
    fun toAlgorithm(algorithm: String?) = algorithm?.let { APSResult.Algorithm.valueOf(it) }

    // The profile blocks used to go through org.json, which exists only on Android. kotlinx writes the
    // same keys and reads either form; it differs only in printing a whole double as "1.0" where
    // org.json printed "1", and in keeping the declared key order where org.json sorted it. Rows stay
    // readable in both directions, which is what ProfileBlocksFormatTest pins - not the exact bytes.
    @ColumnTypeConverter
    fun fromListOfBlocks(blocks: List<Block>?): String? = blocks?.let(json::encodeToString)

    @ColumnTypeConverter
    fun toListOfBlocks(jsonString: String?): List<Block>? = jsonString?.let(json::decodeFromString)

    @ColumnTypeConverter
    fun fromListOfTargetBlocks(blocks: List<TargetBlock>?): String? = blocks?.let(json::encodeToString)

    @ColumnTypeConverter
    fun toListOfTargetBlocks(jsonString: String?): List<TargetBlock>? = jsonString?.let(json::decodeFromString)

    @ColumnTypeConverter
    fun fromRunningModeMode(mode: RunningMode.Mode?) = mode?.name

    @ColumnTypeConverter
    fun toRunningModeMode(mode: String?) = mode?.let { RunningMode.Mode.valueOf(it) }
}
