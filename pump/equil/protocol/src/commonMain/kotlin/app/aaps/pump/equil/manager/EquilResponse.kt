package app.aaps.pump.equil.manager

/** The BLE packets of one message, in their order. */
class EquilResponse(val cmdCreateTime: Long) {

    val send: MutableList<ByteArray> = mutableListOf()
    var error_message: String? = null
    var delay: Long = 20

    fun hasError(): Boolean {
        return error_message != null
    }

    fun add(packet: ByteArray) {
        send.add(packet)
    }

    fun shouldDelay(): Boolean = delay > 0
}


