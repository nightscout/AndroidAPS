package app.aaps.plugins.source.libre2.nfc

import app.aaps.plugins.source.libre2.ports.Libre2NfcLink
import app.aaps.plugins.source.libre2.ports.Libre2NfcTag

/** How the test reaches [Libre2Nfc]: the scripted sensor as a tag that the phone gave to the app. */
internal class ScanOverNfc(private val sensor: ScriptedNfcSensor, private val isNfcV: Boolean = true) {

    var connects = 0
        private set
    var closes = 0
        private set

    /** The uid, info and memory that the recorder gets. */
    val raw = mutableListOf<Triple<ByteArray, ByteArray, ByteArray>>()

    private val tag = object : Libre2NfcTag {

        override val id: ByteArray get() = sensor.uid

        override suspend fun <T> connected(block: suspend (Libre2NfcLink) -> T): T {
            if (!isNfcV) throw NfcFailure.NotLibre()
            connects++
            try {
                return block(Libre2NfcLink { command -> sensor.receive(command) { throw NfcFailure.TagLost() } })
            } finally {
                closes++
            }
        }
    }

    suspend fun scan(enableStreaming: Boolean = false, allowActivation: Boolean = false, nowMillis: Long = 0): NfcScan =
        Libre2Nfc { uid, info, fram -> raw += Triple(uid, info, fram) }.scan(tag, enableStreaming, allowActivation, nowMillis)
}
