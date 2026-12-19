package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550BooleanNonKey
import app.aaps.core.interfaces.pump.Pump
import app.aaps.pump.ap550s.R
import java.util.*
import kotlin.math.abs

class MsgGetBumpBasal(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x3303)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "收到获取泵基础率的恢复")
        // Parse the frame synchronously; the profile lookup below is suspend and runs off the
        // BLE callback thread.
        val rates = DoubleArray(48) { index -> intFromBuffReverse(bytes, index * 2, 2) / 1000.0 }
        launchSync {
            val runningProfile = profileFunction.getProfile()
            if (runningProfile != null) {
                for (index in 0 until 48) {
                    val rate = rates[index]
                    val profilerate = runningProfile.getBasalTimeFromMidnight(index / 2 * 60 * 60)
                    if (abs(rate - profilerate) > ap550PumpPlugin.pumpDescription.basalStep) {
                        aapsLogger.debug(LTag.PUMPCOMM,
                            "Basal rate mismatch: pump: $rate profile: $profilerate"
                        )
                        preferences.put(Ap550BooleanNonKey.IsBasalSame, false)
                        break
                    }
                    aapsLogger.debug(LTag.PUMPCOMM,
                        "Basal rate match: pump: $rate profile: $profilerate"
                    )
                }
            }
        }
    }
}
