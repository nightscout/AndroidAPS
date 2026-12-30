package app.aaps.plugins.sync.nfcCommands

import app.aaps.core.interfaces.bolus.MasterActionExecutor
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * State that outlives a single [app.aaps.plugins.sync.nfcCommands.actions.NfcAction] but belongs to no
 * single one of them.
 *
 * Both members used to sit on `NfcCommandsPlugin`, which meant every action had to be handed the whole
 * plugin to reach them. They are here so an action can ask for this and nothing else.
 */
@SingleIn(AppScope::class)
@Inject
class NfcRuntimeState() {

    /**
     * When the last bolus was delivered through NFC, used for the remote bolus cooldown that
     * `Constants.remoteBolusMinDistance` defines. Shared because the wizard and the plain bolus must
     * respect one another's deliveries.
     */
    var lastRemoteBolusTime: Long = 0

    /**
     * The dose the bolus wizard previewed, parked between the confirmation dialog and execution so
     * that execution commits the exact dose that was shown, by id, rather than recalculating it.
     *
     * Keyed by the action's parameters, because one tag may carry more than one wizard command.
     */
    private val wizardPreviews = mutableMapOf<String, MasterActionExecutor.PrepareResult.Preview>()

    fun setWizardPreview(key: String, preview: MasterActionExecutor.PrepareResult.Preview) {
        wizardPreviews[key] = preview
    }

    fun getWizardPreview(key: String): MasterActionExecutor.PrepareResult.Preview? = wizardPreviews[key]

    /**
     * The wizard commands whose preview found nothing to deliver ("No insulin required"), with the same keys as the
     * previews. Their execution is a success with nothing to do, so the next commands of the tag still run.
     */
    private val wizardNothingToDeliver = mutableSetOf<String>()

    fun setWizardNothingToDeliver(key: String) {
        wizardNothingToDeliver += key
    }

    fun isWizardNothingToDeliver(key: String): Boolean = key in wizardNothingToDeliver

    /** Called before a chain starts and after it finishes, so nothing leaks between scans. */
    fun clearWizardPreviews() {
        wizardPreviews.clear()
        wizardNothingToDeliver.clear()
    }
}
