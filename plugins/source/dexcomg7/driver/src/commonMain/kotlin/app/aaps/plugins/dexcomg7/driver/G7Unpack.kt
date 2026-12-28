package app.aaps.plugins.dexcomg7.driver

/**
 * Unpacks [packed] data.
 *
 * @param gzip true for gzip data, false for zlib data
 * @param maxBytes the most the result may have
 * @return the data, or null when it is damaged or unpacks to more than [maxBytes]
 */
internal expect fun g7Unpack(packed: ByteArray, gzip: Boolean, maxBytes: Int): ByteArray?
