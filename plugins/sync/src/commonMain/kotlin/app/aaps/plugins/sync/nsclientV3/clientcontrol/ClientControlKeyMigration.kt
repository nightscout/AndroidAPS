package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.protection.SecureEncrypt
import app.aaps.core.interfaces.protection.encryptedSecretAlias
import app.aaps.core.interfaces.protection.reencrypt
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Moves the client-control secrets from the key of [AuthorizedClientsRepository.OLD_SECURE_ENCRYPT_ALIAS] to the key
 * of [AuthorizedClientsRepository.SECURE_ENCRYPT_ALIAS], and deletes the old key once no secret uses it (#5674).
 *
 * 4.0.0 made the old key in StrongBox where the phone has one, and on some phones every use of it fails. Each stored
 * secret names its key, so a secret that is not moved yet still decrypts, and a secret the old key cannot read stays
 * as it is. Runs at each start of the Nightscout client. Once everything is moved, it only reads the stored secrets.
 */
@SingleIn(AppScope::class)
@Inject
class ClientControlKeyMigration(
    private val authorizedClientsRepository: AuthorizedClientsRepository,
    private val clientPairingRepository: ClientPairingRepository,
    private val masterSigningKey: MasterSigningKey,
    private val secureEncrypt: SecureEncrypt,
    private val aapsLogger: AAPSLogger
) {

    suspend fun run() {
        // All three, also when one is not done: each moves what it can.
        val done = listOf(
            authorizedClientsRepository.moveToCurrentKey(),
            clientPairingRepository.moveToCurrentKey(),
            masterSigningKey.moveToCurrentKey()
        ).all { it }
        if (done) secureEncrypt.deleteKey(AuthorizedClientsRepository.OLD_SECURE_ENCRYPT_ALIAS)
        else aapsLogger.warn(LTag.NSCLIENT, "ClientControl: some secrets cannot be read with the old key now, the old key is kept")
    }
}

/**
 * [stored] as it is kept from now on: encrypted again with the current key when the old key encrypted it. Null when
 * that is not possible now (the old key cannot read it); the caller keeps [stored] then. Any other value is kept as is.
 */
internal fun SecureEncrypt.withCurrentKey(stored: String): String? =
    if (encryptedSecretAlias(stored) != AuthorizedClientsRepository.OLD_SECURE_ENCRYPT_ALIAS) stored
    else reencrypt(stored, AuthorizedClientsRepository.SECURE_ENCRYPT_ALIAS)
