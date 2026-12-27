package app.aaps.plugins.sync.healthconnect.compose

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.sync.SyncStrings
import app.aaps.plugins.sync.healthconnect.HealthConnectStore
import app.aaps.plugins.sync.healthconnect.HealthConnectSync
import kotlinx.coroutines.launch

/** The screen of the plugin: whether AAPS may write to Health Connect, and the way to allow it. */
internal class HealthConnectComposeContent(
    private val sync: HealthConnectSync,
    private val dateUtil: DateUtil
) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val state by sync.state.collectAsStateWithLifecycle()
        val title = stringResource(SyncStrings.health_connect)

        LaunchedEffect(Unit) {
            setToolbarConfig(
                ToolbarConfig(
                    title = title,
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiStrings.back))
                        }
                    },
                    actions = {}
                )
            )
        }

        // Also after the user comes back from Health Connect, where the permission can be given or taken away
        LifecycleResumeEffect(sync) {
            scope.launch { sync.checkAccess() }
            onPauseOrDispose { }
        }

        val requestPermission = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            scope.launch {
                sync.checkAccess()
                if (HealthConnectStore.WRITE_PERMISSION in granted) sync.sync()
            }
        }

        HealthConnectScreenContent(
            state = state,
            lastValue = state.lastValueAt?.let(dateUtil::dateAndTimeString),
            onAllow = { requestPermission.launch(setOf(HealthConnectStore.WRITE_PERMISSION)) },
            onOpenHealthConnect = {
                try {
                    context.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    scope.launch { sync.checkAccess() }
                }
            }
        )
    }
}
