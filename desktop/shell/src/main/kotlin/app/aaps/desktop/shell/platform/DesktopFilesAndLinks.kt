package app.aaps.desktop.shell.platform

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.ui.UrlOpener
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.awt.Desktop
import java.io.File
import java.net.URI

/**
 * Opening a link or a folder, which needs the window system (AWT).
 *
 * The filesystem part of this group - the plugin permissions and the list of exported settings files -
 * needs no window, so it is in `:implementation` (`DesktopFiles.kt`) for every desktop JVM build.
 */

/**
 * Opens a link in the user's browser.
 *
 * `Desktop.browse` is the portable way and it works on Windows, macOS and most Linux desktops. Where
 * it is unavailable - a headless session, or a Linux box with no `xdg-open` - the URL is logged so
 * the user can still copy it, rather than nothing happening at all.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class DesktopUrlOpener(
    private val aapsLogger: AAPSLogger
) : UrlOpener {

    override fun open(url: String) {
        val opened = runCatching {
            if (!Desktop.isDesktopSupported()) return@runCatching false
            val desktop = Desktop.getDesktop()
            if (!desktop.isSupported(Desktop.Action.BROWSE)) return@runCatching false
            desktop.browse(URI(url))
            true
        }.getOrDefault(false)
        if (!opened) aapsLogger.error(LTag.CORE, "Could not open a browser; the link was: $url")
    }
}

/**
 * Shows a folder in the system file manager (Explorer, Finder, ...).
 *
 * The desktop has no folder to pick, so the "AAPS directory" row opens it instead. Where opening is
 * not possible the path is logged, the same fallback [DesktopUrlOpener] uses.
 */
fun openFolder(directory: File, aapsLogger: AAPSLogger) {
    val opened = runCatching {
        if (!Desktop.isDesktopSupported()) return@runCatching false
        val desktop = Desktop.getDesktop()
        if (!desktop.isSupported(Desktop.Action.OPEN)) return@runCatching false
        directory.mkdirs()
        desktop.open(directory)
        true
    }.getOrDefault(false)
    if (!opened) aapsLogger.error(LTag.CORE, "Could not open the folder; it is ${directory.path}")
}
