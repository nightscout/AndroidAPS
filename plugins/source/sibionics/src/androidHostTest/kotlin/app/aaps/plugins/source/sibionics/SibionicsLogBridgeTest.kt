package app.aaps.plugins.source.sibionics

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify

class SibionicsLogBridgeTest {

    @Test
    fun facadeLinesReachTheLoggerAtTheirLevel() {
        val logger = mock<AAPSLogger>()
        SibionicsLogBridge.install(logger)
        try {
            SibionicsLog.d("tag", "debug line")
            SibionicsLog.i(null, "info line")
            SibionicsLog.w("tag", "warn line")
            SibionicsLog.e("tag", "error line")

            verify(logger).debug(LTag.BGSOURCE, "tag: debug line")
            verify(logger).info(LTag.BGSOURCE, "info line")
            verify(logger).warn(LTag.BGSOURCE, "tag: warn line")
            verify(logger).error(LTag.BGSOURCE, "tag: error line")
        } finally {
            SibionicsLogBridge.uninstall()
        }

        assertNull(SibionicsLog.sink)
    }
}
