package app.aaps.plugins.source.libre2.platform

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import app.aaps.plugins.source.libre2.R
import app.aaps.plugins.source.libre2.nfc.AndroidLibre2Tag
import app.aaps.plugins.source.libre2.ports.Libre2Phone
import app.aaps.plugins.source.libre2.ports.Libre2Tag

class AndroidLibre2Phone(private val context: Context) : Libre2Phone {

    override fun isNfcOn(): Boolean? = NfcAdapter.getDefaultAdapter(context)?.isEnabled

    override fun isBluetoothAllowed(): Boolean =
        BLUETOOTH_PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun isBluetoothOn(): Boolean = context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != false

    override fun openNfcSettings() = open(Intent(Settings.ACTION_NFC_SETTINGS))

    /** Opens the Android share sheet with the log as plain text. */
    override fun shareLog(text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
        open(Intent.createChooser(send, context.getString(R.string.libre2_log_share)))
    }

    // The context is the one of the app, not of a screen, so Android wants a task for it.
    private fun open(intent: Intent) = context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    @Composable
    override fun NfcReader(onTag: (Libre2Tag) -> Unit) {
        val activity = LocalActivity.current ?: return
        val currentOnTag by rememberUpdatedState(onTag)
        DisposableEffect(activity) {
            val adapter = NfcAdapter.getDefaultAdapter(activity)
            adapter?.enableReaderMode(
                activity,
                { tag -> currentOnTag(AndroidLibre2Tag(tag)) },
                NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
                null
            )
            onDispose { adapter?.disableReaderMode(activity) }
        }
    }

    /** Android stops asking after two refusals: then the app settings open instead. */
    @Composable
    override fun rememberPermissionRequest(onAnswer: () -> Unit): () -> Unit {
        val activity = LocalActivity.current
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            onAnswer()
            if (activity != null && granted.any { (permission, allowed) -> !allowed && !activity.shouldShowRequestPermissionRationale(permission) })
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
        }
        return { launcher.launch(BLUETOOTH_PERMISSIONS) }
    }

    private companion object {

        val BLUETOOTH_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
    }
}
