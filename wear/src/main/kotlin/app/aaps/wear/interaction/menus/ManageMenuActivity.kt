package app.aaps.wear.interaction.menus

import android.content.Intent
import android.os.Bundle
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.wear.R
import app.aaps.wear.interaction.actions.RunningModePickerActivity
import app.aaps.wear.interaction.actions.ScenePickerActivity
import app.aaps.wear.interaction.actions.TempTargetPickerActivity
import app.aaps.wear.interaction.actions.sceneRuns
import app.aaps.wear.interaction.utils.MenuListActivity

/**
 * What the wearer sets up for a time, in one list: temp target, profile switch, running mode and, when it is
 * switched on in the settings, prime/fill. They were rows of the main menu before. "Manage" in the main menu opens
 * it, as the Manage button of the phone's overview opens these on the phone.
 */
class ManageMenuActivity : MenuListActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTitle(R.string.menu_manage)
        super.onCreate(savedInstanceState)
    }

    override fun provideElements(): List<MenuItem> =
        ArrayList<MenuItem>().apply {
            add(MenuItem(R.drawable.ic_temptarget_flat, getString(R.string.loop_status_temp_target)))
            add(MenuItem(R.drawable.ic_profile_switch, getString(R.string.status_profile_switch)))
            // Only path to the running mode for watchfaces without tiles/complications
            add(MenuItem(R.drawable.ic_loop_closed_white, getString(R.string.label_running_mode_title)))
            if (sp.getBoolean(R.string.key_prime_fill, false))
                add(MenuItem(R.drawable.ic_canula, getString(R.string.menu_prime_fill)))
        }

    override fun doAction(position: String) {
        when (position) {
            getString(R.string.loop_status_temp_target)  -> openPicker(TempTargetPickerActivity::class.java)
            // The running scene owns the profile, and the phone would refuse a profile switch. The wearer goes to
            // the scene picker, where the profile percentage of the scene is changed, as on the phone.
            getString(R.string.status_profile_switch)    ->
                if (sceneRuns(sp)) openPicker(ScenePickerActivity::class.java)
                // The answer of the phone opens the profile picker. The phone sends the use back with it.
                else rxBus.send(
                    EventWearToMobile(
                        EventData.ActionProfileSwitchSendInitialData(System.currentTimeMillis(), EventData.ActionProfileSwitchSendInitialData.Use.OPEN_FROM_MENU)
                    )
                )

            getString(R.string.label_running_mode_title) -> openPicker(RunningModePickerActivity::class.java)
            getString(R.string.menu_prime_fill)          -> startActivity(Intent(this, FillMenuActivity::class.java))
        }
    }
}
