package app.aaps.plugins.dexcomg7.driver

import app.aaps.core.interfaces.concurrent.sleepBlocking

/** Always serves the whole wait: iOS cannot interrupt a thread. A session that is stopped sees that after the wait. */
internal actual fun g7Sleep(millis: Long): Boolean {
    sleepBlocking(millis)
    return true
}
