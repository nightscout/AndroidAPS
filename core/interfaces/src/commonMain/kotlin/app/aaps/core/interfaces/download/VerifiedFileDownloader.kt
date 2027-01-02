package app.aaps.core.interfaces.download

/**
 * Downloads a small file whose content is known in advance, and checks it.
 *
 * The caller gets exactly the file that it expects, or no file. This is only for a file that does not
 * change: another content has another hash, and is refused.
 *
 * Nothing is kept. A caller that needs the file again, or needs it offline, must store it.
 */
interface VerifiedFileDownloader {

    /**
     * Tries the addresses in the order of [VerifiedFileSource.urls], until one gives the file whose hash is
     * [VerifiedFileSource.sha256].
     */
    suspend fun download(source: VerifiedFileSource): VerifiedFileResult
}

/** What [VerifiedFileDownloader.download] gave back. */
sealed interface VerifiedFileResult {

    /**
     * The file is here and its hash matches.
     *
     * @property payload the unpacked file.
     */
    class Ready(val payload: ByteArray) : VerifiedFileResult

    /**
     * No address gave a usable file.
     *
     * @property attempts what went wrong at each address, in the order they were tried.
     */
    data class Failed(val attempts: List<VerifiedFileAttempt>) : VerifiedFileResult
}

/** One address that was tried, and why it gave no usable file. */
data class VerifiedFileAttempt(val url: String, val failure: VerifiedFileFailure)

/** Why one address gave no usable file. */
sealed interface VerifiedFileFailure {

    /** The server could not be reached, or the connection broke. Usually no network. */
    data class Network(val message: String) : VerifiedFileFailure

    /** The server answered, but not with the file. */
    data class HttpStatus(val code: Int) : VerifiedFileFailure

    /** The download, or the file after unpacking, was bigger than the source allows. */
    data object TooLarge : VerifiedFileFailure

    /** The file is the right one, but it could not be unpacked. Then the source is wrong, not the server. */
    data class CannotUnpack(val message: String) : VerifiedFileFailure

    /** The download is not the file that this release expects. */
    data class WrongHash(val actual: String) : VerifiedFileFailure
}
