package app.aaps.plugins.source.sibionics

import java.security.MessageDigest

/**
 * Stable on-disk directory name for a sensor's source journal. `String.hashCode()` is decimal,
 * can be negative and collides, while the journal path layout expects 24 lowercase hex chars.
 */
internal object SibionicsJournalPath {

    private const val HASH_BYTES = 12

    fun directoryFor(sensorId: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(sensorId.toByteArray())
            .take(HASH_BYTES)
            .joinToString("") { "%02x".format(it) }
}
