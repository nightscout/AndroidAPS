package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.download.VerifiedFileDownloader
import app.aaps.core.interfaces.download.VerifiedFileResult
import app.aaps.core.interfaces.download.VerifiedFileSource
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Downloads the certificates that a new sensor asks for, and keeps them in the store of [host].
 *
 * They are the same for everybody, so one download is enough for this phone. Only a release that expects another file
 * downloads again. Until that file is here, the certificates of the file before stay in use.
 */
@SingleIn(AppScope::class)
@Inject
class DexcomG7CertsLoader(
    private val host: DexcomG7Host,
    private val downloader: VerifiedFileDownloader,
    private val aapsLogger: AAPSLogger,
) {

    /** One download at a time: the second caller finds what the first one stored. */
    private val mutex = Mutex()

    /** True when this phone has certificates, also when they are from an older file. */
    fun isLoaded(): Boolean = host.pairingCertsStore().load() != null

    /** True when the certificates are from the file of this release. Emulated sensors have made-up ones, which stay. */
    private fun isUpToDate(): Boolean =
        isLoaded() && (host.emulatorControl != null || host.pairingCertsStore().fileSha256() == SOURCE.sha256)

    /**
     * Downloads the certificates, unless those of this release are here already.
     *
     * @return true when those of this release are here now. The downloader has logged why it did not work.
     */
    suspend fun load(): Boolean = mutex.withLock {
        if (isUpToDate()) return true
        val file = when (val result = downloader.download(SOURCE)) {
            is VerifiedFileResult.Ready  -> result.payload
            is VerifiedFileResult.Failed -> return false
        }
        val certs = G7PairingCertsFile.parse(file)
        if (certs == null) {
            // The hash is right, so this is a mistake in this release: the hash of a file that the parser does not know.
            aapsLogger.error(LTag.BGSOURCE, "DEXCOM_G7_CERTS: the downloaded file has no usable certificates")
            return false
        }
        host.pairingCertsStore().save(certs, SOURCE.sha256)
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_CERTS: stored $certs")
        return true
    }

    internal companion object {

        val SOURCE = VerifiedFileSource(
            urls = listOf("https://androidaps.readthedocs.io/en/dev/_static/0542acd.hdk"),
            sha256 = "9befe76ab2e1b124cef7cb98cdcf1bc193ddc3b5214e3693b62cdc28db8d7152",
            compression = VerifiedFileSource.Compression.XZ,
        )
    }
}
