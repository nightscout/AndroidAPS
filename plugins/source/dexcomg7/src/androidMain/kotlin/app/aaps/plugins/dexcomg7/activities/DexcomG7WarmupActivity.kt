package app.aaps.plugins.dexcomg7.activities

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.MetroAppCompatActivity
import app.aaps.plugins.dexcomg7.compose.DexcomG7WarmupScreen
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.setContext
import app.aaps.plugins.dexcomg7.phoneBluetoothOn
import app.aaps.plugins.source.activities.CgmDriverLogActivity
import dev.zacsweers.metro.Inject
import java.text.DateFormat
import java.util.Date

/**
 * The Android window around the warm-up screen, [DexcomG7WarmupScreen].
 *
 * What stays here is what needs Android: the driver log screen, the start and status Activities to
 * open, the `Context` the driver and the slot store need, and the phone's own time format.
 */
class DexcomG7WarmupActivity : MetroAppCompatActivity() {

    @Inject lateinit var preferences: Preferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Other apps may not draw over this screen: an overlay could hide what a tap really does, here on a
        // sensor (start, pre-soak, switch). Same as ComposeMainActivity. Needs HIDE_OVERLAY_WINDOWS.
        window.setHideOverlayWindows(true)
        setContent {
            CompositionLocalProvider(LocalPreferences provides preferences) {
                AapsTheme {
                    DexcomG7WarmupScreen(
                        storedSession = {
                            G7SensorStore(
                                applicationContext,
                                G7CgmDrivers.storeNamespace(SensorSlot.PRODUCTION),
                            ).load()
                        },
                        onBack = { finish() },
                        onRetry = {
                            val driver = G7CgmDrivers.default()
                            driver.setContext(applicationContext)
                            (driver as? G7CgmDriverReal)?.resumeStoredSession()
                        },
                        onOpenLog = {
                            startActivity(
                                CgmDriverLogActivity.intent(this, setOf(G7LogMarkers.TAG))
                            )
                        },
                        onOpenStart = {
                            startActivity(Intent(this, DexcomG7StartActivity::class.java))
                        },
                        bluetoothOn = { phoneBluetoothOn(applicationContext) },
                        formatTime = { epochMs -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochMs)) },
                    )
                }
            }
        }
    }
}
