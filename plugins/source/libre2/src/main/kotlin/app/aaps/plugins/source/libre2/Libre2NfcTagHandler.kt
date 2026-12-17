package app.aaps.plugins.source.libre2

import android.nfc.Tag
import app.aaps.core.interfaces.source.NfcTagHandler
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding

/** Gives a tag that opened the app to the Libre 2 screen, only while Libre 2 is the BG source. */
@ContributesIntoSet(AppScope::class, binding = binding<NfcTagHandler>())
@Inject
class Libre2NfcTagHandler(private val manager: Libre2Manager) : NfcTagHandler {

    override fun offerTag(tag: Tag): String? = Libre2SourcePlugin::class.simpleName?.takeIf { manager.offerTag(tag) }
}
