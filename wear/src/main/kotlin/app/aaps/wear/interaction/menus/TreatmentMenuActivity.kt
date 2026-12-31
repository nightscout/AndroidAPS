package app.aaps.wear.interaction.menus

import android.content.Intent
import android.os.Bundle
import app.aaps.wear.R
import app.aaps.wear.interaction.actions.ECarbActivity
import app.aaps.wear.interaction.actions.TreatmentActivity
import app.aaps.wear.interaction.actions.WizardActivity
import app.aaps.wear.interaction.utils.MenuListActivity

/**
 * The dialogs that give insulin or carbs, in one list: the calculator, eCarbs and the treatment dialog. They were
 * three rows of the main menu before. "Treatments" in the main menu opens it.
 */
class TreatmentMenuActivity : MenuListActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTitle(R.string.menu_treatments)
        super.onCreate(savedInstanceState)
    }

    override fun provideElements(): List<MenuItem> =
        ArrayList<MenuItem>().apply {
            if (sp.getBoolean(R.string.key_show_wizard, true))
                add(MenuItem(R.drawable.ic_calculator, getString(R.string.menu_wizard)))
            add(MenuItem(R.drawable.ic_carbs_orange, getString(R.string.menu_ecarb)))
            add(MenuItem(R.drawable.ic_bolus_carbs, getString(R.string.menu_treatment)))
        }

    override fun doAction(position: String) {
        when (position) {
            getString(R.string.menu_wizard)    -> startActivity(Intent(this, WizardActivity::class.java))
            getString(R.string.menu_ecarb)     -> startActivity(Intent(this, ECarbActivity::class.java))
            getString(R.string.menu_treatment) -> startActivity(Intent(this, TreatmentActivity::class.java))
        }
    }
}
