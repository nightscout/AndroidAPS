package app.aaps.di.metro

import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.source.BgSource
import app.aaps.shared.tests.aapsClassesOnClasspath
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

/**
 * Every BG source that is compiled into this build is in the plugin list. One that nothing registers, or that shares its
 * order key with another plugin, is missing in the app without an error. The sources come from the build, so a new CGM
 * driver needs no change here. It is not in `src/test`, because an AAPSClient does not link every CGM driver.
 */
class BgSourcesInGraphTest {

    @Test
    fun `every BG source of this build is in the plugin list`() {
        val compiled = aapsClassesOnClasspath(listOf(AppRootGraph::class.java))
            .filter { BgSource::class.java.isAssignableFrom(it) && PluginBase::class.java.isAssignableFrom(it) && !Modifier.isAbstract(it.modifiers) }
        check(compiled.size > 10) { "Found only ${compiled.size} BG sources - the classpath scan broke" }

        val listed = testRoot().contributedPlugins.values.map { it.javaClass }

        assertThat(compiled.filter { it !in listed }).isEmpty()
    }
}
