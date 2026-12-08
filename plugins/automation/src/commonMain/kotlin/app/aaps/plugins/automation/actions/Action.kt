package app.aaps.plugins.automation.actions

import androidx.compose.ui.graphics.vector.ImageVector
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.utils.lenientString
import app.aaps.plugins.automation.triggers.Trigger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * One step an automation performs.
 * Dependencies now arrive through the constructor, supplied by [ActionFactory], which owns the
 * type-name-to-constructor mapping. The three below are needed by every action; anything else a
 * specific action needs is on its own constructor, where it is visible.
 */
abstract class Action(
    val aapsLogger: AAPSLogger,
    val rh: TextResolver,
    val pumpEnactResultProvider: () -> PumpEnactResult
) {

    /**
     * What must be true for this action to run, or null. [preceding] are the actions of the same rule that run
     * before this one, in run order. An earlier action can end a state this one needs ended, Stop temp target
     * before Start temp target for example: then the condition is not needed for the rule to start. With no
     * [preceding] it is the condition on the state as it is now, which the rule checks again right before this
     * action runs.
     */
    open fun precondition(preceding: List<Action>): Trigger? = null

    /**
     * True for an action that runs before the other actions of its rule, wherever it was added. The rule keeps
     * its actions in run order, see `AutomationEventObject.addAction`.
     */
    open val runsFirst: Boolean = false

    abstract fun friendlyName(): TextRef
    abstract fun shortDescription(): String
    abstract suspend fun doAction(): PumpEnactResult
    abstract fun isValid(): Boolean

    /**
     * Compose-native icon. Override in leaf actions to return a Material-Icons
     * [ImageVector] or a project `Ic*`.
     */
    open fun composeIcon(): ImageVector = elementType().icon()

    /** Semantic UI type for this action. Used to resolve theme-aware colors and icons. */
    open fun elementType(): ElementType = ElementType.AAPS

    var title = ""

    open fun hasDialog(): Boolean = false

    open fun toJSON(): String =
        buildJsonObject { put("type", this@Action::class.simpleName) }.toString()

    open fun fromJSON(data: String): Action = this

    /**
     * Parses a stored `data` block. Returns an empty object on anything unparseable, so a single bad
     * action degrades to its defaults instead of taking the whole automation list down - the same
     * thing org.json's lenient readers did before.
     */
    protected fun jsonOf(data: String): JsonObject =
        runCatching { Json.parseToJsonElement(data).jsonObject }.getOrElse { JsonObject(emptyMap()) }

    fun apply(a: Action) {
        val obj = jsonOf(a.toJSON())
        val type = obj.lenientString("type")
        val data = obj["data"] as? JsonObject ?: return
        if (type == this::class.simpleName) fromJSON(data.toString())
    }

}
