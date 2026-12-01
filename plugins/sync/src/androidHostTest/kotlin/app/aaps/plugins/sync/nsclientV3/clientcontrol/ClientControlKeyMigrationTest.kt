package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.protection.SecureEncrypt
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** #5674: the old key is deleted only when no secret uses it any more. */
internal class ClientControlKeyMigrationTest {

    private val authorizedClientsRepository: AuthorizedClientsRepository = mock()
    private val clientPairingRepository: ClientPairingRepository = mock()
    private val masterSigningKey: MasterSigningKey = mock()
    private val secureEncrypt: SecureEncrypt = mock()
    private val aapsLogger: AAPSLogger = mock()

    private val sut = ClientControlKeyMigration(authorizedClientsRepository, clientPairingRepository, masterSigningKey, secureEncrypt, aapsLogger)

    @Test
    fun theOldKeyIsDeletedWhenEverythingMoved() = runTest {
        whenever(authorizedClientsRepository.moveToCurrentKey()).thenReturn(true)
        whenever(clientPairingRepository.moveToCurrentKey()).thenReturn(true)
        whenever(masterSigningKey.moveToCurrentKey()).thenReturn(true)

        sut.run()

        verify(secureEncrypt).deleteKey(AuthorizedClientsRepository.OLD_SECURE_ENCRYPT_ALIAS)
    }

    @Test
    fun theOldKeyIsKeptWhileOneSecretStillNeedsIt() = runTest {
        whenever(authorizedClientsRepository.moveToCurrentKey()).thenReturn(false)
        whenever(clientPairingRepository.moveToCurrentKey()).thenReturn(true)
        whenever(masterSigningKey.moveToCurrentKey()).thenReturn(true)

        sut.run()

        verify(secureEncrypt, never()).deleteKey(any())
        // The others still move what they can.
        verify(clientPairingRepository).moveToCurrentKey()
        verify(masterSigningKey).moveToCurrentKey()
    }
}
