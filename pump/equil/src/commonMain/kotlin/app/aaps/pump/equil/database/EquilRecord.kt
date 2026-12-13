package app.aaps.pump.equil.database

import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.equil.manager.OrNullSerializer
import kotlinx.serialization.Serializable

sealed class EquilRecord

/** Also part of the saved pump state, see `equilStateJson`. */
@Serializable
data class EquilBolusRecord(val amount: Double, val bolusType: BolusType, var startTime: Long) : EquilRecord()

/** Also part of the saved pump state, see `equilStateJson`. */
@Serializable
data class EquilTempBasalRecord(val duration: Int, val rate: Double, var startTime: Long) : EquilRecord()

data class EquilBasalValuesRecord(val segments: List<Profile.ProfileValue>) : EquilRecord()
enum class ResolvedResult { NONE, SUCCESS, FAILURE, CONNECT_ERROR, NOT_FOUNT }
enum class BolusType { DEFAULT, SMB; }

/** The bolus of the saved pump state, null when it cannot be read. */
object BolusRecordOrNull : OrNullSerializer<EquilBolusRecord>(EquilBolusRecord.serializer())

/** The temp basal of the saved pump state, null when it cannot be read. */
object TempBasalRecordOrNull : OrNullSerializer<EquilTempBasalRecord>(EquilTempBasalRecord.serializer())
