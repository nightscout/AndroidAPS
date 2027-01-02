package app.aaps.pump.tandem.common.events

import app.aaps.core.interfaces.rx.events.Event
import com.jwoglom.pumpx2.pump.messages.response.control.StopTempRateResponse

class EventTBRCancelled(var stopTempRateResponse: StopTempRateResponse): Event()