package app.aaps.pump.diaconn.pumplog

// A value of the pump log under a mask: `0xff` gives a byte as 0..255. As in `:pump:common`, an Android module.

internal infix fun Byte.and(mask: Int): Int = toInt() and mask
internal infix fun Short.and(mask: Int): Int = toInt() and mask
internal infix fun Int.and(mask: Long): Long = toLong() and mask
