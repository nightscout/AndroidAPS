package info.nightscout.comboctl.base

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Base class for Bluetooth specific exceptions.
 *
 * @param message The detail message.
 * @param cause Throwable that further describes the cause of the exception.
 */
open class BluetoothException(message: String?, cause: Throwable?) : ComboIOException(message, cause) {
    constructor(message: String) : this(message, null)
    constructor(cause: Throwable) : this(null, cause)
}

/**
 * Base class for exceptions that get thrown when permissions for scanning, connecting etc. are missing.
 *
 * Subclasses contain OS specific information, like the exact missing permissions.
 *
 * @param message The detail message.
 * @param cause Throwable that further describes the cause of the exception.
 */
open class BluetoothPermissionException(message: String?, cause: Throwable?) : BluetoothException(message, cause) {
    constructor(message: String) : this(message, null)
    constructor(cause: Throwable) : this(null, cause)
}

/**
 * Exception thrown when trying to use Bluetooth even though the adapter is not enabled.
 *
 * Note that unlike [BluetoothNotAvailableException], here, the adapter _does_ exist,
 * and is just currently turned off.
 */
open class BluetoothNotEnabledException : BluetoothException("Bluetooth is not enabled")

/**
 * Exception thrown when trying to use Bluetooth even though there no adapter available.
 *
 * "Not available" typically means that the platform has no Bluetooth hardware, or that
 * said hardware is inaccessible.
 */
open class BluetoothNotAvailableException : BluetoothException("Bluetooth is not available - there is no usable adapter")

/**
 * Exception thrown when no connection could be set up, and the time that the attempts took shows that
 * they waited for something else on the phone, see [waitedForOtherConnections].
 */
open class BluetoothBusyException(message: String?, cause: Throwable?) : BluetoothException(message, cause)

/**
 * True if most of the failed connection attempts waited in the Bluetooth queue of the phone.
 *
 * Android asks one device at a time for its services. A pump that does not answer ends an attempt after
 * 5 seconds. When another app tries again and again to connect to a device that is not there, each attempt
 * also waits for that one, and takes 10 to 15 seconds (#5767). An attempt that takes much longer is
 * something else: there, the pump took the connection and did not go on (#5496).
 */
fun waitedForOtherConnections(failedAttempts: List<Duration>): Boolean =
    failedAttempts.count { it in 8.seconds..30.seconds } * 2 > failedAttempts.size
