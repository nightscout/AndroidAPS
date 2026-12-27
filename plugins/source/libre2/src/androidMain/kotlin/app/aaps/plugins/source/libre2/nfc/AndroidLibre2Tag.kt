package app.aaps.plugins.source.libre2.nfc

import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.NfcV
import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import app.aaps.plugins.source.libre2.Libre2LogMarkers.NFC
import app.aaps.plugins.source.libre2.ports.Libre2NfcLink
import app.aaps.plugins.source.libre2.ports.Libre2NfcTag
import java.io.IOException

/** A tag that Android gave to the app. Its calls block. */
class AndroidLibre2Tag(private val tag: Tag) : Libre2NfcTag {

    override val id: ByteArray get() = tag.id

    override suspend fun <T> connected(block: suspend (Libre2NfcLink) -> T): T {
        val nfc = NfcV.get(tag) ?: run {
            Libre2Log.e("$ERROR: NFC tag is not NfcV, not a Libre sensor")
            throw NfcFailure.NotLibre()
        }
        return try {
            nfc.use {
                nfc.connect()
                block(Libre2NfcLink { command -> nfc.send(command) })
            }
        } catch (e: IOException) {
            throw NfcFailure.ReadFailed("connection", e)
        }
    }

    private fun NfcV.send(command: ByteArray): ByteArray? =
        try {
            transceive(command)
        } catch (e: TagLostException) {
            throw NfcFailure.TagLost(e)
        } catch (e: IOException) {
            Libre2Log.w("$NFC: transceive failed cmd=0x${(command.getOrNull(1)?.toInt() ?: 0).and(0xff).toString(16)}: ${e.message}")
            null
        }
}
