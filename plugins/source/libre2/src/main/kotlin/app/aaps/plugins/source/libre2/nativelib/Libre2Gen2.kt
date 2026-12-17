package app.aaps.plugins.source.libre2.nativelib

/**
 * Libre 2 Plus (gen 2) security protocol, run in native code. Port of Juggluco Gen2Protocol.java.
 * A session is opened with [openSession] and must always be closed with [closeSession].
 */
object Libre2Gen2 {

    private const val OPEN = 0x7120
    private const val CLOSE = 0x9218
    private const val NFC_AUTH = 0x1928
    private const val BLE_AUTH = 0x1969
    private const val ACCEPT = 0x7319
    private const val READ_REPLY = 0x5731
    private const val EXPORT_META = 0x1801
    private const val DECRYPT_NFC = 0x1978
    private const val DECRYPT_BLE = 0x0305

    /** Returns a session number, or a negative value on error. */
    fun openSession(rootSlot: Int, uid: ByteArray): Int = Libre2Native.protocolControl(OPEN, rootSlot, uid, null)

    fun closeSession(session: Int) {
        if (session >= 0) Libre2Native.protocolControl(CLOSE, session, null, null)
    }

    fun nfcAuth(session: Int, command: Int, challenge: ByteArray): ByteArray? =
        Libre2Native.protocolResult(NFC_AUTH, session, byteArrayOf(0, command.toByte()), challenge)

    fun bleAuth(session: Int, command: Int, provisioning: ByteArray, challenge: ByteArray): ByteArray? =
        Libre2Native.protocolResult(BLE_AUTH, session, byteArrayOf(1, command.toByte()), provisioning.copyOfRange(0, 10) + challenge)

    fun acceptNfc(session: Int, response: ByteArray): Boolean = Libre2Native.protocolControl(ACCEPT, session, byteArrayOf(0), response) == 0

    fun acceptBle(session: Int, response: ByteArray): Boolean = Libre2Native.protocolControl(ACCEPT, session, byteArrayOf(1), response) == 0

    fun readNfcReply(session: Int, response: ByteArray, length: Int): ByteArray? =
        Libre2Native.protocolResult(READ_REPLY, session, byteArrayOf(0, length.toByte()), response)

    fun exportMeta(session: Int, length: Int): ByteArray? = Libre2Native.protocolResult(EXPORT_META, session, byteArrayOf(length.toByte()), null)

    fun decryptNfc(session: Int, firstBlock: Int, count: Int, encrypted: ByteArray): ByteArray? =
        Libre2Native.protocolResult(DECRYPT_NFC, session, byteArrayOf(firstBlock.toByte(), count.toByte()), encrypted)

    fun decryptBle(session: Int, encrypted: ByteArray): ByteArray? = Libre2Native.protocolResult(DECRYPT_BLE, session, encrypted, null)
}
