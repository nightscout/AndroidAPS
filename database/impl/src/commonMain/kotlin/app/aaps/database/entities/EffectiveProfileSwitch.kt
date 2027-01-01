package app.aaps.database.entities

import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import app.aaps.database.entities.data.Block
import app.aaps.database.entities.data.GlucoseUnit
import app.aaps.database.entities.data.TargetBlock
import app.aaps.database.entities.embedments.InsulinConfiguration
import app.aaps.database.entities.embedments.InterfaceIDs
import app.aaps.database.entities.interfaces.DBEntryWithTime
import app.aaps.database.entities.interfaces.TraceableDBEntry

@Entity(
    tableName = TABLE_EFFECTIVE_PROFILE_SWITCHES,
    foreignKeys = [ForeignKey(
        entity = EffectiveProfileSwitch::class,
        parentColumns = ["id"],
        childColumns = ["referenceId"]
    )],
    indices = [
        Index("referenceId"),
        Index("timestamp"),
        Index("nightscoutId")
    ]
)
data class EffectiveProfileSwitch(
    @PrimaryKey(autoGenerate = true)
    override var id: Long = 0,
    override var version: Int = 0,
    override var dateCreated: Long = -1,
    override var isValid: Boolean = true,
    override var referenceId: Long? = null,
    @Embedded
    override var interfaceIDs_backing: InterfaceIDs? = null,
    override var timestamp: Long,
    override var utcOffset: Long = defaultUtcOffset(timestamp),
    var basalBlocks: List<Block>,
    var isfBlocks: List<Block>,
    var icBlocks: List<Block>,
    var targetBlocks: List<TargetBlock>,
    var glucoseUnit: GlucoseUnit,
    // Previous values from PS request
    var originalProfileName: String,
    var originalCustomizedName: String,
    var originalTimeshift: Long,  // [milliseconds]
    var originalPercentage: Int, // 1 ~ XXX [%]
    /**
     * Not used. An EPS has no duration: it runs until the next EPS, and how long a switch lasts is held by the
     * ProfileSwitch. Written as 0 and kept only so the schema does not change; older rows hold the old copies.
     * Drop it with the next migration that rebuilds this table.
     */
    var originalDuration: Long, // [milliseconds]
    /** Not used, see [originalDuration]. Written as [timestamp]. */
    var originalEnd: Long,
    /** ID of the ProfileSwitch that triggered this EPS (null for legacy/synced records) */
    var originalPsId: Long? = null,
    @Embedded
    var insulinConfiguration: InsulinConfiguration
) : TraceableDBEntry, DBEntryWithTime