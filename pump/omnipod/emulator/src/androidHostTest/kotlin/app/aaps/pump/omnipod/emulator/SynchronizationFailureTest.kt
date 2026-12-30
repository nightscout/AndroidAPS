package app.aaps.pump.omnipod.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.utils.hexStringToByteArray
import app.aaps.core.utils.toHex
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

class SynchronizationFailureTest {

    /**
     * The key, RAND and AUTS are those of `testMileageSynchronization` in `MilenageTest` of the Dash driver, from 2021. It
     * is not written down there if they come from a real pod. They were not made with this emulator.
     */
    @Test
    fun `the refusal of an old session number has the bytes of the known example`() {
        val answer = synchronizationFailure(
            AAPSLoggerTest(), mock<Config>(), identifier = 0x2a,
            ltk = "689b860fde3331dd7e1671ad39985e3b".hexStringToByteArray(),
            rand = "396707041ca3a5931fc0e52d2d7b9ecf".hexStringToByteArray(),
            lastNumber = 8
        )

        // The header: a response, its identifier, 24 bytes, AKA, "synchronization failure". Then AUTS: type 4, 4 times 4 bytes.
        assertThat(answer.toHex()).isEqualTo("022a001817040000" + "0404" + "84ff173947a67567985de71e4890")
    }
}
