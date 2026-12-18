package app.aaps.plugins.source.sibionics

import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.IntKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class SibionicsPluginRegistrationTest {

    @Test
    fun pluginIsContributedIntoThePluginMap() {
        val type = SibionicsPlugin::class.java
        assertNotNull(type.getAnnotation(ContributesIntoMap::class.java))
        assertEquals(560, type.getAnnotation(IntKey::class.java).value)
    }
}
