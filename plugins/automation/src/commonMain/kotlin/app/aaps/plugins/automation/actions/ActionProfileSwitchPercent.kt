package app.aaps.plugins.automation.actions

import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.scenes.SceneAutomationApi
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcProfile
import app.aaps.core.utils.lenientDouble
import app.aaps.core.utils.lenientInt
import app.aaps.plugins.automation.AutomationStrings
import app.aaps.plugins.automation.elements.Comparator
import app.aaps.plugins.automation.elements.InputDuration
import app.aaps.plugins.automation.elements.InputPercent
import app.aaps.plugins.automation.triggers.Trigger
import app.aaps.plugins.automation.triggers.TriggerDeps
import app.aaps.plugins.automation.triggers.TriggerProfilePercent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ActionProfileSwitchPercent(
    aapsLogger: AAPSLogger,
    rh: TextResolver,
    pumpEnactResultProvider: () -> PumpEnactResult,
    private val profileFunction: ProfileFunction,
    // Only to build the Trigger precondition below.
    private val triggerDeps: TriggerDeps,
    private val sceneApi: SceneAutomationApi
) : Action(aapsLogger, rh, pumpEnactResultProvider) {


    var pct = InputPercent()
    var duration = InputDuration(30, InputDuration.TimeUnit.MINUTES)

    // Also no scene running: a running scene owns the profile until it ends
    override fun precondition(preceding: List<Action>): Trigger? =
        allOf(triggerDeps, TriggerProfilePercent(triggerDeps, 100.0, Comparator.Compare.IS_EQUAL), noSceneRunning(preceding, triggerDeps, sceneApi))

    override fun friendlyName(): TextRef = AutomationStrings.profilepercentage
    override fun shortDescription(): String =
        if (duration.value == 0) rh.gs(AutomationStrings.startprofileforever, pct.value.toInt())
        else rh.gs(CoreUiStrings.startprofile, pct.value.toInt(), duration.value)

    override fun composeIcon() = IcProfile
    override fun elementType() = ElementType.PROFILE_MANAGEMENT

    override suspend fun doAction(): PumpEnactResult {
        val switched = profileFunction.createProfileSwitch(
            durationInMinutes = duration.value,
            percentage = pct.value.toInt(),
            timeShiftInHours = 0,
            action = app.aaps.core.data.ue.Action.PROFILE_SWITCH,
            source = Sources.Automation,
            note = rh.gs(InterfacesStrings.confirmation_line, title, rh.gs(CoreUiStrings.startprofile, pct.value.toInt(), duration.value)),
            listValues = listOf(
                ValueWithUnit.Percent(pct.value.toInt()),
                ValueWithUnit.Minute(duration.value)
            )
        ) != null
        return if (switched) {
            pumpEnactResultProvider().success(true).comment(CoreUiStrings.ok)
        } else {
            // Say why in the automation log, not "OK" next to a failure.
            val reason = profileFunction.profileSwitchRefusal(duration.value, pct.value.toInt(), 0) ?: rh.gs(CoreUiStrings.invalid_profile)
            aapsLogger.error(LTag.AUTOMATION, "Final profile not valid: $reason")
            pumpEnactResultProvider().success(false).comment(reason)
        }
    }

    override fun hasDialog(): Boolean = true

    override fun toJSON(): String {
        val data = buildJsonObject {
            put("percentage", pct.value)
            put("durationInMinutes", duration.value)
        }
        return buildJsonObject {
            put("type", this@ActionProfileSwitchPercent::class.simpleName)
            put("data", data)
        }.toString()
    }

    override fun fromJSON(data: String): Action {
        val o = jsonOf(data)
        pct.value = o.lenientDouble("percentage")
        duration.value = o.lenientInt("durationInMinutes")
        return this
    }

    override suspend fun isValid(): Boolean =
        pct.value >= InputPercent.MIN &&
            pct.value <= InputPercent.MAX &&
            duration.value > 0
}