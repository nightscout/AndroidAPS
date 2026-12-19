package app.aaps.pump.tandem.common.data.defs

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Tests of the lookups and texts of the small enums in `common/data/defs`. */
class TandemDefsTest {

    // ----- AlertSnoozeOption -----

    @Test
    fun `a known snooze value gives its option`() {
        assertThat(AlertSnoozeOption.fromValue(0)).isEqualTo(AlertSnoozeOption.DISABLED)
        assertThat(AlertSnoozeOption.fromValue(10)).isEqualTo(AlertSnoozeOption.ENABLED_10_MIN)
        assertThat(AlertSnoozeOption.fromValue(20)).isEqualTo(AlertSnoozeOption.ENABLED_20_MIN)
    }

    @Test
    fun `an unknown snooze value gives unknown`() {
        assertThat(AlertSnoozeOption.fromValue(15)).isEqualTo(AlertSnoozeOption.UNKNOWN)
        assertThat(AlertSnoozeOption.fromValue(-1)).isEqualTo(AlertSnoozeOption.UNKNOWN)
    }

    // ----- SiteReminderPreset -----

    @Test
    fun `a site reminder shows its translated text`() {
        val rh = mock<ResourceHelper>()
        whenever(rh.gs(any<TextRef>())).thenAnswer { "text-${(it.arguments[0] as TextRef.AndroidRes).id}" }

        // The translation is done only one time for the whole app. Another test can have done it already.
        SiteReminderPreset.doTranslation(rh)
        SiteReminderPreset.doTranslation(rh)

        for (preset in SiteReminderPreset.entries) {
            assertThat(preset.translated).isNotNull()
            assertThat(preset.getDisplayValue()).isEqualTo(preset.translated)
            assertThat(preset.toString()).isEqualTo(preset.translated)
        }
        assertThat(SiteReminderPreset.IN_2_DAYS.hours).isEqualTo(48)
    }

    // ----- TandemPumpSettingType -----

    @Test
    fun `the key of a setting is its name`() {
        assertThat(TandemPumpSettingType.MAX_BOLUS.getKey()).isEqualTo("MAX_BOLUS")
        assertThat(TandemPumpSettingType.PUMP_FEATURES_2.getKey()).isEqualTo("PUMP_FEATURES_2")
    }

    // ----- TandemPumpApiVersion -----

    private fun versionOf(major: Int, minor: Int) =
        TandemPumpApiVersion.getApiVersionFromResponse(ApiVersionResponse(major, minor))

    @Test
    fun `api version 2 gives the old t-slim versions`() {
        assertThat(versionOf(2, 1)).isEqualTo(TandemPumpApiVersion.VERSION_2_1_to_2_4)
        assertThat(versionOf(2, 4)).isEqualTo(TandemPumpApiVersion.VERSION_2_1_to_2_4)
        assertThat(versionOf(2, 5)).isEqualTo(TandemPumpApiVersion.VERSION_2_5_OR_HIGHER)
    }

    @Test
    fun `api version 3 gives the right minor version`() {
        assertThat(versionOf(3, 0)).isEqualTo(TandemPumpApiVersion.VERSION_3_0)
        assertThat(versionOf(3, 1)).isEqualTo(TandemPumpApiVersion.VERSION_3_0)
        assertThat(versionOf(3, 2)).isEqualTo(TandemPumpApiVersion.VERSION_3_2)
        assertThat(versionOf(3, 3)).isEqualTo(TandemPumpApiVersion.VERSION_3_2)
        assertThat(versionOf(3, 4)).isEqualTo(TandemPumpApiVersion.VERSION_3_4)
        assertThat(versionOf(3, 5)).isEqualTo(TandemPumpApiVersion.VERSION_3_5_MOBI)
        assertThat(versionOf(3, 6)).isEqualTo(TandemPumpApiVersion.VERSION_3_6_MOBI)
        assertThat(versionOf(3, 8)).isEqualTo(TandemPumpApiVersion.VERSION_3_8_MOBI)
        assertThat(versionOf(3, 11)).isEqualTo(TandemPumpApiVersion.VERSION_3_11_MOBI)
        assertThat(versionOf(3, 7)).isEqualTo(TandemPumpApiVersion.VERSION_3_x_MOBI)
    }

    @Test
    fun `api versions 4 and 5 are known, others are unknown`() {
        assertThat(versionOf(4, 0)).isEqualTo(TandemPumpApiVersion.VERSION_4_x)
        assertThat(versionOf(5, 2)).isEqualTo(TandemPumpApiVersion.VERSION_5_x)
        assertThat(versionOf(1, 0)).isEqualTo(TandemPumpApiVersion.Unknown)
        assertThat(versionOf(6, 0)).isEqualTo(TandemPumpApiVersion.Unknown)
    }

    @Test
    fun `only the mobi versions are mobi`() {
        assertThat(TandemPumpApiVersion.isMobi(TandemPumpApiVersion.VERSION_3_8_MOBI)).isTrue()
        assertThat(TandemPumpApiVersion.isMobi(TandemPumpApiVersion.VERSION_3_2)).isFalse()
        assertThat(TandemPumpApiVersion.isMobi(TandemPumpApiVersion.Unknown)).isFalse()
    }

    @Test
    fun `a version is the same only as itself when it has no children`() {
        assertThat(TandemPumpApiVersion.VERSION_3_8_MOBI.isSameVersion(TandemPumpApiVersion.VERSION_3_8_MOBI)).isTrue()
        assertThat(TandemPumpApiVersion.VERSION_3_8_MOBI.isSameVersion(TandemPumpApiVersion.VERSION_3_6_MOBI)).isFalse()
    }
}
