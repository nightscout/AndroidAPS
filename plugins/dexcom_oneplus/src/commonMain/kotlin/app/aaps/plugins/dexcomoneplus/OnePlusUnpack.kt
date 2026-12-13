package app.aaps.plugins.dexcomoneplus

/**
 * Unpacks [packed] data.
 *
 * @param gzip true for gzip data, false for zlib data
 * @param maxBytes the most the result may have
 * @return the data, or null when it is damaged or unpacks to more than [maxBytes]
 */
internal expect fun onePlusUnpack(packed: ByteArray, gzip: Boolean, maxBytes: Int): ByteArray?
