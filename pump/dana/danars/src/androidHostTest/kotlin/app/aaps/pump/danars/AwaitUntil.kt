package app.aaps.pump.danars

/** True once [condition] holds, false when it still does not after [timeoutMs]. For what happens on other threads. */
fun awaitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + timeoutMs
    while (!condition()) {
        if (System.currentTimeMillis() > end) return false
        Thread.sleep(10)
    }
    return true
}
