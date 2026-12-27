package app.aaps.plugins.source.libre2.platform

import android.content.Context
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.source.libre2.Libre2Reading
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.spy
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class AndroidLibre2HealthConnectTest {

    private val context: Context = mock()
    private val preferences: Preferences = mock()
    private val readings = listOf(Libre2Reading(1_000L, 120, TrendArrow.FLAT))

    @Test
    fun exportOffDoesNotAccessHealthConnect() = runTest {
        val healthConnect = spy(AndroidLibre2HealthConnect(context, preferences))
        whenever(preferences.get(BooleanKey.BgSourceExportToHealthConnect)).thenReturn(false)

        healthConnect.write(readings)

        verify(healthConnect, never()).isGranted()
        verifyNoInteractions(context)
    }

    @Test
    fun exportOnStillRequiresPermissionAndSwitchingOffTakesEffect() = runTest {
        val healthConnect = spy(AndroidLibre2HealthConnect(context, preferences))
        whenever(preferences.get(BooleanKey.BgSourceExportToHealthConnect)).thenReturn(true, false)
        doReturn(false).whenever(healthConnect).isGranted()

        healthConnect.write(readings)
        healthConnect.write(readings)

        verify(healthConnect, times(1)).isGranted()
        verifyNoInteractions(context)
    }

    @Test
    fun permissionIsNotAskedForEveryValue() = runTest {
        val healthConnect = spy(AndroidLibre2HealthConnect(context, preferences))
        whenever(preferences.get(BooleanKey.BgSourceExportToHealthConnect)).thenReturn(true)
        doReturn(false).whenever(healthConnect).isGranted()

        repeat(5) { healthConnect.write(readings) }

        verify(healthConnect, times(1)).isGranted()
    }
}
