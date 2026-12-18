package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SibionicsSourceConflictTest {

    @Test
    fun siAppAndSinoSourcesAreDetected() {
        assertTrue(SibionicsSourceConflict.hasDuplicateSource(listOf("SiAppPlugin")))
        assertTrue(SibionicsSourceConflict.hasDuplicateSource(listOf("SinoPlugin")))
    }

    @Test
    fun otherSourcesAreNot() {
        assertFalse(SibionicsSourceConflict.hasDuplicateSource(listOf("SibionicsPlugin", "DexcomPlugin")))
        assertFalse(SibionicsSourceConflict.hasDuplicateSource(emptyList()))
    }
}
