package app.aaps.wear.interaction.menus

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData.ActionResendData
import app.aaps.core.keys.BooleanKey
import app.aaps.wear.BuildConfig
import app.aaps.wear.R
import app.aaps.wear.interaction.actions.ScenePickerActivity
import app.aaps.wear.interaction.activities.BgGraphActivity
import app.aaps.wear.interaction.activities.LoopStatusActivity
import app.aaps.wear.interaction.utils.MenuListActivity
import app.aaps.wear.watchfaces.PushedFace
import app.aaps.wear.watchfaces.WatchFacePushHelper
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

class MainMenuActivity : MenuListActivity() {

    @Inject lateinit var watchFacePushHelper: WatchFacePushHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        setTitle(R.string.app_name)
        super.onCreate(savedInstanceState)
        rxBus.send(EventWearToMobile(ActionResendData("MainMenuListActivity")))
    }

    override fun onResume() {
        super.onResume()
        // The install entry only shows when the face is missing; verify against the live slot
        // state on every visit (the SP flag goes stale when the user uninstalls the face from
        // the watch settings)
        if (watchFacePushHelper.isSupported()) {
            lifecycleScope.launch {
                watchFacePushHelper.isFaceInstalled()
                refreshElements()
            }
        }
    }

    override fun provideTitleIcon(): Int = when (BuildConfig.FLAVOR) {
        "aapsclient", "aapsclient2", "aapsclient3" -> R.drawable.ic_aaps_client_light
        else                                        -> R.drawable.ic_aaps_light
    }

    override fun provideElements(): List<MenuItem> =
        ArrayList<MenuItem>().apply {
            if (!preferences.get(BooleanKey.WearControl)) {
                add(MenuItem(R.drawable.ic_settings, getString(R.string.menu_settings)))
                add(MenuItem(R.drawable.ic_sync, getString(R.string.menu_resync)))
            } else {
                // What the wearer does comes first, in the three groups of the phone's bottom bar: Treatments,
                // Scenes and Manage. Then what the wearer reads, and the settings last.
                // The calculator, eCarbs and the treatment dialog are in one list, see TreatmentMenuActivity.
                add(MenuItem(R.drawable.ic_treatments, getString(R.string.menu_treatments)))
                add(MenuItem(R.drawable.ic_scene_purple, getString(R.string.menu_scenes)))
                // Temp target, profile switch, running mode and prime/fill are in one list, see ManageMenuActivity
                add(MenuItem(R.drawable.ic_manage, getString(R.string.menu_manage)))
                add(MenuItem(R.drawable.ic_loop_closed, getString(R.string.loop_status)))
                // Only path to the BG graph for watchfaces without tiles/complications
                add(MenuItem(R.drawable.ic_bg_graph, getString(R.string.menu_bg_graph)))
                add(MenuItem(R.drawable.ic_status, getString(R.string.menu_status)))
                add(MenuItem(R.drawable.ic_settings, getString(R.string.menu_settings)))
            }
            // Bottom of the menu: only present on Wear OS 6+ (where CWF and the other code-based
            // faces cannot run) and only while the pushed face is not installed. Since each app
            // install/update pushes the face automatically, this is the recovery action for a
            // user who removed the face and wants it back before the next app update. While an
            // install runs the label switches to an inert "Installing…" so the tap is visibly
            // acknowledged (install can take a few seconds and a silent wait provokes second taps)
            if (watchFacePushHelper.isSupported() && !sp.getBoolean(WatchFacePushHelper.KEY_FACE_INSTALLED, false)) {
                // The entry installs whichever face is selected on the phone, so it shows that face
                val icon = when (watchFacePushHelper.selectedFace) {
                    PushedFace.WFS -> R.drawable.watchface_wfs
                    PushedFace.CWF -> R.drawable.watchface_custom
                    PushedFace.OVERVIEW -> R.drawable.watchface_overview
                }
                add(MenuItem(icon, getString(if (installing) R.string.menu_installing_watchface else R.string.menu_install_watchface)))
            }
        }

    override fun doAction(position: String) {
        when (position) {
            getString(R.string.loop_status)            -> startActivity(Intent(this, LoopStatusActivity::class.java))
            getString(R.string.menu_bg_graph)          -> startActivity(Intent(this, BgGraphActivity::class.java))
            getString(R.string.menu_treatments)        -> startActivity(Intent(this, TreatmentMenuActivity::class.java))
            getString(R.string.menu_scenes)            -> startActivity(Intent(this, ScenePickerActivity::class.java))
            getString(R.string.menu_manage)            -> startActivity(Intent(this, ManageMenuActivity::class.java))
            getString(R.string.menu_settings)          -> startActivity(Intent(this, PreferenceMenuActivity::class.java))
            getString(R.string.menu_status)            -> startActivity(Intent(this, StatusMenuActivity::class.java))
            getString(R.string.menu_resync)            -> rxBus.send(EventWearToMobile(ActionResendData("Re-Sync")))
            getString(R.string.menu_install_watchface) -> installWatchFace()
        }
    }

    private fun installWatchFace() {
        // Setting the installed face as active needs this runtime permission (the API's one-shot
        // permissionless activation is not reliable, e.g. already consumed) — ask first, then
        // install either way: without the grant the face still installs and is selectable in the
        // watch face picker
        if (ContextCompat.checkSelfPermission(this, SET_ACTIVE_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(SET_ACTIVE_PERMISSION), REQUEST_SET_ACTIVE_PERMISSION)
            return
        }
        doInstallWatchFace()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        if (requestCode == REQUEST_SET_ACTIVE_PERMISSION) doInstallWatchFace()
        else super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    // Double-tapping the menu entry must not race two installs (the loser finds the slot
    // occupied and reports a bogus failure); doAction runs on the main thread, so a plain flag is enough
    private var installing = false

    private fun doInstallWatchFace() {
        if (installing) return
        installing = true
        refreshElements()
        lifecycleScope.launch {
            try {
                val success = watchFacePushHelper.installOrUpdate(activate = true)
                val message = when {
                    !success                           -> R.string.watchface_install_failed
                    watchFacePushHelper.isFaceActive() -> R.string.watchface_installed_active
                    else                               -> R.string.watchface_installed_select
                }
                Toast.makeText(this@MainMenuActivity, getString(message), Toast.LENGTH_SHORT).show()
            } finally {
                installing = false
                refreshElements()
            }
        }
    }

    companion object {

        private const val SET_ACTIVE_PERMISSION = "com.google.wear.permission.SET_PUSHED_WATCH_FACE_AS_ACTIVE"
        private const val REQUEST_SET_ACTIVE_PERMISSION = 1
    }
}
