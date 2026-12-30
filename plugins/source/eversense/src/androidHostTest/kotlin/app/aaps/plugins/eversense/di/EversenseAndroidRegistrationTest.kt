package app.aaps.plugins.eversense.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class EversenseAndroidRegistrationTest {

    @Test fun internetAvailabilityFollowsTheActiveNetwork() {
        val context = mock<Context>()
        val manager = mock<ConnectivityManager>()
        val network = mock<Network>()
        val capabilities = mock<NetworkCapabilities>()
        whenever(context.getSystemService(ConnectivityManager::class.java)).thenReturn(manager)
        whenever(manager.activeNetwork).thenReturn(network)
        whenever(manager.getNetworkCapabilities(network)).thenReturn(capabilities)
        whenever(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)).thenReturn(true)
        val internet = EversenseAndroidRegistration.internet(context)

        assertTrue(internet.isAvailable())
        whenever(manager.activeNetwork).thenReturn(null)
        assertFalse(internet.isAvailable())
    }
}
