package app.aaps.implementation.scenes

import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.ActiveSceneState.ScopedRecords
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.PS
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.TT
import app.aaps.core.data.time.T
import app.aaps.core.data.ui.ConfirmationLine
import app.aaps.core.data.ui.ConfirmationRole
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.profile.SingleProfile
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.scenes.SceneChainResolver
import app.aaps.core.interfaces.scenes.SceneChange
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.keys.BooleanKey
import app.aaps.implementation.profile.ProfileSwitchSilentGate
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

class SceneExecutorTest : TestBaseWithProfile() {

    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var activeSceneManager: ActiveSceneManager
    @Mock lateinit var uel: UserEntryLogger
    @Mock lateinit var loop: Loop
    @Mock lateinit var pump: PumpWithConcentration
    @Mock lateinit var translator: Translator
    @Mock lateinit var profileSwitchSilentGate: ProfileSwitchSilentGate
    @Mock lateinit var sceneChainResolver: SceneChainResolver

    private lateinit var sut: SceneExecutor
    private val expiryScheduler = TestSceneExpiryScheduler()

    private val scene = Scene(
        id = "s1",
        name = "Test scene",
        defaultDurationMinutes = 0,
        actions = listOf(SceneAction.ProfileSwitch(profileName = TESTPROFILENAME, percentage = 90))
    )

    /** A scene whose only action needs nothing stubbed, so a test can look at the scheduling alone. */
    private val smbScene = Scene(
        id = "s2",
        name = "Exercise",
        defaultDurationMinutes = 0,
        actions = listOf(SceneAction.SmbToggle(enabled = false))
    )

    @BeforeEach fun prepare() {
        sut = SceneExecutor(
            persistenceLayer, profileFunction, profileRepository, preferences, activeSceneManager,
            uel, dateUtil, aapsLogger, generatedTextResolver(), rxBus, loop, activePlugin, profileUtil, translator,
            profileSwitchSilentGate, notificationManager, expiryScheduler, sceneChainResolver
        )
        runBlocking {
            // Everything validateActivation() gates on, so the run reaches the action itself.
            whenever(loop.runningMode()).thenReturn(RM.Mode.CLOSED_LOOP)
            whenever(activePlugin.activePump).thenReturn(pump)
            whenever(pump.isInitialized()).thenReturn(true)
            whenever(profileFunction.getProfile()).thenReturn(effectiveProfile)
            // profileNames() is an extension over profiles.value — the scene's target must appear there or
            // validateActivation() rejects the whole activation before any action runs.
            val singleProfile = mock<SingleProfile>()
            whenever(singleProfile.name).thenReturn(TESTPROFILENAME)
            whenever(profileRepository.profiles).thenReturn(MutableStateFlow(listOf(singleProfile)))
            whenever(activeSceneManager.isActive()).thenReturn(false)
        }
    }

    // A scene runs unattended, so with nothing in force there is nobody to ask which insulin to record: the action
    // fails with the reason instead of stamping an arbitrary catalogue entry onto the switch.
    @Test fun `profile switch action fails when no insulin is in force`() = runBlocking {
        whenever(profileFunction.getRunningOrRequestedICfg()).thenReturn(null)

        val result = sut.activate(scene, durationMinutes = 0)

        assertThat(result.success).isFalse()
        assertThat(result.actionResults.single().errorMessage)
            .isEqualTo("Cannot switch profile: no insulin is in use, and none was selected.")
        verifyBlocking(profileFunction, never()) {
            createProfileSwitch(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
        }
    }

    // Counterpart to the refusal: a scene never changes the insulin, it records whatever is already in force.
    @Test fun `profile switch action records the insulin in force`() = runBlocking {
        val ps = mock<PS>()
        whenever(ps.id).thenReturn(7L)
        whenever(profileFunction.getRunningOrRequestedICfg()).thenReturn(someICfg)
        whenever(
            profileFunction.createProfileSwitch(
                anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()
            )
        ).thenReturn(ps)

        val result = sut.activate(scene, durationMinutes = 0)

        assertThat(result.success).isTrue()
        assertThat(result.actionResults.single().recordId).isEqualTo(7L)
        val captor = argumentCaptor<ICfg>()
        verifyBlocking(profileFunction) {
            createProfileSwitch(
                anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), captor.capture()
            )
        }
        assertThat(captor.firstValue).isEqualTo(someICfg)
    }

    // #4959: the scene's switch is marked, so its write stays silent whichever change event leads to it.
    @Test fun `a scene marks its profile switch silent`() = runBlocking {
        val ps = mock<PS>()
        whenever(ps.id).thenReturn(7L)
        whenever(profileFunction.getRunningOrRequestedICfg()).thenReturn(someICfg)
        whenever(
            profileFunction.createProfileSwitch(
                anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()
            )
        ).thenReturn(ps)

        sut.activate(scene, durationMinutes = 0)

        verify(profileSwitchSilentGate).markSilent(7L, now)
    }

    /**
     * A scene's temp target is Custom. The Driving template's Hypo showed a hypo in Nightscout, and the scene lock lets
     * anybody end a Hypo temp target, so the scene lost its target while it ran.
     */
    // Block body: the last assertion returns a value, and JUnit 5 skips a @Test that returns one without saying so
    @Test fun `a scene sets a Custom temp target`() {
        runBlocking {
            val inserted = TT(id = 5, timestamp = now, duration = T.mins(30).msecs(), reason = TT.Reason.CUSTOM, lowTarget = 108.0, highTarget = 108.0)
            whenever(persistenceLayer.insertAndCancelCurrentTemporaryTarget(any(), any(), any(), anyOrNull(), any()))
                .thenReturn(PersistenceLayer.TransactionResult<TT>().also { it.inserted.add(inserted) })
            val driving = Scene(id = "s4", name = "Driving", actions = listOf(SceneAction.TempTarget(targetMgdl = 108.0)))

            sut.activate(driving, durationMinutes = 30)

            val written = argumentCaptor<TT>().also {
                verify(persistenceLayer).insertAndCancelCurrentTemporaryTarget(it.capture(), any(), any(), anyOrNull(), any())
            }.firstValue
            assertThat(written.reason).isEqualTo(TT.Reason.CUSTOM)
            assertThat(written.lowTarget).isEqualTo(108.0)
            assertThat(written.highTarget).isEqualTo(108.0)
        }
    }

    /**
     * The expiry is the ONLY thing that takes a scene's temp target, profile switch and SMB setting off
     * again. If it is not armed, the scene runs forever. This could not be asserted while the executor
     * called `WorkManager.getInstance(context)` itself - that threw on a mocked context and the executor
     * logged and carried on, so every test ran the "scheduling failed" path without saying so.
     */
    // Block body, not `= runBlocking { ... }`: `containsExactly` returns `Ordered`, so the expression form
    // would give this method a return value, and JUnit 5 skips a @Test that returns one WITHOUT reporting it.
    @Test fun `a timed scene arms its expiry for the requested duration`() {
        runBlocking { sut.activate(smbScene, durationMinutes = 30) }

        assertThat(expiryScheduler.scheduled).containsExactly("Exercise" to T.mins(30).msecs())
    }

    // An indefinite scene ends only when the user ends it, so arming a timer would end it behind their back.
    @Test fun `an indefinite scene arms no expiry`() = runBlocking {
        sut.activate(smbScene, durationMinutes = 0)

        assertThat(expiryScheduler.scheduled).isEmpty()
    }

    // The confirmation says what the scene sets in motion, so a follow-up is named before the user confirms.
    @Test fun `prepare names the follow-up scene in the confirmation`() = runBlocking {
        whenever(sceneChainResolver.resolveCatalogChainTarget(smbScene)).thenReturn(Scene(id = "s3", name = "Cooldown"))

        val result = sut.prepareScene(smbScene, durationMinutes = 0) as MasterActionExecutor.PrepareResult.Preview

        // Last, and in the scene colour like the name above it
        assertThat(result.lines.last()).isEqualTo(ConfirmationLine(ConfirmationRole.SCENE, "→ Cooldown"))
    }

    @Test fun `prepare says nothing about a follow-up when there is none`() = runBlocking {
        val result = sut.prepareScene(smbScene, durationMinutes = 0) as MasterActionExecutor.PrepareResult.Preview

        // The scene's name is the only scene-coloured line
        assertThat(result.lines.count { it.role == ConfirmationRole.SCENE }).isEqualTo(1)
    }

    // A parked scene belongs to the client that prepared it. Another client that knows the id gets nothing,
    // and the park stays for its owner.
    @Test fun `a parked scene is committed only by the client that prepared it`() = runBlocking {
        val prepared = sut.prepareScene(smbScene, durationMinutes = 0, owner = "a") as MasterActionExecutor.PrepareResult.Preview

        val stranger = sut.commitScene(prepared.bolusId, { }, owner = "b")
        val local = sut.commitScene(prepared.bolusId, { })
        val owner = sut.commitScene(prepared.bolusId, { }, owner = "a")

        assertThat(stranger).isEqualTo(MasterActionExecutor.ConfirmResult.NoPending)
        assertThat(local).isEqualTo(MasterActionExecutor.ConfirmResult.NoPending)
        assertThat(owner).isEqualTo(MasterActionExecutor.ConfirmResult.Delivered)
    }

    @Test fun `a client cannot commit a scene parked on the master`() = runBlocking {
        val prepared = sut.prepareScene(smbScene, durationMinutes = 0) as MasterActionExecutor.PrepareResult.Preview

        assertThat(sut.commitScene(prepared.bolusId, { }, owner = "a")).isEqualTo(MasterActionExecutor.ConfirmResult.NoPending)
        assertThat(sut.commitScene(prepared.bolusId, { })).isEqualTo(MasterActionExecutor.ConfirmResult.Delivered)
    }

    /**
     * While the scene runs, its SMB setting is the switch in force (SmbSwitch). The "Enable SMB" checkbox is
     * not written, so a change of it during the scene is not overwritten when the scene ends.
     */
    @Test fun `a scene that sets SMB does not write the checkbox`() = runBlocking {
        val captor = argumentCaptor<ActiveSceneState>()

        sut.activate(smbScene, durationMinutes = 30)

        verify(preferences, never()).put(eq(BooleanKey.ApsUseSmb), any<Boolean>())
        verify(activeSceneManager).setActive(captor.capture())
        assertThat(captor.firstValue.priorSmb).isNull()
    }

    @Test fun `ending a scene that sets SMB writes nothing`() = runBlocking {
        whenever(activeSceneManager.getActiveState()).thenReturn(ActiveSceneState(scene = smbScene, activatedAt = 1000L, durationMs = T.mins(30).msecs()))

        sut.deactivate()

        verify(preferences, never()).put(eq(BooleanKey.ApsUseSmb), any<Boolean>())
    }

    /** A scene started by a version that still wrote the checkbox puts its value from before back, once. */
    @Test fun `ending a scene of the older version puts the checkbox back`() = runBlocking {
        whenever(activeSceneManager.getActiveState())
            .thenReturn(ActiveSceneState(scene = smbScene, activatedAt = 1000L, durationMs = T.mins(30).msecs(), priorSmb = true))

        sut.deactivate()

        verify(preferences).put(BooleanKey.ApsUseSmb, true)
    }

    // Ending a scene early has to drop the pending expiry, or it fires later against whatever is active then.
    @Test fun `deactivate cancels the pending expiry`() = runBlocking {
        whenever(activeSceneManager.getActiveState()).thenReturn(
            ActiveSceneState(scene = smbScene, activatedAt = 1000L, durationMs = T.mins(30).msecs())
        )

        sut.deactivate()

        assertThat(expiryScheduler.cancelCount).isEqualTo(1)
    }

    // ---------------------------------------------------------------------------------------------
    // Ending a scene: its profile switch is cut, unless the user chose another profile during it
    // ---------------------------------------------------------------------------------------------

    private val fiasp = ICfg(insulinLabel = "Fiasp", insulinEndTime = 8 * 3600 * 1000L, insulinPeakTime = 55 * 60 * 1000L, concentration = 1.0)

    /** [scene] runs with the profile switch [psId]. [requested] is the switch in force, and the pump has set [setByPump]. */
    private suspend fun sceneRunning(activatedAt: Long, durationMs: Long, psId: Long, requested: PS?, setByPump: Long? = requested?.id) {
        whenever(activeSceneManager.getActiveState())
            .thenReturn(ActiveSceneState(scene = scene, activatedAt = activatedAt, durationMs = durationMs, scopedRecords = ScopedRecords(psId = psId)))
        whenever(persistenceLayer.getProfileSwitchActiveAt(anyLong())).thenReturn(requested)
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(anyLong())).thenReturn(setByPump?.let { effectiveProfileSwitch.copy(originalPsId = it) })
        whenever(persistenceLayer.cancelProfileSwitch(any(), any(), any(), any(), anyOrNull(), any())).thenReturn(PersistenceLayer.TransactionResult())
    }

    @Test fun `ending a scene cuts its profile switch`() = runBlocking {
        val sceneSwitch = profileSwitch.copy(id = 22, profileName = TESTPROFILENAME, percentage = 90, timestamp = now - T.mins(10).msecs(), duration = T.mins(60).msecs())
        sceneRunning(activatedAt = now - T.mins(10).msecs(), durationMs = T.mins(60).msecs(), psId = 22, requested = sceneSwitch)

        assertThat(sut.deactivate().success).isTrue()

        verifyBlocking(persistenceLayer) { cancelProfileSwitch(eq(22L), eq(now), any(), any(), anyOrNull(), any()) }
    }

    // #4959: the switch the scene's end brings back is marked, so its write stays silent whichever event leads to it.
    @Test fun `the end of a scene marks the switch it brings back silent`() = runBlocking {
        val sceneSwitch = profileSwitch.copy(id = 22, profileName = TESTPROFILENAME, percentage = 90, timestamp = now - T.mins(10).msecs(), duration = T.mins(60).msecs())
        val before = profileSwitch.copy(id = 41, profileName = TESTPROFILENAME, percentage = 95, timestamp = now - T.hours(5).msecs(), duration = 0)
        sceneRunning(activatedAt = now - T.mins(10).msecs(), durationMs = T.mins(60).msecs(), psId = 22, requested = sceneSwitch)
        // In force before the cut, and after it
        whenever(persistenceLayer.getProfileSwitchActiveAt(anyLong())).thenReturn(sceneSwitch, before)

        sut.deactivate()

        verify(profileSwitchSilentGate).markSilent(41L, now)
    }

    // Until the pump has set the scene's switch, the effective one is still from before. The scene's switch is cut all the same.
    @Test fun `ending a scene cuts its profile switch before the pump has set it`() = runBlocking {
        val sceneSwitch = profileSwitch.copy(id = 22, profileName = TESTPROFILENAME, percentage = 90, timestamp = now - T.mins(1).msecs(), duration = T.mins(60).msecs())
        sceneRunning(activatedAt = now - T.mins(1).msecs(), durationMs = T.mins(60).msecs(), psId = 22, requested = sceneSwitch, setByPump = 10)

        sut.deactivate()

        verifyBlocking(persistenceLayer) { cancelProfileSwitch(eq(22L), eq(now), any(), any(), anyOrNull(), any()) }
    }

    @Test fun `a profile the user chose during the scene stays`() = runBlocking {
        val usersSwitch = profileSwitch.copy(id = 50, profileName = TESTPROFILENAME, percentage = 120, timestamp = now - T.mins(5).msecs())
        sceneRunning(activatedAt = now - T.mins(10).msecs(), durationMs = T.mins(60).msecs(), psId = 22, requested = usersSwitch)

        sut.deactivate()

        verifyBlocking(persistenceLayer, never()) { cancelProfileSwitch(any(), any(), any(), any(), anyOrNull(), any()) }
    }

    // #5081: an insulin change during the scene made a copy of its switch, and ActiveSceneManager follows the copy. The
    // copy is cut, so the scene's percentage ends with the scene. The permanent switch under it has the new insulin.
    @Test fun `ending a scene cuts the copy an insulin change made of its switch`() = runBlocking {
        val copy = profileSwitch.copy(id = 30, profileName = TESTPROFILENAME, percentage = 90, timestamp = now - T.mins(5).msecs(), duration = T.mins(55).msecs(), iCfg = fiasp)
        sceneRunning(activatedAt = now - T.mins(10).msecs(), durationMs = T.mins(60).msecs(), psId = 30, requested = copy)

        assertThat(sut.deactivate().success).isTrue()

        verifyBlocking(persistenceLayer) { cancelProfileSwitch(eq(30L), eq(now), any(), any(), anyOrNull(), any()) }
        verifyBlocking(profileFunction, never()) {
            createProfileSwitch(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
        }
    }

    /**
     * An indefinite scene's switch is permanent, so the insulin change only copied it. Cutting the copy alone would bring
     * back the scene's own switch, or the profile from before it with the old insulin. So that profile is written again
     * with the new insulin first, then the copy is cut.
     */
    // Declared Unit: the last verify returns the mock's result, and JUnit 5 skips a @Test that returns a value without saying so.
    @Test fun `ending an indefinite scene after an insulin change puts the profile from before it back with the new insulin`(): Unit = runBlocking {
        val activatedAt = now - T.hours(2).msecs()
        val copy = profileSwitch.copy(id = 31, profileName = TESTPROFILENAME, percentage = 90, timestamp = now - T.hours(1).msecs(), duration = 0, iCfg = fiasp)
        val before = profileSwitch.copy(id = 41, profileName = TESTPROFILENAME, percentage = 95, timestamp = now - T.hours(5).msecs(), duration = 0, iCfg = someICfg)
        sceneRunning(activatedAt = activatedAt, durationMs = 0, psId = 31, requested = copy)
        whenever(persistenceLayer.getPermanentProfileSwitchActiveAt(activatedAt - 1)).thenReturn(before)
        whenever(profileFunction.createProfileSwitchLike(any(), any(), any(), any(), any(), any(), anyOrNull(), any()))
            .thenReturn(before.copy(id = 60, timestamp = now, iCfg = fiasp))

        assertThat(sut.deactivate().success).isTrue()

        // A copy of the switch from before the scene, so a profile renamed or edited during the scene does not matter
        val order = inOrder(profileFunction, persistenceLayer)
        order.verify(profileFunction).createProfileSwitchLike(eq(before), eq(now), eq(0L), eq(fiasp), any(), any(), anyOrNull(), any())
        order.verify(persistenceLayer).cancelProfileSwitch(eq(31L), eq(now), any(), any(), anyOrNull(), any())
        verify(profileSwitchSilentGate).markSilent(60L, now)
    }

    // Without an insulin change the scene's own switch is cut, and the resolver brings back what was under it.
    @Test fun `ending an indefinite scene without an insulin change only cuts its switch`() = runBlocking {
        val activatedAt = now - T.hours(2).msecs()
        val sceneSwitch = profileSwitch.copy(id = 22, profileName = TESTPROFILENAME, percentage = 90, timestamp = activatedAt, duration = 0, iCfg = someICfg)
        sceneRunning(activatedAt = activatedAt, durationMs = 0, psId = 22, requested = sceneSwitch)

        sut.deactivate()

        verifyBlocking(persistenceLayer) { cancelProfileSwitch(eq(22L), eq(now), any(), any(), anyOrNull(), any()) }
        verifyBlocking(profileFunction, never()) {
            createProfileSwitch(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
        }
    }

    /** The text of the one notification that says the scene's profile is still in use. */
    private fun notRestoredNotice(): String {
        val text = argumentCaptor<String>()
        verify(notificationManager).post(
            eq(NotificationId.SCENE_PROFILE_NOT_RESTORED), text.capture(), any<NotificationLevel>(), eq(0), anyOrNull<AlarmSound>(),
            any<List<NotificationAction>>(), anyOrNull<() -> Boolean>()
        )
        return text.firstValue
    }

    // A percentage that stays is better than an old insulin: when the profile from before cannot be written, nothing is
    // cut. And the user is told, because the End Scene dialog does not show the result.
    @Test fun `when the profile from before an indefinite scene cannot be written its switch stays and the user is told`() = runBlocking {
        val activatedAt = now - T.hours(2).msecs()
        val copy = profileSwitch.copy(id = 31, profileName = TESTPROFILENAME, percentage = 90, timestamp = now - T.hours(1).msecs(), duration = 0, iCfg = fiasp)
        sceneRunning(activatedAt = activatedAt, durationMs = 0, psId = 31, requested = copy)
        whenever(persistenceLayer.getPermanentProfileSwitchActiveAt(activatedAt - 1))
            .thenReturn(profileSwitch.copy(id = 41, profileName = TESTPROFILENAME, percentage = 95, timestamp = now - T.hours(5).msecs(), duration = 0, iCfg = someICfg))
        whenever(profileFunction.createProfileSwitchLike(any(), any(), any(), any(), any(), any(), anyOrNull(), any())).thenReturn(null)
        whenever(profileFunction.profileSwitchLikeRefusal(any(), any(), any(), any())).thenReturn("The pump cannot take it.")

        val result = sut.deactivate()

        assertThat(result.success).isFalse()
        verifyBlocking(persistenceLayer, never()) { cancelProfileSwitch(any(), any(), any(), any(), anyOrNull(), any()) }
        assertThat(notRestoredNotice())
            .isEqualTo("Scene Test scene has ended, but its profile is still in use. The pump cannot take it. Activate a profile by hand.")
    }

    @Test fun `with no profile from before an indefinite scene its switch stays and the user is told`() = runBlocking {
        val activatedAt = now - T.hours(2).msecs()
        val copy = profileSwitch.copy(id = 31, profileName = TESTPROFILENAME, percentage = 90, timestamp = now - T.hours(1).msecs(), duration = 0, iCfg = fiasp)
        sceneRunning(activatedAt = activatedAt, durationMs = 0, psId = 31, requested = copy)
        whenever(persistenceLayer.getPermanentProfileSwitchActiveAt(activatedAt - 1)).thenReturn(null)

        assertThat(sut.deactivate().success).isFalse()

        verifyBlocking(persistenceLayer, never()) { cancelProfileSwitch(any(), any(), any(), any(), anyOrNull(), any()) }
        assertThat(notRestoredNotice()).isEqualTo(
            "Scene Test scene has ended, but its profile is still in use. No profile was in use before the scene started. Activate a profile by hand."
        )
    }

    // The manager follows a copy on its change event, which may not have run yet when the scene ends, or not at all
    // when the app was killed in between. The scene end asks it, and cuts the switch it names.
    @Test fun `ending a scene cuts the copy the manager follows now`() = runBlocking {
        val copy = profileSwitch.copy(id = 30, profileName = TESTPROFILENAME, percentage = 90, timestamp = now - T.mins(5).msecs(), duration = T.mins(55).msecs(), iCfg = fiasp)
        sceneRunning(activatedAt = now - T.mins(10).msecs(), durationMs = T.mins(60).msecs(), psId = 22, requested = copy, setByPump = 22)
        whenever(activeSceneManager.followInsulinCopyNow()).thenReturn(30L)

        sut.deactivate()

        verifyBlocking(persistenceLayer) { cancelProfileSwitch(eq(30L), eq(now), any(), any(), anyOrNull(), any()) }
        verifyBlocking(persistenceLayer, never()) { cancelProfileSwitch(eq(22L), any(), any(), any(), anyOrNull(), any()) }
    }

    // ---------------------------------------------------------------------------------------------
    // Changing the running scene: two steps, like starting one. The end moves only the records' end,
    // a new value makes a new record, SMB changes only the scene's own setting.
    // ---------------------------------------------------------------------------------------------

    private val sport = Scene(
        id = "s9", name = "Sport", actions = listOf(SceneAction.ProfileSwitch(profileName = TESTPROFILENAME, percentage = 80))
    )

    /** [sport] running since 10 minutes, for an hour, with its profile switch 40 */
    private fun sportRunning(durationMs: Long = T.hours(1).msecs()): ActiveSceneState {
        val state = ActiveSceneState(scene = sport, activatedAt = now - T.mins(10).msecs(), durationMs = durationMs, scopedRecords = ScopedRecords(psId = 40))
        whenever(activeSceneManager.getActiveState()).thenReturn(state)
        return state
    }

    private suspend fun prepareAndCommit(change: SceneChange): List<String> {
        val prepared = sut.prepareChange(change) as MasterActionExecutor.PrepareResult.Preview
        val errors = mutableListOf<String>()
        assertThat(sut.commitChange(prepared.bolusId, { errors += it.comment })).isEqualTo(MasterActionExecutor.ConfirmResult.Delivered)
        return errors
    }

    private fun changedState(): ActiveSceneState = argumentCaptor<ActiveSceneState>().also { verify(activeSceneManager).setActive(it.capture()) }.lastValue

    /** With no scene running, a change starts the Ongoing scene, and that one always ends */
    @Test fun `the ongoing scene needs an end`() = runBlocking {
        whenever(activeSceneManager.getActiveState()).thenReturn(null)

        assertThat(sut.prepareChange(SceneChange(smb = false))).isEqualTo(MasterActionExecutor.PrepareResult.Error("An ongoing scene needs an end."))
    }

    @Test fun `the ongoing scene needs something to set`() = runBlocking {
        whenever(activeSceneManager.getActiveState()).thenReturn(null)

        assertThat(sut.prepareChange(SceneChange(endsAt = now + T.hours(1).msecs()))).isEqualTo(MasterActionExecutor.PrepareResult.Error("Scene has no actions"))
    }

    @Test fun `with no scene running a change starts the ongoing scene until its end`() = runBlocking<Unit> {
        whenever(activeSceneManager.getActiveState()).thenReturn(null)
        // 90 minutes and 30 seconds: the scene ends at the minute that was set, so the minutes round up
        val endsAt = now + T.mins(90).msecs() + T.secs(30).msecs()

        assertThat(prepareAndCommit(SceneChange(endsAt = endsAt, smb = false))).isEmpty()

        val started = changedState()
        assertThat(started.scene.id).isEqualTo(Scene.ONGOING_ID)
        assertThat(started.scene.name).isEqualTo("Ongoing")
        assertThat(started.scene.actions).containsExactly(SceneAction.SmbToggle(enabled = false))
        assertThat(started.durationMs).isEqualTo(T.mins(91).msecs())
        assertThat(expiryScheduler.scheduled).containsExactly("Ongoing" to T.mins(91).msecs())
    }

    @Test fun `the ongoing scene is not started over a scene that started first`() = runBlocking {
        whenever(activeSceneManager.getActiveState()).thenReturn(null)
        val prepared = sut.prepareChange(SceneChange(endsAt = now + T.hours(1).msecs(), smb = false)) as MasterActionExecutor.PrepareResult.Preview
        sportRunning()
        val errors = mutableListOf<String>()

        sut.commitChange(prepared.bolusId, { errors += it.comment })

        assertThat(errors).containsExactly("Another scene was started first, so nothing was changed.")
        verify(activeSceneManager, never()).setActive(any())
    }

    @Test fun `no change is no action`() = runBlocking {
        sportRunning()

        assertThat(sut.prepareChange(SceneChange())).isEqualTo(MasterActionExecutor.PrepareResult.NoAction)
    }

    @Test fun `a scene without an end keeps none`() = runBlocking {
        sportRunning(durationMs = 0)

        assertThat(sut.prepareChange(SceneChange(endsAt = now + T.hours(2).msecs())))
            .isEqualTo(MasterActionExecutor.PrepareResult.Error("This scene has no end, so its end cannot be moved."))
    }

    @Test fun `the new end must be later than now`() = runBlocking {
        sportRunning()

        assertThat(sut.prepareChange(SceneChange(endsAt = now - 1)))
            .isEqualTo(MasterActionExecutor.PrepareResult.Error("The new end must be later than now."))
    }

    /** Only the end of the records moves, and the expiry with it: no new record, so no pump write */
    @Test fun `a later end moves the records' end and the expiry`() = runBlocking {
        val state = sportRunning()
        val newEnd = now + T.hours(2).msecs()

        assertThat(prepareAndCommit(SceneChange(endsAt = newEnd))).isEmpty()

        verifyBlocking(persistenceLayer) { changeRecordsEnd(null, 40L, null, null, newEnd) }
        assertThat(expiryScheduler.scheduled).containsExactly("Sport" to T.hours(2).msecs())
        assertThat(changedState().durationMs).isEqualTo(newEnd - state.activatedAt)
        verifyBlocking(profileFunction, never()) {
            createProfileSwitch(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
        }
    }

    @Test fun `SMB changes only the scene's own setting`() = runBlocking {
        sportRunning()

        prepareAndCommit(SceneChange(smb = false))

        assertThat(changedState().scene.actions).contains(SceneAction.SmbToggle(enabled = false))
        verify(preferences, never()).put(eq(BooleanKey.ApsUseSmb), any<Boolean>())
        verifyBlocking(persistenceLayer, never()) { changeRecordsEnd(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), any()) }
    }

    /** A new target is a new record from now to the end, and the scene owns it */
    @Test fun `a target the scene did not set becomes part of it`() = runBlocking {
        sportRunning()
        // The confirmation line shows the target with its unit; the shared stubs format a template asked as gs(Int)
        whenever(rh.gs(app.aaps.core.ui.R.string.bg_mgdl)).thenReturn("%1\$d mg/dL")
        val inserted = TT(id = 55, timestamp = now, duration = T.mins(50).msecs(), reason = TT.Reason.CUSTOM, lowTarget = 150.0, highTarget = 150.0)
        whenever(persistenceLayer.insertAndCancelCurrentTemporaryTarget(any(), any(), any(), anyOrNull(), any()))
            .thenReturn(PersistenceLayer.TransactionResult<TT>().also { it.inserted.add(inserted) })

        prepareAndCommit(SceneChange(targetMgdl = 150.0))

        val changed = changedState()
        assertThat(changed.scopedRecords.ttId).isEqualTo(55L)
        assertThat(changed.scene.actions).contains(SceneAction.TempTarget(targetMgdl = 150.0))
    }

    /** The new switch is written before the old one is cut: the profile from before the scene is never asked for */
    @Test fun `a new percentage writes the new switch, then cuts the old one`() = runBlocking {
        sportRunning()
        val ps = mock<PS>()
        whenever(ps.id).thenReturn(77L)
        whenever(profileFunction.getRunningOrRequestedICfg()).thenReturn(someICfg)
        whenever(profileFunction.getOriginalProfileName()).thenReturn(TESTPROFILENAME)
        whenever(
            profileFunction.createProfileSwitch(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
        ).thenReturn(ps)
        whenever(persistenceLayer.cancelProfileSwitch(any(), any(), any(), any(), anyOrNull(), any())).thenReturn(PersistenceLayer.TransactionResult())

        prepareAndCommit(SceneChange(profilePercentage = 70))

        val order = inOrder(profileFunction, persistenceLayer)
        order.verify(profileFunction)
            .createProfileSwitch(anyOrNull(), anyOrNull(), anyOrNull(), eq(70), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
        order.verify(persistenceLayer).cancelProfileSwitch(eq(40L), eq(now), any(), any(), anyOrNull(), any())
        assertThat(changedState().scopedRecords.psId).isEqualTo(77L)
        assertThat(changedState().scene.actions).contains(SceneAction.ProfileSwitch(profileName = TESTPROFILENAME, percentage = 70))
    }

    /** Prepared for one scene, the change is not made to another that started meanwhile */
    @Test fun `a change prepared for another scene is not made`() = runBlocking {
        val state = sportRunning()
        val prepared = sut.prepareChange(SceneChange(smb = false)) as MasterActionExecutor.PrepareResult.Preview
        whenever(activeSceneManager.getActiveState()).thenReturn(state.copy(activatedAt = now))
        val errors = mutableListOf<String>()

        sut.commitChange(prepared.bolusId, { errors += it.comment })

        assertThat(errors).containsExactly("No active scene")
        verify(activeSceneManager, never()).setActive(any())
    }

    @Test fun `a change is made once`() = runBlocking {
        sportRunning()
        val prepared = sut.prepareChange(SceneChange(smb = false)) as MasterActionExecutor.PrepareResult.Preview

        sut.commitChange(prepared.bolusId, { })

        assertThat(sut.commitChange(prepared.bolusId, { })).isEqualTo(MasterActionExecutor.ConfirmResult.NoPending)
    }
}
