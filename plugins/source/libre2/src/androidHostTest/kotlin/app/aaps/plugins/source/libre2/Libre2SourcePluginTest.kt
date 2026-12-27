package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.BooleanKeyWithChangeGuard
import app.aaps.core.ui.CoreUiStrings
import app.aaps.plugins.source.libre2.ports.Libre2HealthExport
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

/** The setting that exports the values to Health Connect. */
class Libre2SourcePluginTest {

    private val healthExport: Libre2HealthExport = mock()
    private val rh: TextResolver = mock()

    private fun exportSetting(): BooleanKeyWithChangeGuard {
        val plugin = Libre2SourcePlugin(rh, mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), healthExport)
        return plugin.getPreferenceScreenContent().items.filterIsInstance<BooleanKeyWithChangeGuard>().single()
    }

    @Test
    fun unavailableHealthConnectCannotBeEnabled() {
        whenever(healthExport.isAvailable()).thenReturn(false)
        whenever(rh.gs(CoreUiStrings.health_connect_unavailable)).thenReturn("Unavailable")

        assertThat(exportSetting().guard(true)).isEqualTo("Unavailable")
        verify(healthExport, never()).askPermission()
    }

    @Test
    fun turningItOnAsksForThePermission() {
        whenever(healthExport.isAvailable()).thenReturn(true)
        whenever(healthExport.askPermission()).thenReturn(true)

        assertThat(exportSetting().guard(true)).isNull()
        verify(healthExport).askPermission()
    }

    @Test
    fun itStaysOffWhenThePermissionScreenCannotBeOpened() {
        whenever(healthExport.isAvailable()).thenReturn(true)
        whenever(healthExport.askPermission()).thenReturn(false)
        whenever(rh.gs(CoreUiStrings.health_connect_permission_failed)).thenReturn("Failed")

        assertThat(exportSetting().guard(true)).isEqualTo("Failed")
    }

    @Test
    fun exportCanAlwaysBeTurnedOff() {
        assertThat(exportSetting().guard(false)).isNull()
        verifyNoInteractions(healthExport)
    }
}
