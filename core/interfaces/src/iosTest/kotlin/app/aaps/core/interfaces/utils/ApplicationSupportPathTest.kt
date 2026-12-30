package app.aaps.core.interfaces.utils

import platform.Foundation.NSFileManager
import kotlin.test.Test
import kotlin.test.assertTrue

class ApplicationSupportPathTest {

    /** The file is in Application Support, not in Documents, which the Files app can show, and its directory exists. */
    @Test
    fun theFileIsInApplicationSupport() {
        val path = applicationSupportPath("history.db")

        assertTrue(path.endsWith("/Library/Application Support/history.db"), path)
        assertTrue(NSFileManager.defaultManager.fileExistsAtPath(path.removeSuffix("/history.db")))
    }
}
