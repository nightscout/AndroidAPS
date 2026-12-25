package app.aaps.plugins.dexcomg7.driver

/** The desktop has no Bluetooth for a sensor, so only the shared tests and the emulated sensors use this clock. */
internal actual fun g7ElapsedMs(): Long = System.nanoTime() / 1_000_000L
