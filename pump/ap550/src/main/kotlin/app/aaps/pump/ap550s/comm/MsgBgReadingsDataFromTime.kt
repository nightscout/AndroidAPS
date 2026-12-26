package app.aaps.pump.ap550s.comm

import app.aaps.core.data.time.T
// import info.nightscout.androidaps.db.BgReading
import app.aaps.core.interfaces.logging.LTag
// import info.nightscout.androidaps.utils.T
import org.spongycastle.util.Integers
import java.util.*
import kotlin.math.PI
import kotlin.math.sin

class MsgBgReadingsDataFromTime(
    deps: Ap550MessageDeps,
    time: Long,
    value: Double
) : MessageBase(deps) {

    private val MILLS_TO_THE_PAST = T.hours(12).msecs()

    init {
        setCommand(0xFF01)
        addParamDateTimeReversedBG(time)
        /*if (value == 0.0) {
            val bgReadingsList: List<BgReading> = databaseHelper.getAllBgreadingsDataFromTime(time - MILLS_TO_THE_PAST, false)
            for (bgReading in bgReadingsList) {
                aapsLogger.debug(LTag.PUMPCOMM, "bgReading = " + bgReading.value)
            }
            val bg: Int = bg()
            addParamInt(bg)
        } else {*/
            addParamInt((value * 10).toInt())
        /*}*/
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "bg is received")
    }

    fun bg(): Int {
        val min = 70
        val max = 190

        val cal = GregorianCalendar()
        val currentMinute = cal.get(Calendar.MINUTE) + (cal.get(Calendar.HOUR_OF_DAY) % 2) * 60
        val bgMgdl = min + ((max - min) + (max - min) * sin(currentMinute / 120.0 * 2 * PI)) / 2
        return (bgMgdl * 10).toInt()
    }

}