package app.aaps.core.interfaces.remotekeys

/**
 * Gets key material for a device driver: from the settings when it is there, otherwise from the web.
 *
 * The file is kept in the settings of the phone, so it survives a restart and an update of the app.
 * It is left out of the settings export and is not synced to other phones, because it can always be
 * downloaded again. A download is needed only on a phone that never had the file, after the app data
 * was cleared, or after a release pinned a new hash.
 *
 * Every read is checked against [RemoteKeySource.sha256], also a read from the settings. A stored
 * copy that does not match, for example because a new release pinned a new file, is treated as
 * missing.
 *
 * A driver should call [fetch] at a moment when the user can see the result and has a network,
 * for example when the plugin is switched on or before a new sensor is started. Code that must work
 * offline, such as a reconnect, should call [cached] and never [fetch].
 */
interface RemoteKeyStore {

    /**
     * The checked file from the settings, or null when it is not there or does not match the hash.
     *
     * This never uses the network.
     */
    fun cached(source: RemoteKeySource): ByteArray?

    /**
     * The checked file: from the settings when it is there, otherwise downloaded, checked and stored.
     *
     * The addresses are tried in the order of [RemoteKeySource.urls]. Calls for the same source wait
     * for each other, so two callers never download the same file at the same time.
     */
    suspend fun fetch(source: RemoteKeySource): RemoteKeyResult

    /** Removes the stored file of [source] from the settings. */
    fun clear(source: RemoteKeySource)
}

/** What [RemoteKeyStore.fetch] gave back. */
sealed interface RemoteKeyResult {

    /**
     * The file is here and its hash matches.
     *
     * @property payload the unpacked file.
     * @property downloaded true when it came from the web just now, false when it came from the settings.
     */
    class Ready(val payload: ByteArray, val downloaded: Boolean) : RemoteKeyResult

    /**
     * No address gave a usable file. Nothing was stored.
     *
     * @property attempts what went wrong at each address, in the order they were tried.
     */
    data class Failed(val attempts: List<RemoteKeyAttempt>) : RemoteKeyResult
}

/** One address that was tried, and why it gave no usable file. */
data class RemoteKeyAttempt(val url: String, val failure: RemoteKeyFailure)

/** Why one address gave no usable file. */
sealed interface RemoteKeyFailure {

    /** The server could not be reached, or the connection broke. Usually no network. */
    data class Network(val message: String) : RemoteKeyFailure

    /** The server answered, but not with the file. */
    data class HttpStatus(val code: Int) : RemoteKeyFailure

    /** The download, or the file after unpacking, was bigger than the source allows. */
    data object TooLarge : RemoteKeyFailure

    /** The download could not be unpacked. */
    data class CannotUnpack(val message: String) : RemoteKeyFailure

    /** The file is not the one this release expects. */
    data class WrongHash(val actual: String) : RemoteKeyFailure
}
