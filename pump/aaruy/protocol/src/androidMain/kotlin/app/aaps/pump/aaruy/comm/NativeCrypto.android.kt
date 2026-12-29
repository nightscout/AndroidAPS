package app.aaps.pump.aaruy.comm

class NativeCrypto {

    external fun encrypt(source: ByteArray, type: Int): ByteArray?
    external fun decrypt(encrypted: ByteArray, type: Int): ByteArray?

    companion object {
        init {
            System.loadLibrary("nativecrypto") // 对应 libnativecrypto.so
        }
    }
}