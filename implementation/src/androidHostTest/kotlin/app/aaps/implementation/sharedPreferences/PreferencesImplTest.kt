package app.aaps.implementation.sharedPreferences

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.core.keys.interfaces.observeEffective
import app.aaps.core.keys.interfaces.observeHardenedMode
import app.aaps.implementation.maintenance.migration.FileKeyValueStore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * [PreferencesImpl] as the rest of the app reads it: engineering mode, simple mode and hardened mode
 * (`Preferences.hardenedMode`). These tests run the real store, so they check the value the rest of the
 * app reads, not a stub of it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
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

    @Test
    fun `on a master hardened mode is the switch`() {
        val prefs = preferences(client = false)
        prefs.put(BooleanKey.GeneralSimpleMode, false)

        prefs.put(BooleanKey.HardenedMode, true)
        assertThat(prefs.hardenedMode).isTrue()

        prefs.put(BooleanKey.HardenedMode, false)
        assertThat(prefs.hardenedMode).isFalse()
    }

    @Test
    fun `simple mode turns hardened mode on, even over a stored off`() {
        val prefs = preferences(client = false)
        prefs.put(BooleanKey.HardenedMode, false)
        prefs.put(BooleanKey.GeneralSimpleMode, true)

        assertThat(prefs.get(BooleanKey.HardenedMode)).isTrue()
        assertThat(prefs.hardenedMode).isTrue()
    }

    @Test
    fun `the published value of the switch is the stored one, so the client can apply simple mode itself`() {
        val prefs = preferences(client = false)
        prefs.put(BooleanKey.GeneralSimpleMode, true)
        prefs.put(BooleanKey.HardenedMode, false)

        assertThat(prefs.get(BooleanKey.HardenedMode, forSync = true)).isFalse()
    }

    @Test
    fun `an unset switch is published as on in simple mode and off outside it`() {
        val prefs = preferences(client = false)
        prefs.put(BooleanKey.GeneralSimpleMode, true)
        assertThat(prefs.get(BooleanKey.HardenedMode, forSync = true)).isTrue()

        prefs.put(BooleanKey.GeneralSimpleMode, false)
        assertThat(prefs.get(BooleanKey.HardenedMode, forSync = true)).isFalse()
    }

    @Test
    fun `a paired client follows the master's switch`() {
        val prefs = preferences(client = true)
        prefs.put(BooleanKey.GeneralSimpleMode, false)
        prefs.put(StringNonKey.NsClientControlClientId, "client-1")
        prefs.putRemote(BooleanKey.HardenedMode, true, 1L)

        assertThat(prefs.hardenedMode).isTrue()
    }

    @Test
    fun `an unpaired client is a viewer, not in hardened mode`() {
        val prefs = preferences(client = true)
        prefs.put(BooleanKey.GeneralSimpleMode, false)
        prefs.putRemote(BooleanKey.HardenedMode, true, 1L)

        assertThat(prefs.hardenedMode).isFalse()
    }

    @Test
    fun `simple mode does not put an unpaired client in hardened mode`() {
        val prefs = preferences(client = true)
        prefs.put(BooleanKey.GeneralSimpleMode, true)

        assertThat(prefs.hardenedMode).isFalse()
    }

    @Test
    fun `observeEffective follows a change that comes from simple mode, which observe alone misses`() = runTest {
        val prefs = preferences(client = false)
        prefs.put(BooleanKey.GeneralSimpleMode, false)
        prefs.put(BooleanKey.HardenedMode, false)
        val values = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            prefs.observeEffective(BooleanKey.HardenedMode).collect { values += it }
        }

        prefs.put(BooleanKey.GeneralSimpleMode, true)
        prefs.put(BooleanKey.GeneralSimpleMode, false)

        assertThat(values).containsExactly(false, true, false).inOrder()
    }

    @Test
    fun `observeHardenedMode on a client follows the pairing`() = runTest {
        val prefs = preferences(client = true)
        prefs.put(BooleanKey.GeneralSimpleMode, false)
        prefs.putRemote(BooleanKey.HardenedMode, true, 1L)
        val values = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            prefs.observeHardenedMode().collect { values += it }
        }

        prefs.put(StringNonKey.NsClientControlClientId, "client-1")
        prefs.put(StringNonKey.NsClientControlClientId, "")

        assertThat(values).containsExactly(false, true, false).inOrder()
    }
}
