package app.aaps.pump.ap550s.comm

interface MessageHashTableBase {
    fun put(message: MessageBase)
    fun findMessage(command: Int): MessageBase
}
