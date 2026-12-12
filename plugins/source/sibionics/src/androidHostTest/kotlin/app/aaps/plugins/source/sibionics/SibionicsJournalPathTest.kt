package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SibionicsJournalPathTest {

    @Test
    fun theDirectoryIsAStable24CharHexDigest() {
        val first = SibionicsJournalPath.directoryFor("Sibionics2_001")
        val second = SibionicsJournalPath.directoryFor("Sibionics2_001")
        assertEquals(first, second)
        assertTrue("digest=$first", Regex("[0-9a-f]{24}").matches(first))
    }

    @Test
    fun differentSensorsGetDifferentDirectories() {
        assertNotEquals(
            SibionicsJournalPath.directoryFor("Sibionics2_001"),
            SibionicsJournalPath.directoryFor("Sibionics2_002"),
        )
    }

    @Test
    fun theBackupLayoutAcceptsTheGeneratedPath() {
        val digest = SibionicsJournalPath.directoryFor("Sibionics2_001")
        assertTrue(SibionicsSourceJournalBackup.isJournalPath("sibionics-managed/$digest/source-samples-v1.bin"))
    }
}
