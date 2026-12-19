package app.aaps.pump.tandem.common.driver.connector.def

import app.aaps.core.interfaces.resources.ResourceHelper
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class TandemCustomCommandTest {

    @Test
    fun `after the translation each command has its own description`() {
        val rh = mock<ResourceHelper>()
        whenever(rh.gs(any<Int>())).thenAnswer { "text-${it.arguments[0]}" }

        TandemCustomCommand.doTranslation(rh)

        for (command in TandemCustomCommand.entries) {
            assertThat(command.getDescription()).isEqualTo("text-${command.resourceId}")
        }
    }

    @Test
    fun `the key of a command is its name`() {
        assertThat(TandemCustomCommand.GET_ALERTS.getKey()).isEqualTo("GET_ALERTS")
        assertThat(TandemCustomCommand.SET_PUMP_SOUNDS.getKey()).isEqualTo("SET_PUMP_SOUNDS")
    }
}
