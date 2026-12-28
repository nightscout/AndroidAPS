package app.aaps.core.ui.compose

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * The screen currently in front, to present something on. Only on the main thread.
 *
 * Walking down from the root rather than presenting on the root itself: a sheet may already be open, and presenting on
 * a controller that is itself covered does nothing at all - silently, which is the worst way for this to fail.
 */
fun topViewController(): UIViewController? {
    var controller = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return null
    while (true) {
        controller = controller.presentedViewController ?: return controller
    }
}

/**
 * Offers [items] (texts or file URLs) in the iOS share sheet: mail, Files, AirDrop, whatever the user has. Only on the
 * main thread.
 *
 * @return false when there is no screen to show it on. True says that the sheet is open, not that anything was sent.
 */
@OptIn(ExperimentalForeignApi::class)
fun showShareSheet(items: List<Any>): Boolean {
    val host = topViewController() ?: return false
    val share = UIActivityViewController(activityItems = items, applicationActivities = null)
    // An iPad shows this as a popover, and presenting one with nowhere to point it raises.
    share.popoverPresentationController?.let { popover ->
        popover.sourceView = host.view
        popover.sourceRect = host.view.bounds
    }
    host.presentViewController(share, animated = true, completion = null)
    return true
}

/** Opens this app's page in the Settings app. iOS asks for a permission once; after a refusal only that page helps. */
fun openAppSettings() {
    val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
    dispatch_async(dispatch_get_main_queue()) {
        UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any?>(), completionHandler = null)
    }
}
