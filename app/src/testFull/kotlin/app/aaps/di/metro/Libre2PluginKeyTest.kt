package app.aaps.di.metro

import app.aaps.plugins.source.libre2.Libre2SourcePlugin
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The Libre 2 BG source is under its order key in the full flavour. It is not in `ContributedPluginsTest`, because that
 * test runs for every flavour, and an AAPSClient does not link the Libre 2 module.
 */
class Libre2PluginKeyTest {

    @Test
    fun libre2IsUnderItsOrderKey() {
        assertThat(testRoot().contributedPlugins[560]).isInstanceOf(Libre2SourcePlugin::class.java)
    }
}
