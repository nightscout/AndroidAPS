package app.aaps.pump.diaconn.api

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiaconnAppUidTest {

    private val preferences: Preferences = mock()

    @Test
    fun theFirstUploadMakesARandomIdAndKeepsIt() {
        whenever(preferences.get(DiaconnStringNonKey.AppUuid)).thenReturn("")

        val uid = preferences.diaconnAppUid()

        // The form java.util.UUID.randomUUID() gave before: version 4, lower case.
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(uid), uid)
        verify(preferences).put(DiaconnStringNonKey.AppUuid, uid)
    }

    @Test
    fun aKeptIdIsUsedAsItIs() {
        whenever(preferences.get(DiaconnStringNonKey.AppUuid)).thenReturn("0b5f6a52-1c3e-4d7a-9a0e-2f1d3c4b5a69")

        assertEquals("0b5f6a52-1c3e-4d7a-9a0e-2f1d3c4b5a69", preferences.diaconnAppUid())
        verify(preferences, never()).put(eq(DiaconnStringNonKey.AppUuid), any<String>())
    }
}
