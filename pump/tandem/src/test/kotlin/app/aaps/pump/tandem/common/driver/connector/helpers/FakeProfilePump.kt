package app.aaps.pump.tandem.common.driver.connector.helpers

import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.CreateIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.DeleteIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RenameIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetActiveIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSegmentRequest.IDPSegmentOperation
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ProfileStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.control.CreateIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.DeleteIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RenameIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetActiveIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ProfileStatusResponse

/**
 * A pump that keeps its profiles in a list, for the tests of [TandemProfileManagement]. Slot 0 is the active profile,
 * as on the real pump.
 *
 * UNVERIFIED: the real pump may number new idpIds in another way, and may answer a refused request with an
 * ErrorResponse in place of a status that is not OK. The rules "slot 0 is active", "the active profile cannot be
 * deleted" and "6 profiles at most" are from the Tandem pump manual and pumpX2, not from a capture.
 *
 * From the user (2026-12-27): a new profile is added at the end and does not become active. A CREATE_SEGMENT with
 * segment index 0 adds the segment as the next one. The segment rules (16 at most, no two with the same start, the
 * last one cannot be deleted, the slot must match the idpId) are the same as in `TandemPumpEmulator.setSegment`.
 */
class FakeProfilePump {

    data class Segment(val start: Int, val basal: Int, val carbRatio: Long, val target: Int, val isf: Int)

    data class Idp(
        val id: Int,
        var name: String,
        val segments: MutableList<Segment> = mutableListOf(DEFAULT_SEGMENT),
        var insulinDuration: Int = DEFAULT_INSULIN_DURATION,
        var carbEntry: Boolean = false
    )

    private val slots = mutableListOf<Idp>()
    private var nextId = 1
    val sent = mutableListOf<Message>()

    /** No answer (null) to this request type. */
    var noAnswerTo: Class<out Message>? = null

    /** How many requests of the [noAnswerTo] type are still answered before the answers stop. */
    var noAnswerAfter = 0

    /** The pump carries out this request type, but the answer is lost (null). */
    var answerLostFor: Class<out Message>? = null

    /** A status that is not OK to this request type. */
    var refuse: Class<out Message>? = null

    /** How many requests of the [refuse] type are still answered OK before the refusals start. */
    var refuseAfter = 0

    /** The pump stores each written basal with this offset, as a pump that rounds the value would. */
    var basalOffsetOnWrite = 0

    /** The pump answers OK to a settings change, but keeps the old value. */
    var ignoreSettings = false

    /** The pump answers OK to a switch, but the old profile stays active. */
    var ignoreSwitch = false

    /** The pump answers OK to a segment delete, but keeps the segment. */
    var ignoreDelete = false

    /** The pump answers a segment read with the next segment index in the answer, as a pump with a fault could. */
    var wrongSegmentIndex = false

    /** After a switch to another profile, the pump gives no answer to the status read. */
    var noAnswerToAfterSwitch = false
    private var switchDone = false

    fun withProfiles(vararg names: String) {
        names.forEach { slots.add(Idp(nextId++, it)) }
    }

    fun profile(name: String): Idp = slots.single { it.name == name }

    fun names(): List<String> = slots.map { it.name }
    fun activeName(): String? = slots.firstOrNull()?.name
    fun idsOf(name: String): List<Int> = slots.filter { it.name == name }.map { it.id }
    fun idOf(name: String): Int = idsOf(name).single()
    fun slotOf(name: String): Int = slots.indexOfFirst { it.name == name }
    fun slotOfId(id: Int): Int = slots.indexOfFirst { it.id == id }

    /** The requests that changed the pump profiles (not the segments or settings). */
    fun changes(): List<Message> =
        sent.filter { it is RenameIDPRequest || it is DeleteIDPRequest || it is CreateIDPRequest || it is SetActiveIDPRequest }

    fun clearLog() = sent.clear()

    /** The user makes a profile active in ControlX2 or on the pump. */
    fun activateOutsideAaps(name: String) {
        val idp = profile(name)
        slots.remove(idp)
        slots.add(0, idp)
    }

    /** The user deletes a profile in ControlX2 or on the pump, while AAPS does not run. */
    fun removeOutsideAaps(name: String) {
        slots.removeAll { it.name == name }
    }

    private fun isNotAnswered(request: Message): Boolean {
        if (noAnswerTo?.isInstance(request) != true) return false
        if (noAnswerAfter > 0) {
            noAnswerAfter--
            return false
        }
        return true
    }

    private fun isRefused(request: Message): Boolean {
        if (refuse?.isInstance(request) != true) return false
        if (refuseAfter > 0) {
            refuseAfter--
            return false
        }
        return true
    }

    fun answer(request: Message): Message? {
        sent.add(request)
        if (isNotAnswered(request)) return null
        if (noAnswerToAfterSwitch && switchDone && request is ProfileStatusRequest) return null
        val refused = isRefused(request)
        val answer = when (request) {
            is ProfileStatusRequest   -> ProfileStatusResponse(
                slots.size, slotId(0), slotId(1), slotId(2), slotId(3), slotId(4), slotId(5), 0
            )

            is IDPSettingsRequest     -> slots.find { it.id == request.idpId }
                ?.let { IDPSettingsResponse(it.id, it.name, it.segments.size, it.insulinDuration, 0, it.carbEntry) }

            is IDPSegmentRequest      -> slots.find { it.id == request.idpId }?.segments?.getOrNull(request.segmentIndex)
                ?.let {
                    val index = if (wrongSegmentIndex) request.segmentIndex + 1 else request.segmentIndex
                    IDPSegmentResponse(request.idpId, index, it.start, it.basal, it.carbRatio, it.target, it.isf, STATUS_ID)
                }

            is RenameIDPRequest       -> {
                val idp = slots.find { it.id == request.idpId }
                if (refused || idp == null) RenameIDPResponse(1, slots.size)
                else {
                    idp.name = request.profileName
                    RenameIDPResponse(0, slots.size)
                }
            }

            is DeleteIDPRequest       -> {
                val index = slots.indexOfFirst { it.id == request.idpId }
                if (refused || index <= 0) DeleteIDPResponse(1, request.idpId)
                else {
                    slots.removeAt(index)
                    DeleteIDPResponse(0, request.idpId)
                }
            }

            is CreateIDPRequest       -> {
                if (refused || slots.size >= MAX_PROFILES) CreateIDPResponse(1, 0)
                else {
                    val first = Segment(
                        0, request.firstSegmentProfileBasalRate, request.firstSegmentProfileCarbRatio.toLong(),
                        request.firstSegmentProfileTargetBG, request.firstSegmentProfileISF
                    )
                    val idp = Idp(
                        nextId++, request.profileName, mutableListOf(first),
                        request.profileInsulinDuration, request.profileCarbEntry != 0
                    )
                    slots.add(idp)
                    CreateIDPResponse(0, idp.id)
                }
            }

            is SetActiveIDPRequest    -> {
                val idp = slots.find { it.id == request.idpId }
                if (refused || idp == null) SetActiveIDPResponse(1)
                else if (ignoreSwitch) SetActiveIDPResponse(0)
                else {
                    slots.remove(idp)
                    slots.add(0, idp)
                    switchDone = true
                    SetActiveIDPResponse(0)
                }
            }

            is SetIDPSettingsRequest  -> {
                val idp = profileInSlot(request.idpId, request.profileIndex)
                if (refused || idp == null) SetIDPSettingsResponse(1)
                else if (ignoreSettings) SetIDPSettingsResponse(0)
                else {
                    when (request.changeType) {
                        SetIDPSettingsRequest.ChangeType.CHANGE_INSULIN_DURATION -> idp.insulinDuration = request.profileInsulinDuration
                        SetIDPSettingsRequest.ChangeType.CHANGE_CARB_ENTRY       -> idp.carbEntry = request.profileCarbEntry != 0
                        null                                                     -> {}
                    }
                    SetIDPSettingsResponse(0)
                }
            }

            is SetIDPSegmentRequest   -> {
                val idp = profileInSlot(request.idpId, request.profileIndex)
                val done = !refused && idp != null && changeSegment(idp.segments, request)
                SetIDPSegmentResponse(byteArrayOf(if (done) 0 else 1, request.idpId.toByte()))
            }

            else                      -> null
        }
        return if (answerLostFor?.isInstance(request) == true) null else answer
    }

    private fun changeSegment(segments: MutableList<Segment>, request: SetIDPSegmentRequest): Boolean {
        val segment = Segment(
            request.profileStartTime, request.profileBasalRate + basalOffsetOnWrite, request.profileCarbRatio,
            request.profileTargetBG, request.profileISF
        )
        val index = request.segmentIndex
        return when (request.operation) {
            IDPSegmentOperation.MODIFY_SEGMENT_ID -> index in segments.indices && segments.set(index, segment) != null
            IDPSegmentOperation.CREATE_SEGMENT    -> when {
                segments.size >= MAX_SEGMENTS || segments.any { it.start == segment.start } -> false
                index == 0                                                                  -> segments.add(segment)
                index in 1..segments.size                                                   -> {
                    segments.add(index, segment)
                    true
                }

                else                                                                        -> false
            }

            IDPSegmentOperation.DELETE_SEGMENT_ID -> when {
                index !in segments.indices || segments.size <= 1 -> false
                ignoreDelete                                    -> true
                else                                            -> segments.removeAt(index) != null
            }
            null                                  -> false
        }
    }

    /** The profile with this idpId, only if it is in this slot. The real pump wants both to match. */
    private fun profileInSlot(idpId: Int, slot: Int): Idp? = slots.getOrNull(slot)?.takeIf { it.id == idpId }

    private fun slotId(index: Int): Int = slots.getOrNull(index)?.id ?: -1

    companion object {

        const val MAX_PROFILES = 6
        const val MAX_SEGMENTS = 16
        const val DEFAULT_INSULIN_DURATION = 300
        const val STATUS_ID = 31
        val DEFAULT_SEGMENT = Segment(0, 1000, 10000, 110, 50)
    }
}
