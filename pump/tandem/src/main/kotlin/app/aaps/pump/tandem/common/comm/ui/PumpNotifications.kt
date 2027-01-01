package app.aaps.pump.tandem.common.comm.ui

import com.jwoglom.pumpx2.pump.messages.models.NotificationBundle
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HighestAamResponse

/**
 * What the user can dismiss before an action goes on. Without a malfunction: nobody can dismiss it, so a dialog that
 * waits for that would never close.
 */
fun NotificationBundle.thatCanBeDismissed(): List<Any> = get().filterNot { it is HighestAamResponse }
