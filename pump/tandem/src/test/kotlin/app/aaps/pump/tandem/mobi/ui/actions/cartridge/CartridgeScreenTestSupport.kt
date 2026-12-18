package app.aaps.pump.tandem.mobi.ui.actions.cartridge

import android.content.Context
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.siteRotation.BodyType
import app.aaps.pump.tandem.common.comm.ui.CoreCartridgeActionsModel
import app.aaps.pump.tandem.common.comm.ui.CoreCartridgeActionsModelInterface
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.shared.tests.AAPSLoggerTest
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.NotificationBundle
import com.jwoglom.pumpx2.pump.messages.models.NotificationEnum
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.mockito.Mockito.RETURNS_DEFAULTS
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.stubbing.Answer
import java.util.Collections

/*
 * Shared parts of the cartridge screen tests. The screens get their texts from a ResourceHelper, send
 * pump commands through a function and read the pump state from the TandemUIDataStore. The parts here
 * replace the pump link, the ResourceHelper and the view model.
 */

/**
 * A fake pump link. It records every message that a screen sends, in order. [onSend] runs for each
 * sent list, so a test can act as the pump and change the data store. The screens send from the main
 * thread, so [onSend] can set LiveData with `.value =`.
 */
internal class FakePumpLink {

    val sent: MutableList<Message> = Collections.synchronizedList(mutableListOf())

    /** What the link answers: true = the command was sent. */
    var result = true

    var onSend: (List<Message>) -> Unit = {}

    val send: (List<Message>) -> Boolean = { messages ->
        sent.addAll(messages)
        onSend(messages)
        result
    }

    fun count(type: Class<out Message>): Int = synchronized(sent) { sent.count { type.isInstance(it) } }

    fun <T : Message> all(type: Class<T>): List<T> = synchronized(sent) { sent.filterIsInstance(type) }
}

/**
 * A ResourceHelper that gives the real string resources. Like `ResourceHelperImpl`, it does not throw
 * when a format argument does not fit the format: it returns "FAILED to get string <name>", so a test
 * sees the same text that the user sees.
 */
internal fun realStringsResourceHelper(context: Context): ResourceHelper = mock(defaultAnswer = Answer { invocation ->
    val method = invocation.method
    if (method.name == "gs" && method.parameterTypes.firstOrNull() == Int::class.javaPrimitiveType) {
        val id = invocation.arguments[0] as Int
        val args = invocation.arguments.drop(1).toTypedArray()
        try {
            context.getString(id, *args)
        } catch (_: Exception) {
            "FAILED to get string ${context.resources.getResourceEntryName(id)}"
        }
    } else {
        RETURNS_DEFAULTS.answer(invocation)
    }
})

/** A notification bundle that holds the given alerts and alarms. */
internal fun notificationsOf(vararg items: NotificationEnum): NotificationBundle {
    val bundle: NotificationBundle = mock()
    whenever(bundle.get()).thenReturn(items.toList())
    return bundle
}

/**
 * A model for the screens that take [CoreCartridgeActionsModelInterface]. It records the calls the
 * screens make, so a test can check them.
 */
internal class RecordingCartridgeModel(
    override val showSiteLocationStep: Boolean = false,
    notificationHidden: Boolean = false
) : CoreCartridgeActionsModelInterface {

    /** The calls, in order. `setTime` is left out, because a screen calls it at each recomposition. */
    val calls: MutableList<String> = mutableListOf()

    private val hidden = MutableStateFlow(notificationHidden)
    override val hideNotification: StateFlow<Boolean> = hidden

    override val siteLocation = MutableStateFlow(TE.Location.NONE)
    override val siteArrow = MutableStateFlow(TE.Arrow.NONE)

    override fun hideNotifications() {
        calls += "hideNotifications"
        hidden.value = true
    }

    override fun setTime() {}

    override fun updateSiteLocation(location: TE.Location) {
        siteLocation.value = location
    }

    override fun updateSiteArrow(arrow: TE.Arrow) {
        siteArrow.value = arrow
    }

    override fun completeSiteLocation() {
        calls += "completeSiteLocation"
        hidden.value = false
    }

    override fun skipSiteLocation() {
        calls += "skipSiteLocation"
        hidden.value = false
    }

    override fun bodyType(): BodyType = BodyType.MAN

    override fun siteRotationEntries(): List<TE> = emptyList()
}

/**
 * The real [CoreCartridgeActionsModel] with mocked parts, set up as in `CoreCartridgeActionsModelUnitTest`.
 * Use it for the screens that need the class and not the interface.
 */
internal class RealCartridgeModel {

    val insulinManager: InsulinManager = mock()
    val profileFunction: ProfileFunction = mock()
    val preferences: Preferences = mock()
    val dbDataHandler: DbDataHandler = mock()
    val persistenceLayer: PersistenceLayer = mock()

    private val aapsLogger = AAPSLoggerTest()
    private val pumpStatus = TandemPumpStatus(mock<RxBus>(), preferences, aapsLogger)

    val model = CoreCartridgeActionsModel(aapsLogger, pumpStatus, insulinManager, profileFunction, preferences, dbDataHandler, persistenceLayer)

    /** Gives the model two insulins, so the change cartridge screen shows the insulin step. */
    fun withTwoInsulins(active: ICfg, other: ICfg) {
        whenever(insulinManager.insulins).thenReturn(arrayListOf(active, other))
        val profile: EffectiveProfile = mock()
        whenever(profile.iCfg).thenReturn(active)
        runBlocking { whenever(profileFunction.getProfile()).thenReturn(profile) }
        model.loadInsulins()
    }
}
