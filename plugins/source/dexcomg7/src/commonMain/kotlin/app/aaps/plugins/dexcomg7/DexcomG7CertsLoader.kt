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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

    private val _stored = MutableStateFlow(0)

    /** Goes up each time new certificates are stored, whoever asked for the download: the start wizard or the plugin. */
    val stored: StateFlow<Int> = _stored.asStateFlow()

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
        _stored.update { it + 1 }
        return true
    }

    internal companion object {

        val SOURCE = VerifiedFileSource(
            urls = listOf("https://androidaps.readthedocs.io/en/dev/_static/0542acd.hdk"),
            sha256 = "0542acdcdb8cf1da8b07618b8635ce03eca2318b6abe59fdd796ab69bf3b9923",
            compression = VerifiedFileSource.Compression.XZ,
        )
    }
}
