package app.aaps.implementation.sharedPreferences

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.core.keys.interfaces.withChangeGuard
import app.aaps.core.keys.interfaces.withEntries
import app.aaps.core.keys.interfaces.withNote
import app.aaps.implementation.maintenance.migration.FileKeyValueStore
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * [PreferencesImpl] as the rest of the app reads it: engineering mode, observers and the client-control switch.
 * These tests run the real store, so they check the value the rest of the
 * app reads, not a stub of it.
 */
class PreferencesImplTest {

    private fun preferences(client: Boolean): PreferencesImpl {
        val config = mock<Config>()
        whenever(config.APS).thenReturn(!client)
        whenever(config.AAPSCLIENT).thenReturn(client)
        whenever(config.platform).thenReturn(AppPlatform.Android)
        return PreferencesImpl(FileKeyValueStore(), { mock() }, { mock() }, { mock() }, mock(), config, mock())
    }

    /**
     * isEngineeringMode() looks for a file through the Storage Access Framework, a binder call. A read of an ordinary
     * key must not ask it: the first read at app start ran on the main thread, and the app did not answer (ANR,
     * Crashlytics 2026-11). Only a key that is for engineering mode asks.
     */
    @Test
    fun `only an engineering mode key asks for engineering mode`() {
        val config = mock<Config>()
        whenever(config.APS).thenReturn(true)
        whenever(config.platform).thenReturn(AppPlatform.Android)
        val prefs = PreferencesImpl(FileKeyValueStore(), { mock() }, { mock() }, { mock() }, mock(), config, mock())

        prefs.get(BooleanKey.OverviewShowNotesInDialogs)
        prefs.get(IntKey.OverviewCarbsButtonIncrement1)
        verify(config, never()).isEngineeringMode()

        assertThat(prefs.get(IntKey.OverviewResetBolusPercentageTime)).isEqualTo(IntKey.OverviewResetBolusPercentageTime.defaultValue)
        verify(config).isEngineeringMode()
    }

    /** An observer of a removed key sees what get() returns, the default. The DanaR driver missed every unpair. */
    @Test
    fun `an observer sees a removed key as its default`() {
        val prefs = preferences(client = false)
        prefs.put(StringNonKey.ActivePumpSerialNumber, "DAN64243EM")
        val observed = prefs.observe(StringNonKey.ActivePumpSerialNumber)
        assertThat(observed.value).isEqualTo("DAN64243EM")

        prefs.remove(StringNonKey.ActivePumpSerialNumber)

        assertThat(observed.value).isEqualTo(StringNonKey.ActivePumpSerialNumber.defaultValue)
    }

    /**
     * The master's client-control switch is off until the user turns it on, also in simple mode: while it is on,
     * the master keeps a WebSocket to Nightscout open. 4.0 turned it on in simple mode.
     */
    @Test
    fun `client control is off by default, also in simple mode`() {
        val prefs = preferences(client = false)
        prefs.put(BooleanKey.GeneralSimpleMode, true)
        assertThat(prefs.get(BooleanKey.AllowClientControl)).isFalse()

        prefs.put(BooleanKey.GeneralSimpleMode, false)
        assertThat(prefs.get(BooleanKey.AllowClientControl)).isFalse()
    }

    /** A master with paired clients has the switch stored (4.0 stored it at pairing), so the update keeps it on. */
    @Test
    fun `a stored on stays on, in simple mode too`() {
        val prefs = preferences(client = false)
        prefs.put(BooleanKey.AllowClientControl, true)

        prefs.put(BooleanKey.GeneralSimpleMode, true)
        assertThat(prefs.get(BooleanKey.AllowClientControl)).isTrue()
        prefs.put(BooleanKey.GeneralSimpleMode, false)
        assertThat(prefs.get(BooleanKey.AllowClientControl)).isTrue()
    }

    /** The client reads the master's switch as it is published: the stored value, and off when nothing is stored. */
    @Test
    fun `the published value of the switch is the stored one, else off`() {
        val prefs = preferences(client = false)
        prefs.put(BooleanKey.GeneralSimpleMode, true)
        assertThat(prefs.get(BooleanKey.AllowClientControl, forSync = true)).isFalse()

        prefs.put(BooleanKey.AllowClientControl, true)
        assertThat(prefs.get(BooleanKey.AllowClientControl, forSync = true)).isTrue()
    }

    /**
     * A screen can show a key through a wrapper (`withNote`, `withChangeGuard`, `withEntries`). A key with a calculated
     * default must give that default through the wrapper too. The NSClient alarms screen shows
     * `NsClientNotificationsFromAlarms` and `NsClientNotificationsFromAnnouncements` with a note, and the app crashed
     * with "Unsupported default value calculation" when the screen opened.
     */
    @Test
    fun `a calculated default is the same through a wrapper`() {
        for (key in listOf(BooleanKey.NsClientNotificationsFromAlarms, BooleanKey.NsClientNotificationsFromAnnouncements))
            for (client in listOf(false, true)) {
                val prefs = preferences(client)
                assertThat(prefs.get(key.withNote { "note" })).isEqualTo(client)
                assertThat(prefs.get(key.withChangeGuard { null })).isEqualTo(client)
                assertThat(prefs.get(key.withNote { null })).isEqualTo(prefs.get(key))
            }
        val hardLimits = mock<HardLimits>()
        whenever(hardLimits.ageEntryValues()).thenReturn(arrayOf("child", "teenage", "adult", "resistantadult"))
        val config = mock<Config>()
        whenever(config.APS).thenReturn(true)
        whenever(config.platform).thenReturn(AppPlatform.Android)
        val prefs = PreferencesImpl(FileKeyValueStore(), { mock() }, { mock() }, { hardLimits }, mock(), config, mock())
        assertThat(prefs.get(IntKey.AutosensPeriod.withEntries(mapOf()))).isEqualTo(prefs.get(IntKey.AutosensPeriod))
    }
}
