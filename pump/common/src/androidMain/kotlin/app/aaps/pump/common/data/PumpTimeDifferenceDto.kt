package app.aaps.pump.common.data

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import com.google.gson.Gson
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * Created by andy on 28/05/2021.
 */
class PumpTimeDifferenceDto(
    var localDeviceTime: LocalDateTime,
    var pumpTime: LocalDateTime
) {

    var timeDifference = 0

    fun calculateDifference() {
        val differenceSeconds = (
            localDeviceTime.toInstant(TimeZone.UTC) -
                pumpTime.toInstant(TimeZone.UTC)
            ).absoluteValue.inWholeSeconds
        timeDifference = differenceSeconds.toInt()
    }

    fun displayTime(gson: Gson, aapsLogger: AAPSLogger) {

        val gsonTime = gson.toJson(this)

        aapsLogger.info(LTag.PUMP, "PumpTimeDifference: ${gsonTime}")

    }

    init {
        calculateDifference()
    }
}