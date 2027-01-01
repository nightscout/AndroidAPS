package app.aaps.pump.tandem.common.driver.connector.helpers

import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.tandem.common.comm.TandemDataConverter
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager
import app.aaps.pump.tandem.common.data.IDPSegmentDto
import app.aaps.pump.tandem.common.data.defs.TandemNotificationType
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.TandemPumpConnector
import app.aaps.pump.tandem.common.driver.connector.helpers.FakeProfilePump.Segment
import app.aaps.pump.tandem.common.driver.connector.helpers.TandemProfileManagement.Companion.PROFILE_A_NAME
import app.aaps.pump.tandem.common.driver.connector.helpers.TandemProfileManagement.Companion.PROFILE_B_NAME
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.StatusMessage
import com.jwoglom.pumpx2.pump.messages.request.control.CreateIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetActiveIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSegmentRequest.IDPSegmentOperation
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ProfileStatusRequest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Cases for [TandemProfileManagement.sendBasalProfile]: the setup, the write of the profile that is not active, the
 * read-back checks and the switch.
 *
 * Like [TandemProfileManagementSetupTest], the tests check the end state of the fake pump ([FakeProfilePump]) and
 * the result, not the order of the requests. The main rule: after a failure the active profile on the pump is the
 * same as before, and the next write works.
 */
class TandemProfileManagementWriteTest {

    private val aapsLogger = AAPSLoggerTest()
    private val tandemPumpUtil: TandemPumpUtil = mock()
    private val tandemPumpStatus: TandemPumpStatus = mock()
    private val tandemDataConverter: TandemDataConverter = mock()
    private val communicationManager: TandemPumpCommunicationManager = mock()
    private val connector: TandemPumpConnector = mock()
    private val profile: Profile = mock()

    private lateinit var pump: FakeProfilePump
    private lateinit var sut: TandemProfileManagement

    @BeforeEach
    fun setup() {
        pump = FakeProfilePump()
        whenever(communicationManager.sendCommand(any())).thenAnswer { pump.answer(it.getArgument(0)) }
        // Same rules as TandemPumpConnector.checkResponse: no answer, or a status that is not OK, is an error.
        whenever(connector.checkResponse(anyOrNull(), any())).thenAnswer {
            val message = it.getArgument<Message?>(0)
            val description = it.getArgument<String>(1)
            when {
                message == null                                 -> "Response for $description was null"
                message is StatusMessage && !message.isStatusOK -> "Operation was not successful on $description"
                else                                            -> null
            }
        }
        whenever(tandemPumpUtil.gson).thenReturn(Gson())
        whenever(tandemPumpStatus.tandemPumpFirmware).thenReturn(TandemPumpApiVersion.VERSION_3_8_MOBI)
        sut = TandemProfileManagement(aapsLogger, tandemPumpUtil, tandemPumpStatus, tandemDataConverter)
        sut.setupProfileManager(communicationManager, connector)
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Normal writes
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `AAPS A is active - the profile is written to AAPS B and B is made active`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        val oldA = pump.profile(PROFILE_A_NAME).segments.toList()

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.activeName()).isEqualTo(PROFILE_B_NAME)
        assertProfileHas(PROFILE_B_NAME, PROFILE_3)
        assertThat(pump.profile(PROFILE_A_NAME).segments).isEqualTo(oldA)
    }

    @Test
    fun `the next write goes to AAPS A and A is made active again`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        write(PROFILE_3)

        val result = write(PROFILE_2)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertProfileHas(PROFILE_A_NAME, PROFILE_2)
        assertProfileHas(PROFILE_B_NAME, PROFILE_3)
    }

    @Test
    fun `AAPS B is active and user profiles are on the pump - the profile is written to AAPS A`() {
        pump.withProfiles(PROFILE_B_NAME, "Night", PROFILE_A_NAME)
        val night = pump.profile("Night").segments.toList()

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertProfileHas(PROFILE_A_NAME, PROFILE_3)
        assertThat(pump.profile("Night").segments).isEqualTo(night)
    }

    @Test
    fun `the target has more segments than the new profile - the extra segments are deleted`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.profile(PROFILE_B_NAME).segments.apply {
            clear()
            addAll(listOf(0, 180, 360, 600, 900).map { Segment(it, 500, 8000, 100, 40) })
        }

        val result = write(PROFILE_2)

        assertThat(result.isSuccess).isTrue()
        assertProfileHas(PROFILE_B_NAME, PROFILE_2)
    }

    @Test
    fun `a flat profile - only segment 0 of the target is changed`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        val result = write(seg(0, 650))

        assertThat(result.isSuccess).isTrue()
        assertProfileHas(PROFILE_B_NAME, listOf(seg(0, 650)))
        val segmentWrites = pump.sent.filterIsInstance<SetIDPSegmentRequest>()
        assertThat(segmentWrites).hasSize(1)
        assertThat(segmentWrites.single().operation).isEqualTo(IDPSegmentOperation.MODIFY_SEGMENT_ID)
    }

    @Test
    fun `16 segments - the most the pump holds - are written`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        val segments = (0 until 16).map { seg(it * 90, 500 + it * 50) }

        val result = write(*segments.toTypedArray())

        assertThat(result.isSuccess).isTrue()
        assertProfileHas(PROFILE_B_NAME, segments)
    }

    @Test
    fun `every new segment is sent with segment index 0, so the pump adds it as the next one`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        write(PROFILE_3)

        val creates = pump.sent.filterIsInstance<SetIDPSegmentRequest>().filter { it.operation == IDPSegmentOperation.CREATE_SEGMENT }
        assertThat(creates).hasSize(2)
        assertThat(creates.map { it.segmentIndex }).containsExactly(0, 0)
    }

    @Test
    fun `the segments are sent with the slot and idpId of the target`() {
        pump.withProfiles(PROFILE_A_NAME, "Night", PROFILE_B_NAME)

        write(PROFILE_3)

        val idB = pump.idOf(PROFILE_B_NAME)
        val writes = pump.sent.filterIsInstance<SetIDPSegmentRequest>()
        assertThat(writes.map { it.idpId }.distinct()).containsExactly(idB)
        assertThat(writes.map { it.profileIndex }.distinct()).containsExactly(2)
    }

    // ----------------------------------------------------------------------------------------------------------------
    // New profiles (newScenario)
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `empty pump - AAPS A and AAPS B are made, the profile is written to the one that is not active and it is made active`() {
        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME)
        assertProfileHas(pump.activeName()!!, PROFILE_3)
        assertThat(pump.sent.filterIsInstance<CreateIDPRequest>()).hasSize(2)
    }

    @Test
    fun `one profile - AAPS B is made and written, the old profile is renamed and not changed`() {
        pump.withProfiles("Default")
        val oldSegments = pump.profile("Default").segments.toList()

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.names()).containsExactly(PROFILE_B_NAME, PROFILE_A_NAME).inOrder()
        assertProfileHas(PROFILE_B_NAME, PROFILE_3)
        assertThat(pump.profile(PROFILE_A_NAME).segments).isEqualTo(oldSegments)
    }

    @Test
    fun `new profile - segment 0 comes from the create and is not written again`() {
        pump.withProfiles("Default")

        write(PROFILE_3)

        val writes = pump.sent.filterIsInstance<SetIDPSegmentRequest>()
        assertThat(writes.map { it.operation }).containsExactly(IDPSegmentOperation.CREATE_SEGMENT, IDPSegmentOperation.CREATE_SEGMENT)
        assertThat(writes.map { it.profileStartTime }).containsExactly(PROFILE_3[1].profileStartTime, PROFILE_3[2].profileStartTime).inOrder()
    }

    @Test
    fun `new profile with a flat profile - nothing more is written after the create`() {
        pump.withProfiles("Default")

        val result = write(seg(0, 700))

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.sent.filterIsInstance<SetIDPSegmentRequest>()).isEmpty()
        assertProfileHas(PROFILE_B_NAME, listOf(seg(0, 700)))
        assertThat(pump.activeName()).isEqualTo(PROFILE_B_NAME)
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Profile settings
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `the insulin duration of the target is changed to the one of the profile`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.profile(PROFILE_B_NAME).insulinDuration = 240

        val result = write(*PROFILE_2.map { it.withInsulinDuration(360) }.toTypedArray())

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.profile(PROFILE_B_NAME).insulinDuration).isEqualTo(360)
    }

    @Test
    fun `carb entry on the target is turned off`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.profile(PROFILE_B_NAME).carbEntry = true

        val result = write(PROFILE_2)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.profile(PROFILE_B_NAME).carbEntry).isFalse()
    }

    @Test
    fun `settings that are already right are not written`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        write(PROFILE_2)

        assertThat(pump.sent.filterIsInstance<SetIDPSettingsRequest>()).isEmpty()
    }

    @Test
    fun `the pump refuses the settings - the write fails, no segment is changed and A stays active`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.profile(PROFILE_B_NAME).insulinDuration = 240
        val oldB = pump.profile(PROFILE_B_NAME).segments.toList()
        pump.refuse = SetIDPSettingsRequest::class.java

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).isNotNull()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertThat(pump.profile(PROFILE_B_NAME).segments).isEqualTo(oldB)
        assertThat(pump.sent.filterIsInstance<SetIDPSegmentRequest>()).isEmpty()
    }

    @Test
    fun `the pump keeps the old insulin duration - the read-back finds it and there is no switch`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.profile(PROFILE_B_NAME).insulinDuration = 240
        // The pump says OK, but does not change the value.
        pump.ignoreSettings = true

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).contains("Insulin duration")
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertThat(pump.sent.filterIsInstance<SetActiveIDPRequest>()).isEmpty()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Checks before anything is sent
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `more than 16 segments - nothing is sent and the user gets a notification`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        val result = write(*(0 until 17).map { seg(it * 60, 800) }.toTypedArray())

        assertThat(result.isSuccess).isFalse()
        assertThat(pump.sent).isEmpty()
        verify(tandemPumpUtil).sendNotification(TandemNotificationType.TandemBasalProfileError)
    }

    @Test
    fun `the first segment does not start at midnight - nothing is sent`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        val result = write(seg(30, 800), seg(360, 900))

        assertThat(result.isSuccess).isFalse()
        assertThat(pump.sent).isEmpty()
    }

    @Test
    fun `segments not in order - nothing is sent`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        val result = write(seg(0, 800), seg(600, 900), seg(360, 700))

        assertThat(result.isSuccess).isFalse()
        assertThat(pump.sent).isEmpty()
    }

    @Test
    fun `no segments - nothing is sent and nothing breaks`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        val result = write()

        assertThat(result.isSuccess).isFalse()
        assertThat(pump.sent).isEmpty()
    }

    @Test
    fun `not a Mobi - nothing is sent`() {
        whenever(tandemPumpStatus.tandemPumpFirmware).thenReturn(TandemPumpApiVersion.VERSION_3_4)
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(pump.sent).isEmpty()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Failures during the write: the active profile stays as it was
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `the pump refuses a new segment - the write fails and A stays active and unchanged`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        val oldA = pump.profile(PROFILE_A_NAME).segments.toList()
        pump.refuse = SetIDPSegmentRequest::class.java
        pump.refuseAfter = 2 // segment 0 and the first new segment are OK

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).isNotNull()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertThat(pump.profile(PROFILE_A_NAME).segments).isEqualTo(oldA)
        assertThat(pump.sent.filterIsInstance<SetActiveIDPRequest>()).isEmpty()
    }

    @Test
    fun `the pump refuses the delete of an old segment - the write fails and A stays active`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.profile(PROFILE_B_NAME).segments.add(Segment(600, 500, 8000, 100, 40))
        pump.refuse = SetIDPSegmentRequest::class.java

        val result = write(PROFILE_2)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).contains("delete")
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertThat(pump.sent.filterIsInstance<SetActiveIDPRequest>()).isEmpty()
    }

    @Test
    fun `no answer to a segment write - the write fails and A stays active`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.noAnswerTo = SetIDPSegmentRequest::class.java

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
    }

    @Test
    fun `no answer to a segment read - the write fails and A stays active`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.noAnswerTo = IDPSegmentRequest::class.java

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
    }

    @Test
    fun `the pump stores another basal - the read-back finds it and there is no switch`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.basalOffsetOnWrite = 5

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).contains("mismatch")
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertThat(pump.sent.filterIsInstance<SetActiveIDPRequest>()).isEmpty()
    }

    @Test
    fun `after a failed write the next write is complete and correct`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.refuse = SetIDPSegmentRequest::class.java
        pump.refuseAfter = 2
        write(PROFILE_3)
        pump.refuse = null

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.activeName()).isEqualTo(PROFILE_B_NAME)
        assertProfileHas(PROFILE_B_NAME, PROFILE_3)
    }

    @Test
    fun `one profile - the write fails after B was made - the next write finishes B and makes it active`() {
        pump.withProfiles("Default")
        pump.refuse = SetIDPSegmentRequest::class.java
        write(PROFILE_3)
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        pump.refuse = null

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.activeName()).isEqualTo(PROFILE_B_NAME)
        assertProfileHas(PROFILE_B_NAME, PROFILE_3)
    }

    // ----------------------------------------------------------------------------------------------------------------
    // The switch
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `the pump refuses the switch - the write fails, A stays active and the next write switches`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.refuse = SetActiveIDPRequest::class.java

        val failed = write(PROFILE_3)

        assertThat(failed.isSuccess).isFalse()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)

        pump.refuse = null
        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.activeName()).isEqualTo(PROFILE_B_NAME)
        assertProfileHas(PROFILE_B_NAME, PROFILE_3)
    }

    @Test
    fun `the switch is done but its answer is lost - the write fails, and the next write goes to A`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.answerLostFor = SetActiveIDPRequest::class.java

        val failed = write(PROFILE_3)

        assertThat(failed.isSuccess).isFalse()
        assertThat(pump.activeName()).isEqualTo(PROFILE_B_NAME) // the pump did switch

        pump.answerLostFor = null
        val result = write(PROFILE_2)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertProfileHas(PROFILE_A_NAME, PROFILE_2)
        assertProfileHas(PROFILE_B_NAME, PROFILE_3)
    }

    @Test
    fun `the status read after the switch fails - the write fails`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.noAnswerToAfterSwitch = true

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // More failures (coverage): each one keeps the active profile
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `no answer to the first status read - the setup fails and nothing is written`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.noAnswerTo = ProfileStatusRequest::class.java

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).isNotNull()
        assertThat(pump.sent.filterIsInstance<SetIDPSegmentRequest>()).isEmpty()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
    }

    @Test
    fun `the pump takes the insulin duration but refuses the carb entry change - the write fails`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.profile(PROFILE_B_NAME).insulinDuration = 240
        pump.profile(PROFILE_B_NAME).carbEntry = true
        pump.refuse = SetIDPSettingsRequest::class.java
        pump.refuseAfter = 1

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(pump.profile(PROFILE_B_NAME).carbEntry).isTrue()
        assertThat(pump.sent.filterIsInstance<SetIDPSegmentRequest>()).isEmpty()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
    }

    @Test
    fun `a segment starts after the end of the day - nothing is sent`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        val result = write(seg(0, 800), seg(1500, 900))

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).contains("invalid segment start time")
        assertThat(pump.sent).isEmpty()
    }

    @Test
    fun `the pump says OK to the switch but does not switch - the write fails and the next write switches`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.ignoreSwitch = true

        val failed = write(PROFILE_3)

        assertThat(failed.isSuccess).isFalse()
        assertThat(failed.errorDescription).contains("Slot0")
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)

        pump.ignoreSwitch = false
        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isTrue()
        assertThat(pump.activeName()).isEqualTo(PROFILE_B_NAME)
        assertProfileHas(PROFILE_B_NAME, PROFILE_3)
    }

    // ----------------------------------------------------------------------------------------------------------------
    // The target in slot 3, 4 or 5: AAPS B comes after the user profiles
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `AAPS B in slot 3 - the profile is written to slot 3 and B is made active`() {
        assertWriteToTargetInSlot(3)
    }

    @Test
    fun `AAPS B in slot 4 - the profile is written to slot 4 and B is made active`() {
        assertWriteToTargetInSlot(4)
    }

    @Test
    fun `AAPS B in slot 5 - the profile is written to slot 5 and B is made active`() {
        assertWriteToTargetInSlot(5)
    }

    /** AAPS A is active in slot 0, user profiles fill the slots between, AAPS B is in [slot]. */
    private fun assertWriteToTargetInSlot(slot: Int) {
        val userProfiles = (1 until slot).map { "User $it" }
        pump.withProfiles(PROFILE_A_NAME, *userProfiles.toTypedArray(), PROFILE_B_NAME)
        assertThat(pump.slotOf(PROFILE_B_NAME)).isEqualTo(slot)
        val idB = pump.idOf(PROFILE_B_NAME)
        val userSegments = userProfiles.map { pump.profile(it).segments.toList() }

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isTrue()
        val segmentWrites = pump.sent.filterIsInstance<SetIDPSegmentRequest>()
        assertThat(segmentWrites).isNotEmpty()
        assertThat(segmentWrites.map { it.profileIndex }.distinct()).containsExactly(slot)
        assertThat(segmentWrites.map { it.idpId }.distinct()).containsExactly(idB)
        assertThat(pump.sent.filterIsInstance<SetActiveIDPRequest>().single().profileIndex).isEqualTo(slot)
        assertThat(pump.activeName()).isEqualTo(PROFILE_B_NAME)
        assertProfileHas(PROFILE_B_NAME, PROFILE_3)
        assertThat(userProfiles.map { pump.profile(it).segments }).isEqualTo(userSegments)
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Wrong or missing answers in the reads of the target (what a real pump could send)
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `no answer to the settings read of the target - the write fails before any change`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.noAnswerTo = IDPSettingsRequest::class.java
        pump.noAnswerAfter = 2 // the setup reads the names of both profiles

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(pump.sent.filterIsInstance<SetIDPSegmentRequest>()).isEmpty()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
    }

    @Test
    fun `a segment answer has the wrong segment index - the write fails before any change`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.wrongSegmentIndex = true

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).contains("Invalid segment")
        assertThat(pump.sent.filterIsInstance<SetIDPSegmentRequest>()).isEmpty()
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
    }

    @Test
    fun `the pump says OK to the deletes but keeps the segments - the read-back finds it and there is no switch`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.profile(PROFILE_B_NAME).segments.apply {
            clear()
            addAll(listOf(0, 180, 600, 900).map { Segment(it, 500, 8000, 100, 40) })
        }
        pump.ignoreDelete = true

        val result = write(PROFILE_2)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).contains("count mismatch")
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertThat(pump.sent.filterIsInstance<SetActiveIDPRequest>()).isEmpty()
    }

    @Test
    fun `no answer to the status read of the read-back - the write fails and there is no switch`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.noAnswerTo = ProfileStatusRequest::class.java
        pump.noAnswerAfter = 2 // the setup and the read of the target

        val result = write(PROFILE_3)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorDescription).contains("profile status")
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertThat(pump.sent.filterIsInstance<SetActiveIDPRequest>()).isEmpty()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Helpers
    // ----------------------------------------------------------------------------------------------------------------

    private fun write(vararg segments: IDPSegmentDto): DataCommandResponse<Boolean?> = write(segments.toList())

    private fun write(segments: List<IDPSegmentDto>): DataCommandResponse<Boolean?> {
        whenever(tandemDataConverter.getIDPSegmentsFromProfile(profile)).thenReturn(segments)
        return sut.sendBasalProfile(profile)
    }

    private fun assertProfileHas(name: String, expected: List<IDPSegmentDto>) {
        assertThat(pump.profile(name).segments).containsExactlyElementsIn(
            expected.map { Segment(it.profileStartTime, it.profileBasalRate, it.profileCarbRatio, it.profileTargetBG, it.profileISF) }
        ).inOrder()
    }

    private fun IDPSegmentDto.withInsulinDuration(minutes: Int): IDPSegmentDto = also { it.profileInsulinDuration = minutes }

    companion object {

        fun seg(start: Int, basal: Int, carbRatio: Long = 10000, target: Int = 110, isf: Int = 50): IDPSegmentDto =
            IDPSegmentDto().apply {
                profileStartTime = start
                profileBasalRate = basal
                profileCarbRatio = carbRatio
                profileTargetBG = target
                profileISF = isf
                profileInsulinDuration = FakeProfilePump.DEFAULT_INSULIN_DURATION
            }

        val PROFILE_2: List<IDPSegmentDto> get() = listOf(seg(0, 800, 12000, 100, 45), seg(420, 950, 9000, 110, 40))
        val PROFILE_3: List<IDPSegmentDto> get() = listOf(seg(0, 700), seg(360, 1100, 8000), seg(1200, 600, 11000, 120, 55))
    }
}
