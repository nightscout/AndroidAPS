package app.aaps.wear.interaction.menus

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.wear.R
import app.aaps.wear.interaction.actions.ECarbActivity
import app.aaps.wear.interaction.actions.TreatmentActivity
import app.aaps.wear.interaction.actions.WizardActivity
import app.aaps.wear.interaction.utils.MenuListActivity
import app.aaps.wear.tile.Action
import app.aaps.wear.tile.source.QuickWizardSource
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineStart

/**
 * What gives insulin or carbs, in one list. "Treatments" in the main menu opens it.
 *
 * The QuickWizard entries that are valid now come first, as in the Treatments sheet of the phone. They are the
 * buttons of the QuickWizard tile, from [QuickWizardSource], and a row does the same as the button. Then, under a
 * thin line, the calculator, eCarbs and the treatment dialog, which were three rows of the main menu before.
 */
class TreatmentMenuActivity : MenuListActivity() {

    @Inject lateinit var quickWizardSource: QuickWizardSource

    /** The QuickWizard buttons of the rows that the list shows, by the key of their row */
    private var quickWizardButtons: Map<String, Action> = emptyMap()

    /** The entries that the phone sent while the list is open. Null: the list uses the entries that the watch stored. */
    private var entriesFromPhone: EventData.QuickWizard? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        setTitle(R.string.menu_treatments)
        super.onCreate(savedInstanceState)
        // The main menu asks the phone for its data when it opens, so a new list of entries often comes while this
        // list is open. The rows are made from the message itself: the stored list can still be the one before it
        // at this moment, because another part of the app stores it. lifecycleScope is Main and dies with the activity.
        rxBus.toFlow(EventData.QuickWizard::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                entriesFromPhone = it
                refreshElements()
            }
    }

    override fun provideElements(): List<MenuItem> {
        val entries = entriesFromPhone ?: quickWizardSource.currentEntries()
        quickWizardButtons = quickWizardSource.getSelectedActions(entries).mapNotNull { button -> quickWizardKey(button)?.let { it to button } }.toMap()
        val dialogs = buildList {
            if (sp.getBoolean(R.string.key_show_wizard, true)) add(R.drawable.ic_calculator to getString(R.string.menu_wizard))
            add(R.drawable.ic_carbs_orange to getString(R.string.menu_ecarb))
            add(R.drawable.ic_bolus_carbs to getString(R.string.menu_treatment))
        }
        return treatmentRows(quickWizardButtons, dialogs)
    }

    override fun doAction(position: String) {
        quickWizardButtons[position]?.let { return open(it) }
        when (position) {
            getString(R.string.menu_wizard)    -> startActivity(Intent(this, WizardActivity::class.java))
            getString(R.string.menu_ecarb)     -> startActivity(Intent(this, ECarbActivity::class.java))
            getString(R.string.menu_treatment) -> startActivity(Intent(this, TreatmentActivity::class.java))
        }
    }

    /**
     * Back on the list: an entry can start or end with the time, so the rows are made again. From the stored
     * entries, which are the newest ones by now.
     */
    override fun onShownAgain() {
        entriesFromPhone = null
        refreshElements()
    }

    companion object {

        private const val QUICK_WIZARD_KEY = "quickwizard:"

        /**
         * The key of the row of a QuickWizard button. It has the id of the entry in it, not the name: two entries
         * can have the same name, and an entry can have the name of a dialog row. Null for a button that is not a
         * QuickWizard request.
         */
        internal fun quickWizardKey(button: Action): String? =
            (button.action as? EventData.ActionQuickWizardPreCheck)?.let { QUICK_WIZARD_KEY + it.guid }

        /**
         * The rows of the list: one row for each QuickWizard button, with the amount as its second line, and then
         * the [dialogs] as icon and name. The first dialog row has a line above it when there are QuickWizard rows.
         */
        internal fun treatmentRows(quickWizardButtons: Map<String, Action>, dialogs: List<Pair<Int, String>>): List<MenuItem> =
            quickWizardButtons.map { (key, button) ->
                MenuItem(actionIcon = button.iconRes, actionItem = button.buttonText.orEmpty(), secondaryLabel = button.buttonTextSub, key = key)
            } + dialogs.mapIndexed { index, (icon, name) ->
                MenuItem(actionIcon = icon, actionItem = name, dividerAbove = index == 0 && quickWizardButtons.isNotEmpty())
            }
    }
}
