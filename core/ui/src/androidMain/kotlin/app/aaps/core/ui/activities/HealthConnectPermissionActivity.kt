package app.aaps.core.ui.activities

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.res.stringResource
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.lifecycle.lifecycleScope
import app.aaps.core.interfaces.di.FeatureMemberInjectors
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.R
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.MetroAppCompatActivity
import app.aaps.core.ui.compose.dialogs.OkDialog
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ClassKey
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.MembersInjector
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class HealthConnectPermissionActivity : MetroAppCompatActivity() {

    @Inject lateinit var preferences: Preferences
    @Inject lateinit var aapsLogger: AAPSLogger

    private val writePermission = HealthPermission.getWritePermission(BloodGlucoseRecord::class)
    private var errorMessageRes = 0
    private var permissionRequestStarted = false

    private val requestPermission = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        val allowed = writePermission in granted
        preferences.put(BooleanKey.BgSourceExportToHealthConnect, allowed)
        if (allowed) finish() else showError(R.string.health_connect_permission_denied)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences.put(BooleanKey.BgSourceExportToHealthConnect, false)
        errorMessageRes = savedInstanceState?.getInt(ERROR_MESSAGE) ?: 0
        permissionRequestStarted = savedInstanceState?.getBoolean(PERMISSION_REQUEST_STARTED) ?: false
        if (errorMessageRes != 0) {
            showError(errorMessageRes)
            return
        }
        if (permissionRequestStarted) return
        lifecycleScope.launch {
            try {
                if (HealthConnectClient.getSdkStatus(this@HealthConnectPermissionActivity) != HealthConnectClient.SDK_AVAILABLE) {
                    showError(R.string.health_connect_unavailable)
                    return@launch
                }
                val granted = HealthConnectClient.getOrCreate(this@HealthConnectPermissionActivity).permissionController.getGrantedPermissions()
                if (writePermission in granted) {
                    preferences.put(BooleanKey.BgSourceExportToHealthConnect, true)
                    finish()
                } else {
                    permissionRequestStarted = true
                    requestPermission.launch(setOf(writePermission))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.BGSOURCE, "Requesting Health Connect permission failed", e)
                showError(R.string.health_connect_permission_failed)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(ERROR_MESSAGE, errorMessageRes)
        outState.putBoolean(PERMISSION_REQUEST_STARTED, permissionRequestStarted)
        super.onSaveInstanceState(outState)
    }

    private fun showError(@StringRes messageRes: Int) {
        errorMessageRes = messageRes
        preferences.put(BooleanKey.BgSourceExportToHealthConnect, false)
        setContent {
            CompositionLocalProvider(LocalPreferences provides preferences) {
                AapsTheme {
                    OkDialog(
                        title = stringResource(R.string.health_connect_permissions_title),
                        message = stringResource(messageRes),
                        onDismiss = ::finish
                    )
                }
            }
        }
    }

    private companion object {

        const val ERROR_MESSAGE = "error_message"
        const val PERMISSION_REQUEST_STARTED = "permission_request_started"
    }
}

@ContributesTo(AppScope::class)
@BindingContainer
object HealthConnectMemberInjectors {

    @Provides
    @FeatureMemberInjectors
    @IntoMap
    @ClassKey(HealthConnectPermissionActivity::class)
    fun bindHealthConnectPermissionActivity(injector: MembersInjector<HealthConnectPermissionActivity>): MembersInjector<*> = injector
}
