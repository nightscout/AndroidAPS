package app.aaps.core.ui.compose.preference

import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.PreferenceItem
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.withChangeGuard
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Which settings lists Simple mode hides something in. The Simple mode banner shows only for those,
 * so a list where Simple mode hides nothing does not claim that it does.
 */
class SimpleModeHiddenSettingsTest {

    private fun screen(key: String, vararg items: PreferenceItem) =
        PreferenceSubScreenDef(key = key, title = TextRef.Literal(key), items = items.toList())

    @Test
    fun aKeyMarkedForSimpleModeIsHidden() {
        assertTrue(screen("overview", BooleanKey.OverviewShowWizardButton).hidesSettingsInSimpleMode())
    }

    @Test
    fun aListWithNoSuchKeyHidesNothing() {
        assertFalse(screen("general", StringKey.GeneralUnits, BooleanKey.GeneralSimpleMode).hidesSettingsInSimpleMode())
    }

    @Test
    fun aKeyInASubScreenCounts() {
        val nested = screen("outer", StringKey.GeneralUnits, screen("inner", BooleanKey.OverviewShowWizardButton))
        assertTrue(nested.hidesSettingsInSimpleMode())
    }

    @Test
    fun theSwitchIsFoundAlsoWithItsChangeGuardAndInASubScreen() {
        val guarded = BooleanKey.GeneralSimpleMode.withChangeGuard { null }
        val nested = screen("outer", screen("general", StringKey.GeneralUnits, guarded))

        assertTrue(nested.holdsSetting(BooleanKey.GeneralSimpleMode.key))
        assertFalse(screen("other", StringKey.GeneralUnits).holdsSetting(BooleanKey.GeneralSimpleMode.key))
    }
}
