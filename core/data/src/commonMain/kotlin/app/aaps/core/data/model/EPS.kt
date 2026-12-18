package app.aaps.core.data.model

import app.aaps.core.data.model.data.Block
import app.aaps.core.data.model.data.TargetBlock
import app.aaps.core.data.time.systemUtcOffsetAt

/**
 * Effective profile switch: the profile the pump really runs, from [timestamp] until the next EPS. It has no
 * duration. How long a switch lasts belongs to the request, the [PS], and only there: a copy here would go stale
 * when the PS changes, for example when a scene is made longer.
 */
data class EPS(
    override var id: Long = 0,
    override var version: Int = 0,
    override var dateCreated: Long = -1,
    override var isValid: Boolean = true,
    override var referenceId: Long? = null,
    override var ids: IDs = IDs(),
    override var timestamp: Long,
    var utcOffset: Long = systemUtcOffsetAt(timestamp),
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
    /** ID of the ProfileSwitch that triggered this EPS (null for legacy/synced records) */
    var originalPsId: Long? = null,
    /** Applied insulin configuration */
    var iCfg: ICfg
) : HasIDs, TimeStamped {

    fun contentEqualsTo(other: EPS): Boolean =
        isValid == other.isValid &&
            timestamp == other.timestamp &&
            utcOffset == other.utcOffset &&
            basalBlocks == other.basalBlocks &&
            isfBlocks == other.isfBlocks &&
            icBlocks == other.icBlocks &&
            targetBlocks == other.targetBlocks &&
            glucoseUnit == other.glucoseUnit &&
            originalProfileName == other.originalProfileName &&
            originalCustomizedName == other.originalCustomizedName &&
            originalTimeshift == other.originalTimeshift &&
            originalPercentage == other.originalPercentage &&
            originalPsId == other.originalPsId &&
            iCfg == other.iCfg

    fun onlyNsIdAdded(previous: EPS): Boolean =
        previous.id != id &&
            contentEqualsTo(previous) &&
            previous.ids.nightscoutId == null &&
            ids.nightscoutId != null

    companion object
}