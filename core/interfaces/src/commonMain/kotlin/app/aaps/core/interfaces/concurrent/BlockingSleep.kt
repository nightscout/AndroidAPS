package app.aaps.core.interfaces.concurrent

/**
 * Blocks the calling thread for [ms] milliseconds, also when the thread is interrupted, as Android's
 * `SystemClock.sleep` does. `runBlocking { delay(ms) }` is not the same: it throws when the thread is interrupted.
 *
 * For a driver that waits on the command queue's thread on purpose: the queue must not start the next command before
 * the pump is done.
 */
expect fun sleepBlocking(ms: Long)