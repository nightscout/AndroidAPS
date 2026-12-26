package app.aaps.plugins.dexcomg7.compose

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import app.aaps.plugins.dexcomg7.G7BlePermissions

/** After two refusals Android shows no question any more, and only the settings page of the app helps. */
@Composable
internal actual fun rememberG7PermissionRequest(onAnswer: () -> Unit): () -> Unit {
    val activity = LocalActivity.current
    // Android wants a reason to be shown exactly while it would still show its question again.
    fun mayAskAgain() = activity != null && G7BlePermissions.REQUIRED.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
    var couldAskAgain by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        if (activity != null && answers.values.any { !it } && !couldAskAgain && !mayAskAgain()) {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
            )
        }
        onAnswer()
    }
    return {
        couldAskAgain = mayAskAgain()
        launcher.launch(G7BlePermissions.REQUIRED)
    }
}
