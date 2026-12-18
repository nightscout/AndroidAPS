package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.util.BigEndianByteBuffer

data class Id(val address: ByteArray) {
    init {
        require(address.size == 4)
    }

    /**
     * Used to obtain podId from controllerId
     * The original PDM seems to rotate over 3 Ids:
     * controllerID+1, controllerID+2 and controllerID+3
     */
    fun increment(): Id {
        val nodeId = address.copyOf()
        nodeId[3] = (nodeId[3].toInt() and -4).toByte()
        nodeId[3] = (nodeId[3].toInt() or PERIPHERAL_NODE_INDEX).toByte()
        return Id(nodeId)
    }

    override fun toString(): String {
        val asInt = BigEndianByteBuffer.wrap(address).getInt()
        return "$asInt/${address.toHex()}"
    }

    fun toLong(): Long {
        return BigEndianByteBuffer.wrap(address).getInt().toLong() and 0xffffffffL
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as Id

        return address.contentEquals(other.address)
    }

    override fun hashCode(): Int {
        return address.contentHashCode()
    }

    companion object {

        private const val PERIPHERAL_NODE_INDEX = 1

        fun fromInt(v: Int): Id {
            return Id(BigEndianByteBuffer.allocate(4).putInt(v).array())
        }

        fun fromLong(v: Long): Id {
            return Id(BigEndianByteBuffer.allocate(8).putLong(v).array().copyOfRange(4, 8))
        }
    }
}
