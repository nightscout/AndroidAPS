package app.aaps.pump.tandem.common.driver.connector.helpers

import app.aaps.pump.tandem.common.comm.TandemDataConverter
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager
import app.aaps.pump.tandem.common.data.IDPSegmentDto
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.TandemPumpConnector
import app.aaps.pump.tandem.common.driver.connector.helpers.TandemProfileManagement.Companion.PROFILE_A_NAME
import app.aaps.pump.tandem.common.driver.connector.helpers.TandemProfileManagement.Companion.PROFILE_B_NAME
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.StatusMessage
import com.jwoglom.pumpx2.pump.messages.request.control.CreateIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.DeleteIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RenameIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetActiveIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ProfileStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.control.CreateIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.DeleteIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ProfileStatusResponse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * Cases for [TandemProfileManagement.readPumpProfilesStatusAndSetupPumpIfNeeded].
 *
 * The tests do not check which requests the method sends, or in which order. They check the end state of a fake pump
 * ([FakeProfilePump]) and the [TandemProfileManagement.PumpProfilesStatus] that the method makes. So they stay valid
 * when the implementation changes.
 *
 * Rules of the user (2026-12-22):
 * - All profiles of the user are kept. A second AAPS A or AAPS B is renamed to `IdpId_<id>`.
 * - After the setup both AAPS A and AAPS B are on the pump.
 * - Profiles cannot change while AAPS runs. A change made outside AAPS is fixed by the full setup at the next AAPS start.
 * - When neither AAPS profile is active, either one can be the target.
 */
class TandemProfileManagementSetupTest {

    private val aapsLogger = AAPSLoggerTest()
    private val tandemPumpUtil: TandemPumpUtil = mock()
    private val tandemPumpStatus: TandemPumpStatus = mock()
    private val tandemDataConverter: TandemDataConverter = mock()
    private val communicationManager: TandemPumpCommunicationManager = mock()
    private val connector: TandemPumpConnector = mock()

    private lateinit var pump: FakeProfilePump
    private lateinit var sut: TandemProfileManagement

    private val zeroSegment = IDPSegmentDto().apply {
        profileStartTime = 0
        profileBasalRate = 800
        profileCarbRatio = 10000
        profileTargetBG = 110
        profileISF = 50
        profileInsulinDuration = 300
    }

    @BeforeEach
    fun setup() {
        pump = FakeProfilePump()
        whenever(communicationManager.sendCommand(any())).thenAnswer { pump.answer(it.getArgument(0)) }
        // Same rules as TandemPumpConnector.checkResponse: no answer, or a status that is not OK, is an error.
        whenever(connector.checkResponse(anyOrNull(), any())).thenAnswer {
            val message = it.getArgument<Message?>(0)
            val description = it.getArgument<String>(1)
            when {
                message == null                                  -> "Response for $description was null"
                message is StatusMessage && !message.isStatusOK  -> "Operation was not successful on $description"
                else                                             -> null
            }
        }
        sut = newManagement()
    }

    /** A new object is the same as an AAPS start: pumpProfilesStatusGlobal is null. */
    private fun newManagement(): TandemProfileManagement =
        TandemProfileManagement(aapsLogger, tandemPumpUtil, tandemPumpStatus, tandemDataConverter, mock()).apply {
            setupProfileManager(communicationManager, connector)
        }

    // ----------------------------------------------------------------------------------------------------------------
    // The fake pump itself, so that a failure is not a fault of the fake.
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `fake pump - the active profile is always in slot 0`() {
        pump.withProfiles("Default", "Sport")
        val sport = pump.idOf("Sport")

        pump.answer(SetActiveIDPRequest(sport, 1))

        assertThat(pump.names()).containsExactly("Sport", "Default").inOrder()
        assertThat((pump.answer(ProfileStatusRequest()) as ProfileStatusResponse).idpSlot0Id).isEqualTo(sport)
    }

    @Test
    fun `fake pump - the active profile cannot be deleted`() {
        pump.withProfiles("Default", "Sport")

        val answer = pump.answer(DeleteIDPRequest(pump.idOf("Default"), 0)) as DeleteIDPResponse

        assertThat(answer.isStatusOK).isFalse()
        assertThat(pump.names()).containsExactly("Default", "Sport").inOrder()
    }

    @Test
    fun `fake pump - a new profile goes to the end and the pump holds 6 at most`() {
        pump.withProfiles("P1", "P2", "P3", "P4", "P5")

        val sixth = pump.answer(CreateIDPRequest(PROFILE_B_NAME, 1)) as CreateIDPResponse
        val seventh = pump.answer(CreateIDPRequest("too many", 1)) as CreateIDPResponse

        assertThat(sixth.isStatusOK).isTrue()
        assertThat(pump.names().last()).isEqualTo(PROFILE_B_NAME)
        assertThat(seventh.isStatusOK).isFalse()
        assertThat(pump.names()).hasSize(6)
    }

    // ----------------------------------------------------------------------------------------------------------------
    // First call (pumpProfilesStatusGlobal == null): AAPS A and AAPS B do not exist
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `first call - no profiles - AAPS A and AAPS B are made and the one that is not active is the target`() {
        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME)
        assertTargetIsAnAapsProfileThatIsNotActive()
        assertThat(sut.pumpProfilesStatusGlobal!!.newScenario).isTrue()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - one profile - it is renamed to AAPS A, AAPS B is made in slot 1 and is the target`() {
        pump.withProfiles("Default")
        val oldId = pump.idOf("Default")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME).inOrder()
        assertThat(pump.idOf(PROFILE_A_NAME)).isEqualTo(oldId) // renamed, not made again
        assertThat(pump.activeName()).isEqualTo(PROFILE_A_NAME)
        assertTarget(PROFILE_B_NAME)
        assertThat(sut.pumpProfilesStatusGlobal!!.targetSlot).isEqualTo(1)
        assertThat(sut.pumpProfilesStatusGlobal!!.newScenario).isTrue()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - one profile - the new profile B is made with the values of the first segment`() {
        pump.withProfiles("Default")

        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        val create = pump.sent.filterIsInstance<CreateIDPRequest>().single()
        assertThat(create.profileName).isEqualTo(PROFILE_B_NAME)
        assertThat(create.firstSegmentProfileBasalRate).isEqualTo(zeroSegment.profileBasalRate)
        assertThat(create.firstSegmentProfileCarbRatio).isEqualTo(zeroSegment.profileCarbRatio.toInt())
        assertThat(create.firstSegmentProfileTargetBG).isEqualTo(zeroSegment.profileTargetBG)
        assertThat(create.firstSegmentProfileISF).isEqualTo(zeroSegment.profileISF)
        assertThat(create.profileInsulinDuration).isEqualTo(zeroSegment.profileInsulinDuration)
        assertThat(create.profileCarbEntry).isEqualTo(0)
    }

    @Test
    fun `first call - two profiles - both are renamed and the one that is not active is the target`() {
        pump.withProfiles("Default", "Sport")
        val activeId = pump.idOf("Default")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME).inOrder()
        assertThat(pump.idOf(PROFILE_A_NAME)).isEqualTo(activeId) // the active profile stays active and becomes AAPS A
        assertTarget(PROFILE_B_NAME)
        assertThat(sut.pumpProfilesStatusGlobal!!.newScenario).isFalse()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - more than two profiles - two are renamed and the others are kept`() {
        pump.withProfiles("Default", "Sport", "Night", "Sick")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME, "Night", "Sick").inOrder()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - pump is full with 6 profiles - two are renamed and the others are kept`() {
        pump.withProfiles("P1", "P2", "P3", "P4", "P5", "P6")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME, "P3", "P4", "P5", "P6").inOrder()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - only AAPS A exists - AAPS B is added and is the target`() {
        pump.withProfiles(PROFILE_A_NAME)
        val idA = pump.idOf(PROFILE_A_NAME)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME).inOrder()
        assertThat(pump.idOf(PROFILE_A_NAME)).isEqualTo(idA)
        assertThat(pump.sent.filterIsInstance<RenameIDPRequest>()).isEmpty()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    // With two profiles both are used for AAPS: the active one becomes AAPS A, the other one AAPS B.
    @Test
    fun `first call - two profiles, AAPS B is active and AAPS A is missing - both are AAPS profiles after it`() {
        pump.withProfiles(PROFILE_B_NAME, "Default")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME)
        assertTargetIsAnAapsProfileThatIsNotActive()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - more than two profiles, AAPS B is active and AAPS A is missing - one user profile becomes AAPS A or B`() {
        pump.withProfiles(PROFILE_B_NAME, "Default", "Night")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME, "Night")
        assertTargetIsAnAapsProfileThatIsNotActive()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - more than two profiles, only AAPS A exists and is not active - a user profile becomes AAPS B`() {
        pump.withProfiles("Default", PROFILE_A_NAME, "Night")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.idsOf(PROFILE_A_NAME)).hasSize(1)
        assertThat(pump.idsOf(PROFILE_B_NAME)).hasSize(1)
        assertThat(pump.names()).hasSize(3)
        assertTargetIsAnAapsProfileThatIsNotActive()
        assertAapsEntriesMatchThePump()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // First call: AAPS A and AAPS B exist
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `first call - A - AAPS A is active - AAPS B is the target and nothing is written`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertTarget(PROFILE_B_NAME)
        assertThat(pump.changes()).isEmpty()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - A - AAPS B is active - AAPS A is the target and nothing is written`() {
        pump.withProfiles(PROFILE_B_NAME, PROFILE_A_NAME)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertTarget(PROFILE_A_NAME)
        assertThat(sut.pumpProfilesStatusGlobal!!.targetSlot).isEqualTo(1)
        assertThat(pump.changes()).isEmpty()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - A - with user profiles, AAPS A is active - AAPS B is the target and nothing is written`() {
        pump.withProfiles(PROFILE_A_NAME, "Default", PROFILE_B_NAME)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertTarget(PROFILE_B_NAME)
        assertThat(pump.changes()).isEmpty()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - B - none of them is active - one of them is the target and nothing is written`() {
        pump.withProfiles("Default", PROFILE_B_NAME, PROFILE_A_NAME)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertTargetIsAnAapsProfileThatIsNotActive()
        assertThat(pump.changes()).isEmpty()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - C - two AAPS A - the one in slot 0 is kept and the other is renamed`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME, PROFILE_A_NAME)
        val (keptId, otherId) = pump.idsOf(PROFILE_A_NAME)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.idsOf(PROFILE_A_NAME)).containsExactly(keptId)
        assertThat(pump.idsOf(PROFILE_B_NAME)).hasSize(1)
        assertThat(pump.idOf("IdpId_$otherId")).isEqualTo(otherId)
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - C - two AAPS B and B is active - the active one is kept and the other is renamed`() {
        pump.withProfiles(PROFILE_B_NAME, PROFILE_A_NAME, PROFILE_B_NAME)
        val (keptId, otherId) = pump.idsOf(PROFILE_B_NAME)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.idsOf(PROFILE_B_NAME)).containsExactly(keptId)
        assertThat(pump.idOf("IdpId_$otherId")).isEqualTo(otherId)
        assertTarget(PROFILE_A_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - C - two AAPS A and none in slot 0 - the one in the lowest slot is kept`() {
        pump.withProfiles("Default", PROFILE_A_NAME, PROFILE_B_NAME, PROFILE_A_NAME)
        val (keptId, otherId) = pump.idsOf(PROFILE_A_NAME)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.idsOf(PROFILE_A_NAME)).containsExactly(keptId)
        assertThat(pump.idOf("IdpId_$otherId")).isEqualTo(otherId)
        assertTargetIsAnAapsProfileThatIsNotActive()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - C - two AAPS A and two AAPS B - one of each is kept`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME, PROFILE_A_NAME, PROFILE_B_NAME)
        val keptA = pump.idsOf(PROFILE_A_NAME).first()

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.idsOf(PROFILE_A_NAME)).containsExactly(keptA)
        assertThat(pump.idsOf(PROFILE_B_NAME)).hasSize(1)
        assertThat(pump.names()).hasSize(4)
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Next calls (pumpProfilesStatusGlobal != null): read the status only
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `AAPS start - the full setup runs and reads the names, also when the pump is already set up`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        pump.clearLog()
        sut = newManagement()

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.sent.filterIsInstance<IDPSettingsRequest>()).isNotEmpty()
        assertThat(pump.changes()).isEmpty()
        assertTarget(PROFILE_B_NAME)
    }

    @Test
    fun `next call - only the status is read, names are not read again`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        pump.clearLog()

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.sent.filterIsInstance<IDPSettingsRequest>()).isEmpty()
        assertThat(pump.changes()).isEmpty()
        assertTarget(PROFILE_B_NAME)
    }

    @Test
    fun `next call - after B was made active the target goes back to A`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        assertTarget(PROFILE_B_NAME)
        pump.answer(SetActiveIDPRequest(pump.idOf(PROFILE_B_NAME), 1)) // the profile write switched to B

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertTarget(PROFILE_A_NAME)
        assertThat(sut.pumpProfilesStatusGlobal!!.targetSlot).isEqualTo(1)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `next call - after two switches the target is B again`() {
        pump.withProfiles(PROFILE_A_NAME, "Default", PROFILE_B_NAME)
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        pump.answer(SetActiveIDPRequest(pump.idOf(PROFILE_B_NAME), pump.slotOf(PROFILE_B_NAME)))
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        pump.answer(SetActiveIDPRequest(pump.idOf(PROFILE_A_NAME), pump.slotOf(PROFILE_A_NAME)))

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `next call - the switch to B did not happen - B stays the target`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertTarget(PROFILE_B_NAME)
    }

    @Test
    fun `next call - newScenario is only true for the call that made the profile`() {
        pump.withProfiles("Default")
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        assertThat(sut.pumpProfilesStatusGlobal!!.newScenario).isTrue()

        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(sut.pumpProfilesStatusGlobal!!.newScenario).isFalse()
    }

    // Profiles can only change outside AAPS while AAPS does not run. The full setup at the next AAPS start fixes it.
    @Test
    fun `AAPS start - an AAPS profile was deleted outside AAPS - it is made again`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        pump.removeOutsideAaps(PROFILE_B_NAME)
        sut = newManagement()

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME).inOrder()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `AAPS start - a user profile was made active outside AAPS - an AAPS profile that is not active is the target`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME, "Default")
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        pump.answer(SetActiveIDPRequest(pump.idOf("Default"), 2))
        sut = newManagement()

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.activeName()).isEqualTo("Default")
        assertTargetIsAnAapsProfileThatIsNotActive()
        assertAapsEntriesMatchThePump()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Errors: the method returns a text, and the next call starts again from the beginning
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `error - no answer to the status read`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.noAnswerTo = ProfileStatusRequest::class.java

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNotNull()
        assertThat(sut.pumpProfilesStatusGlobal).isNull()
    }

    @Test
    fun `error - no answer to the name read`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        pump.noAnswerTo = IDPSettingsRequest::class.java

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNotNull()
        assertThat(sut.pumpProfilesStatusGlobal).isNull()
    }

    @Test
    fun `error - the pump refuses the rename`() {
        pump.withProfiles("Default", "Sport")
        pump.refuse = RenameIDPRequest::class.java

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNotNull()
        assertThat(sut.pumpProfilesStatusGlobal).isNull()
    }

    @Test
    fun `error - the pump refuses the new profile`() {
        pump.withProfiles("Default")
        pump.refuse = CreateIDPRequest::class.java

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNotNull()
        assertThat(sut.pumpProfilesStatusGlobal).isNull()
    }

    @Test
    fun `error - the pump refuses the first of the two new profiles on an empty pump`() {
        pump.refuse = CreateIDPRequest::class.java

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNotNull()
        assertThat(sut.pumpProfilesStatusGlobal).isNull()
    }

    @Test
    fun `error - the pump refuses the rename of a second AAPS A`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME, PROFILE_A_NAME)
        pump.refuse = RenameIDPRequest::class.java

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNotNull()
        assertThat(sut.pumpProfilesStatusGlobal).isNull()
    }

    @Test
    fun `error - no answer to the status read on a next call - the old status is kept`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME)
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        pump.noAnswerTo = ProfileStatusRequest::class.java

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNotNull()
        assertTarget(PROFILE_B_NAME)
    }

    @Test
    fun `error - after an error the next call does the full setup`() {
        pump.withProfiles("Default", "Sport")
        pump.refuse = RenameIDPRequest::class.java
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        pump.refuse = null

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME).inOrder()
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `error - a setup that failed after the first new profile - the next call finishes it`() {
        pump.refuse = CreateIDPRequest::class.java
        pump.refuseAfter = 1 // AAPS A is made, AAPS B is refused
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME)
        pump.refuse = null

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME).inOrder()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // More pump states at the first call (coverage of the branches of the setup)
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `first call - two profiles, AAPS A is active and a user profile - the user profile becomes AAPS B and is the target`() {
        pump.withProfiles(PROFILE_A_NAME, "Sport")
        val sportId = pump.idOf("Sport")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME).inOrder()
        assertThat(pump.idOf(PROFILE_B_NAME)).isEqualTo(sportId)
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - two profiles, a user profile is active and AAPS A is not - the user profile becomes AAPS B and A is the target`() {
        pump.withProfiles("Sport", PROFILE_A_NAME)

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_B_NAME, PROFILE_A_NAME).inOrder()
        assertTarget(PROFILE_A_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - more than two profiles, no AAPS A and one AAPS B that is not active - the active one becomes AAPS A`() {
        pump.withProfiles("Default", PROFILE_B_NAME, "Night")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME, "Night").inOrder()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - more than two profiles, no AAPS A and two AAPS B - one AAPS B is kept and the other is renamed`() {
        pump.withProfiles("Default", PROFILE_B_NAME, PROFILE_B_NAME)
        val secondB = pump.idsOf(PROFILE_B_NAME)[1]

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME, "IdpId_$secondB").inOrder()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - more than two profiles, AAPS A is active and no AAPS B - the first user profile becomes AAPS B`() {
        pump.withProfiles(PROFILE_A_NAME, "Sport", "Night")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME, "Night").inOrder()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - more than two profiles, AAPS A is active and two AAPS B - one AAPS B is kept and is the target`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME, PROFILE_B_NAME)
        val secondB = pump.idsOf(PROFILE_B_NAME)[1]

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME, "IdpId_$secondB").inOrder()
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - two AAPS A, one is active, and no AAPS B - one of each is on the pump after it`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_A_NAME, "Sport")
        val activeA = pump.idsOf(PROFILE_A_NAME)[0]

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.idOf(PROFILE_A_NAME)).isEqualTo(activeA)
        assertThat(pump.idsOf(PROFILE_B_NAME)).hasSize(1)
        assertThat(pump.names()).hasSize(3)
        assertTarget(PROFILE_B_NAME)
        assertAapsEntriesMatchThePump()
    }

    @Test
    fun `first call - two AAPS A that are not active and no AAPS B - the active user profile becomes AAPS B and A is the target`() {
        pump.withProfiles("Sport", PROFILE_A_NAME, PROFILE_A_NAME)
        val firstA = pump.idsOf(PROFILE_A_NAME)[0]
        val secondA = pump.idsOf(PROFILE_A_NAME)[1]

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertThat(pump.names()).containsExactly(PROFILE_B_NAME, PROFILE_A_NAME, "IdpId_$secondA").inOrder()
        assertThat(pump.idOf(PROFILE_A_NAME)).isEqualTo(firstA)
        assertTarget(PROFILE_A_NAME)
        assertAapsEntriesMatchThePump()
    }

    // Profiles cannot change while AAPS runs (the user, 2026-12-22). This only checks the fallback of the code.
    @Test
    fun `next call - neither AAPS profile is active - AAPS A is the target`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME, "Default")
        sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)
        pump.activateOutsideAaps("Default")

        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNull()
        assertTarget(PROFILE_A_NAME)
        assertAapsEntriesMatchThePump()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // More errors in the branches of the setup: each one returns a text and stores no status
    // ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `error - empty pump - no answer to the status read after the two new profiles`() {
        pump.noAnswerTo = ProfileStatusRequest::class.java
        pump.noAnswerAfter = 1

        assertSetupFails()
        assertThat(pump.names()).containsExactly(PROFILE_A_NAME, PROFILE_B_NAME).inOrder()
    }

    @Test
    fun `error - one profile - the pump refuses the rename to AAPS A`() {
        pump.withProfiles("Default")
        pump.refuse = RenameIDPRequest::class.java

        assertSetupFails()
        assertThat(pump.names()).containsExactly("Default")
    }

    @Test
    fun `error - one profile - no answer to the status read after the new profile`() {
        pump.withProfiles("Default")
        pump.noAnswerTo = ProfileStatusRequest::class.java
        pump.noAnswerAfter = 1

        assertSetupFails()
    }

    @Test
    fun `error - two user profiles - the pump refuses the rename of the second one`() {
        pump.withProfiles("Default", "Sport")
        pump.refuse = RenameIDPRequest::class.java
        pump.refuseAfter = 1

        assertSetupFails()
    }

    @Test
    fun `error - AAPS A and a user profile - the pump refuses the rename to AAPS B`() {
        pump.withProfiles(PROFILE_A_NAME, "Sport")
        pump.refuse = RenameIDPRequest::class.java

        assertSetupFails()
    }

    @Test
    fun `error - more than two user profiles - the pump refuses the rename of the active one`() {
        pump.withProfiles("Default", "Sport", "Night")
        pump.refuse = RenameIDPRequest::class.java

        assertSetupFails()
    }

    @Test
    fun `error - more than two user profiles - the pump refuses the rename to AAPS B`() {
        pump.withProfiles("Default", "Sport", "Night")
        pump.refuse = RenameIDPRequest::class.java
        pump.refuseAfter = 1

        assertSetupFails()
    }

    @Test
    fun `error - no AAPS A and two AAPS B - the pump refuses the rename of the second AAPS B`() {
        pump.withProfiles("Default", PROFILE_B_NAME, PROFILE_B_NAME)
        pump.refuse = RenameIDPRequest::class.java
        pump.refuseAfter = 1 // the active profile is renamed to AAPS A, the rename of the second AAPS B is refused

        assertSetupFails()
    }

    @Test
    fun `error - more than two profiles with AAPS A and no AAPS B - the pump refuses the rename to AAPS B`() {
        pump.withProfiles(PROFILE_A_NAME, "Sport", "Night")
        pump.refuse = RenameIDPRequest::class.java

        assertSetupFails()
    }

    @Test
    fun `error - AAPS A and two AAPS B - the pump refuses the rename of the second AAPS B`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME, PROFILE_B_NAME)
        pump.refuse = RenameIDPRequest::class.java

        assertSetupFails()
    }

    @Test
    fun `error - two AAPS A and no AAPS B - the pump refuses the rename to AAPS B`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_A_NAME, "Sport")
        pump.refuse = RenameIDPRequest::class.java
        pump.refuseAfter = 1 // the second AAPS A is renamed, the rename to AAPS B is refused

        assertSetupFails()
    }

    @Test
    fun `error - two AAPS A and two AAPS B - the pump refuses the rename of the second AAPS B`() {
        pump.withProfiles(PROFILE_A_NAME, PROFILE_B_NAME, PROFILE_A_NAME, PROFILE_B_NAME)
        pump.refuse = RenameIDPRequest::class.java
        pump.refuseAfter = 1 // the second AAPS A is renamed, the rename of the second AAPS B is refused

        assertSetupFails()
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Helpers
    // ----------------------------------------------------------------------------------------------------------------

    private fun assertSetupFails() {
        val error = sut.readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment)

        assertThat(error).isNotNull()
        assertThat(sut.pumpProfilesStatusGlobal).isNull()
    }

    private fun assertTarget(name: String) {
        val status = sut.pumpProfilesStatusGlobal
        assertThat(status).isNotNull()
        assertThat(status!!.targetIdpId).isEqualTo(pump.idOf(name))
        assertThat(status.targetSlot).isEqualTo(pump.slotOf(name))
    }

    /** The target is AAPS A or AAPS B, it is not the active profile, and its slot is the one on the pump. */
    private fun assertTargetIsAnAapsProfileThatIsNotActive() {
        val status = sut.pumpProfilesStatusGlobal
        assertThat(status).isNotNull()
        assertThat(status!!.targetIdpId).isAnyOf(pump.idOf(PROFILE_A_NAME), pump.idOf(PROFILE_B_NAME))
        assertThat(status.targetSlot).isEqualTo(pump.slotOfId(status.targetIdpId!!))
        assertThat(status.targetSlot).isNotEqualTo(0)
    }

    private fun assertAapsEntriesMatchThePump() {
        val status = sut.pumpProfilesStatusGlobal!!
        for ((entry, name) in listOf(status.aapsProfileA to PROFILE_A_NAME, status.aapsProfileB to PROFILE_B_NAME)) {
            assertThat(entry).isNotNull()
            assertThat(entry!!.name).isEqualTo(name)
            assertThat(entry.idpId).isEqualTo(pump.idOf(name))
            assertThat(entry.slot).isEqualTo(pump.slotOf(name))
        }
    }
}
