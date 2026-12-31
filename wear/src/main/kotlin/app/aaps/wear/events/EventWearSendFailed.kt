package app.aaps.wear.events

import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.rx.weardata.EventData

/**
 * A request or a ✓ of the wearer did not leave the watch: no phone is known, or the system refused the message.
 * The phone did not get [payload].
 */
class EventWearSendFailed(val payload: EventData) : Event()
