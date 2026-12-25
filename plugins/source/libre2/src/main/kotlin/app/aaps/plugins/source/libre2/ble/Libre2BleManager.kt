package app.aaps.plugins.source.libre2.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import app.aaps.plugins.source.libre2.Libre2LogMarkers.RECONNECT
import app.aaps.plugins.source.libre2.Libre2LogMarkers.SCAN
import app.aaps.plugins.source.libre2.Libre2LogMarkers.SESSION
import app.aaps.plugins.source.libre2.Libre2LogMarkers.maskAddress
import app.aaps.plugins.source.libre2.Libre2LogMarkers.maskSerial
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.ble.Libre2Timers.Timer
import app.aaps.plugins.source.libre2.nativelib.Libre2Gen2
import app.aaps.plugins.source.libre2.ports.Libre2Link
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class Libre2ConnectionState { IDLE, SCANNING, CONNECTING, AUTHENTICATING, STREAMING, WAITING }

interface Libre2BleListener {

    /** Gen 1: gives the unlock payload for the next connection. Must save the higher unlock count first. */
    fun gen1UnlockPayload(sensor: Libre2Sensor): ByteArray?

    /** A full 46 byte frame. [plaintext] is true when it is already decrypted (gen 2). */
    fun onFrame(sensor: Libre2Sensor, frame: ByteArray, plaintext: Boolean)

    /**
     * The sensor hung up (status 19) right after data was switched on and before any frame, or
     * refused the login several times (see [Libre2LoginFailures]). Its pairing is probably lost.
     * [link] is the link that reports it and
     * [sensor] is the pairing that link used. Both can be old when an NFC scan paired the sensor again.
     */
    fun onPairingLost(link: Libre2Link, sensor: Libre2Sensor)
}

/**
 * Bluetooth link to a Libre 2 / Libre 2 Plus sensor. Port of Juggluco Libre2GattCallback.java.
 *
 * The sensor sends one frame every minute in three notifications (20 + 18 + 8 bytes).
 * Gen 1 unlocks with a single write. Gen 2 does a challenge / response first and then
 * encrypts every frame. All work runs on one handler thread, so no locking is needed.
 *
 * Every step is written to [Libre2Log] with the sensor in brackets, for example
 * `LIBRE2_SESSION: [***BCD] services discovered`. The sensor log screen shows these lines.
 */
@SuppressLint("MissingPermission")
class Libre2BleManager(
    private val context: Context,
    private val listener: Libre2BleListener
) : Libre2Link {

    private val _state = MutableStateFlow(Libre2ConnectionState.IDLE)
    override val state: StateFlow<Libre2ConnectionState> = _state.asStateFlow()

    /** Last time a frame came in, 0 when none. */
    private val _lastFrameTime = MutableStateFlow(0L)
    override val lastFrameTime: StateFlow<Long> = _lastFrameTime.asStateFlow()

    private val thread = HandlerThread("Libre2Ble").apply { start() }
    private val handler = Handler(thread.looper)

    /** The waits of the link. They also run while the phone sleeps: the alarm wakes it. */
    private val runTimers = Runnable { onTimers() }
    private val wakeAlarm = Libre2WakeAlarm(context) { handler.post(runTimers) }
    private val timers = Libre2Timers(SystemClock::elapsedRealtime, ::planTimers)

    private val bluetoothManager get() = context.getSystemService(BluetoothManager::class.java)

    private var sensor: Libre2Sensor? = null
    private var gatt: BluetoothGatt? = null
    private var scanning = false
    private var phase = Phase.NONE
    private var session = 0
    private var retries = 0
    /** Juggluco's `justenablednotification`: set when data is switched on, cleared by the first data notification. Kept across reconnects. */
    private var justEnabledData = false
    private val logins = Libre2LoginFailures()
    /** Wait before the next connect, longer for each link that brings no data. */
    private val backoff = Libre2Backoff()
    private val relinkWait = Libre2RelinkWait(SystemClock::elapsedRealtime)

    /** Set by [close] at once, not on the handler thread. A closed link does not call the listener any more. */
    @Volatile private var closed = false

    private val frame = ByteArray(FRAME_BYTES)
    private var have20 = false
    private var have18 = false
    private val authResponse = ByteArray(25)

    /** The sensor in log lines, masked. */
    private val tag: String get() = "[${maskSerial(sensor?.serial)}]"

    private enum class Phase { NONE, GEN2_NOTIFY_LOGIN, GEN2_CHALLENGE, GEN2_RESPONSE, GEN1_UNLOCK, NOTIFY_DATA, STREAMING }

    /** Starts (or restarts) the link to [sensor]. */
    override fun connect(sensor: Libre2Sensor) {
        handler.post { connectInternal(sensor) }
    }

    private fun onTimers() = timers.onWake()

    private fun planTimers(delayMs: Long?) {
        handler.removeCallbacks(runTimers)
        if (delayMs == null) return wakeAlarm.cancel()
        handler.postDelayed(runTimers, delayMs)
        if (delayMs > 0) wakeAlarm.wakeIn(delayMs) else wakeAlarm.cancel()
    }

    private fun connectInternal(newSensor: Libre2Sensor) {
        stopInternal()
        // stopInternal removes all that waits on the handler, also the end that close() posted.
        if (closed) return closeInternal()
        logins.reset(newSensor.generation)
        justEnabledData = false
        backoff.reset()
        sensor = newSensor
        Libre2Log.i(
            "$SESSION: $tag connect addr=${maskAddress(newSensor.address)} gen=${newSensor.generation} " +
                "provisioning=${newSensor.provisioning?.size ?: 0}b unlockCount=${newSensor.unlockCount} state=${newSensor.sensorState}"
        )
        startScan()
    }

    override fun close() {
        Libre2Log.i("$SESSION: [${maskSerial(sensor?.serial)}] close")
        closed = true
        handler.post(::closeInternal)
    }

    private fun closeInternal() {
        stopInternal()
        wakeAlarm.close()
        sensor = null
        _state.value = Libre2ConnectionState.IDLE
        thread.quitSafely()
    }

    private fun stopInternal() {
        handler.removeCallbacksAndMessages(null)
        timers.stopAll()
        stopScan()
        closeSession()
        gatt?.let {
            relinkWait.onOwnClose()
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
        gatt = null
        phase = Phase.NONE
    }

    // ---- scan and connect ----

    private fun startScan() {
        val target = sensor ?: return
        val wait = relinkWait.waitMs()
        if (wait > 0) {
            // This app closed a link that was up: a connect now could land on the old radio link.
            Libre2Log.i("$RECONNECT: $tag own link closed, wait ${wait}ms before the next link")
            _state.value = Libre2ConnectionState.WAITING
            timers.start(Timer.RETRY, wait, ::connectIfIdle)
            return
        }
        // A known sensor only advertises for a moment each minute. A background connect catches it, a scan can miss it.
        val known = target.address?.let { runCatching { bluetoothManager?.adapter?.getRemoteDevice(it) }.getOrNull() }
        if (known != null && bluetoothManager?.adapter?.isEnabled == true) {
            Libre2Log.i("$SCAN: $tag known address, no scan, background connect")
            connectGatt(known, autoConnect = true)
            return
        }
        val scanner = bluetoothManager?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) {
            Libre2Log.w("$SCAN: $tag Bluetooth is off or has no scanner, retry in ${BLUETOOTH_OFF_RETRY_DELAY / 1000}s")
            retryLater(BLUETOOTH_OFF_RETRY_DELAY)
            return
        }
        val filters = mutableListOf(ScanFilter.Builder().setDeviceName(DEVICE_PREFIX + target.serial).build())
        target.address?.let { filters += ScanFilter.Builder().setDeviceAddress(it).build() }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(filters, settings, scanCallback)
            scanning = true
            _state.value = Libre2ConnectionState.SCANNING
            timers.start(Timer.SCAN, SCAN_TIMEOUT, ::onScanTimeout)
            Libre2Log.i("$SCAN: $tag started filters=${filters.size} timeoutMs=$SCAN_TIMEOUT")
        } catch (e: Exception) {
            Libre2Log.e("$ERROR: $tag scan start failed: ${e.message}", e)
            retryLater(RECONNECT_DELAY)
        }
    }

    private fun stopScan() {
        timers.stop(Timer.SCAN)
        if (!scanning) return
        scanning = false
        runCatching { bluetoothManager?.adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
            .onFailure { Libre2Log.w("$SCAN: $tag stop failed: ${it.message}") }
        Libre2Log.i("$SCAN: $tag stopped")
    }

    /** No advert seen: try a direct background connect to the known address. */
    private fun onScanTimeout() {
        Libre2Log.i("$SCAN: $tag no advert after ${SCAN_TIMEOUT / 1000}s")
        stopScan()
        val address = sensor?.address
        val device = address?.let { runCatching { bluetoothManager?.adapter?.getRemoteDevice(it) }.getOrNull() }
        if (device != null) {
            Libre2Log.i("$SCAN: $tag background connect to the known address")
            connectGatt(device, autoConnect = true)
        } else {
            Libre2Log.w("$SCAN: $tag no known address, scan again")
            retryLater(RECONNECT_DELAY)
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post {
                if (!scanning || !matches(result)) return@post
                stopScan()
                Libre2Log.i("$SCAN: $tag target advert seen rssi=${result.rssi}, direct connect")
                connectGatt(result.device, autoConnect = false)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                Libre2Log.e("$ERROR: $tag scan failed errorCode=$errorCode")
                scanning = false
                retryLater(RECONNECT_DELAY)
            }
        }
    }

    private fun matches(result: ScanResult): Boolean {
        val target = sensor ?: return false
        val device = result.device
        Libre2Log.d("$SCAN: $tag advert from ${maskAddress(device.address)} name=${maskSerial(result.scanRecord?.deviceName)} rssi=${result.rssi}")
        if (target.address != null && device.address.equals(target.address, ignoreCase = true)) return true
        // The system cache of the device name is often empty, the advert has the real name.
        val name = result.scanRecord?.deviceName ?: runCatching { device.name }.getOrNull()
        return name == DEVICE_PREFIX + target.serial
    }

    private fun connectGatt(device: BluetoothDevice, autoConnect: Boolean) {
        Libre2Log.i("$SESSION: $tag connectGatt addr=${maskAddress(device.address)} autoConnect=$autoConnect")
        _state.value = Libre2ConnectionState.CONNECTING
        gatt = try {
            device.connectGatt(context, autoConnect, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: SecurityException) {
            // The Bluetooth permission was taken away while AAPS runs. The pre-check asks for it again on the screen.
            Libre2Log.e("$ERROR: $tag connectGatt refused, no Bluetooth permission", e)
            null
        }
        if (gatt == null) {
            Libre2Log.e("$ERROR: $tag connectGatt returned null")
            retryLater(RECONNECT_DELAY)
        } else {
            armLinkTimeout()
        }
    }

    /** Connects again after at least [minimum] ms, or later when the last links brought no data. */
    private fun retryLater(minimum: Long) {
        if (sensor == null) return
        val delay = backoff.nextDelay(minimum)
        Libre2Log.i("$RECONNECT: $tag next try in ${delay}ms triesWithoutData=${backoff.failures}")
        _state.value = Libre2ConnectionState.WAITING
        timers.start(Timer.RETRY, delay, ::connectIfIdle)
    }

    private fun connectIfIdle() {
        if (gatt == null && !scanning) startScan()
    }

    private fun dropConnection(reason: String) {
        Libre2Log.w("$SESSION: $tag drop connection: $reason phase=$phase")
        if (gatt != null) relinkWait.onOwnClose()
        gatt?.disconnect()
    }

    // ---- GATT ----

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (g != gatt) return@post
                Libre2Log.i("$SESSION: $tag connection state=${stateName(newState)} status=$status phase=$phase")
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    relinkWait.onLinkUp()
                    _state.value = Libre2ConnectionState.AUTHENTICATING
                    val asked = g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                    Libre2Log.i("$SESSION: $tag link priority BALANCED asked=$asked")
                    if (!g.discoverServices()) dropConnection("discoverServices")
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (status == STATUS_REMOTE_TERMINATED && phase in GEN2_LOGIN) {
                        logins.onRefused()
                        Libre2Log.w("$SESSION: $tag the sensor ended the link in the login, failures=${logins.count}")
                    }
                    val pairingLost = logins.pairingLost || status == STATUS_REMOTE_TERMINATED && justEnabledData
                    Libre2Log.i(
                        "$SESSION: $tag down status=$status phase=$phase justEnabledData=$justEnabledData " +
                            "loginFailures=${logins.count} lastFrameAgoMs=${lastFrameAgo()}"
                    )
                    closeSession()
                    runCatching { g.close() }
                    gatt = null
                    phase = Phase.NONE
                    relinkWait.onLinkDown()
                    timers.stop(Timer.FRAMES)
                    timers.stop(Timer.LINK)
                    if (pairingLost) {
                        justEnabledData = false
                        // Same as Juggluco resetbluetooth: stop and wait for an NFC scan to pair again.
                        Libre2Log.e("$ERROR: $tag pairing lost (loginFailures=${logins.count}, status=$status), wait for an NFC scan")
                        if (!closed) sensor?.let { listener.onPairingLost(this@Libre2BleManager, it) }
                        return@post
                    }
                    // The sensor advertises only for a short time, so connect again at once, unless
                    // the last links brought no data (then the back-off waits).
                    Libre2Log.i("$RECONNECT: $tag link down, connect again")
                    retryLater(0)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            handler.post {
                if (g != gatt) return@post
                val target = sensor ?: return@post
                val service = g.getService(SERVICE)
                val login = service?.getCharacteristic(LOGIN)
                val data = service?.getCharacteristic(DATA)
                Libre2Log.i("$SESSION: $tag services discovered status=$status service=${service != null} login=${login != null} data=${data != null}")
                if (status != BluetoothGatt.GATT_SUCCESS || login == null || data == null) {
                    dropConnection("service not found, status=$status")
                    return@post
                }
                have20 = false
                have18 = false
                if (target.generation == 2) {
                    phase = Phase.GEN2_NOTIFY_LOGIN
                    Libre2Log.i("$SESSION: $tag gen 2 login, enable login notifications")
                    if (!enableNotify(g, login)) dropConnection("notify login")
                } else {
                    val payload = if (closed) null else listener.gen1UnlockPayload(target)
                    if (payload == null) {
                        dropConnection("no unlock payload")
                        return@post
                    }
                    phase = Phase.GEN1_UNLOCK
                    Libre2Log.i("$SESSION: $tag gen 1 unlock, payload ${payload.size}b")
                    writeWithRetry(g, login, payload, "unlock")
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            handler.post {
                if (g != gatt) return@post
                Libre2Log.d("$SESSION: $tag descriptor write ${characteristicName(descriptor.characteristic?.uuid)} status=$status phase=$phase")
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    dropConnection("descriptor write status=$status")
                    return@post
                }
                when (phase) {
                    Phase.GEN2_NOTIFY_LOGIN -> {
                        Libre2Log.i("$SESSION: $tag login notifications enabled, ask for a challenge")
                        phase = Phase.GEN2_CHALLENGE
                        val login = g.getService(SERVICE)?.getCharacteristic(LOGIN) ?: return@post dropConnection("login lost")
                        writeWithRetry(g, login, byteArrayOf(0x20), "challenge request")
                    }

                    Phase.NOTIFY_DATA       -> {
                        phase = Phase.STREAMING
                        _state.value = Libre2ConnectionState.STREAMING
                        Libre2Log.i("$SESSION: $tag data notifications enabled, streaming")
                        // Stay at BALANCED. LOW_POWER was tried here to save battery, but a bug report
                        // then showed the sensor link dropping every minute, mostly by link timeout
                        // (HCI reason 8) a few seconds after this point. Each drop costs a new
                        // connection and login, which uses more power than LOW_POWER saved.
                        armWatchdog()
                    }

                    else                    -> Unit
                }
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            handler.post {
                if (g != gatt) return@post
                Libre2Log.d("$SESSION: $tag write ${characteristicName(characteristic.uuid)} done status=$status phase=$phase")
                if (phase != Phase.GEN1_UNLOCK) return@post
                // Same rule as Juggluco: two failed unlocks in a row mean the sensor no longer accepts our pairing.
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    logins.onRefused()
                    Libre2Log.e("$ERROR: $tag unlock refused status=$status failures=${logins.count}")
                    return@post dropConnection("unlock write status=$status, failures=${logins.count}")
                }
                logins.onAccepted()
                Libre2Log.i("$SESSION: $tag the sensor accepted the unlock, enable data")
                enableData(g)
            }
        }

        @Deprecated("Used below Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            onChanged(g, characteristic.uuid, value.copyOf())
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            onChanged(g, characteristic.uuid, value.copyOf())
        }
    }

    private fun onChanged(g: BluetoothGatt, uuid: UUID, value: ByteArray) = handler.post {
        if (g != gatt) return@post
        when {
            uuid == DATA && phase == Phase.STREAMING -> onDataPart(value)
            uuid == LOGIN && phase == Phase.GEN2_CHALLENGE -> onChallenge(g, value)
            uuid == LOGIN && phase == Phase.GEN2_RESPONSE -> onAuthResponse(g, value)
            else                                           -> Libre2Log.d("$SESSION: $tag ${characteristicName(uuid)} ${value.size}b ignored phase=$phase")
        }
    }

    private fun onChallenge(g: BluetoothGatt, challenge: ByteArray) {
        val target = sensor ?: return
        val provisioning = target.provisioning
        Libre2Log.i("$SESSION: $tag challenge ${challenge.size}b provisioning=${provisioning?.size ?: 0}b")
        if (challenge.size != 14 || provisioning == null || provisioning.size != 12) return dropConnection("bad challenge ${challenge.size}")
        closeSession()
        val rootSlot = (provisioning[10].toInt() and 0xff) or ((provisioning[11].toInt() and 0xff) shl 8)
        val newSession = Libre2Gen2.openSession(rootSlot, target.uid)
        if (newSession <= 0) return dropConnection("open session $newSession")
        val request = Libre2Gen2.bleAuth(newSession, BLE_AUTH_COMMAND, provisioning, challenge)
        if (request == null || request.size != 19) {
            Libre2Gen2.closeSession(newSession)
            return dropConnection("auth request")
        }
        session = newSession
        Libre2Log.i("$SESSION: $tag auth session open rootSlot=$rootSlot, send auth request")
        phase = Phase.GEN2_RESPONSE
        val login = g.getService(SERVICE)?.getCharacteristic(LOGIN) ?: return dropConnection("login lost")
        writeWithRetry(g, login, request, "auth request")
    }

    private fun onAuthResponse(g: BluetoothGatt, value: ByteArray) {
        Libre2Log.d("$SESSION: $tag auth response part ${value.size}b")
        if (value.size == 7) {
            value.copyInto(authResponse, 0)
            return
        }
        if (value.size != 18) return dropConnection("auth response length ${value.size}")
        value.copyInto(authResponse, 7)
        if (session <= 0 || !Libre2Gen2.acceptBle(session, authResponse)) {
            closeSession()
            logins.onRefused()
            // The login is over: the end of the link must not count as a second failure.
            phase = Phase.NONE
            Libre2Log.e("$ERROR: $tag the sensor answer to the login was not accepted, failures=${logins.count}")
            return dropConnection("auth not accepted")
        }
        logins.onAccepted()
        Libre2Log.i("$SESSION: $tag login accepted, enable data")
        enableData(g)
    }

    private fun enableData(g: BluetoothGatt) {
        val data = g.getService(SERVICE)?.getCharacteristic(DATA) ?: return dropConnection("data lost")
        phase = Phase.NOTIFY_DATA
        justEnabledData = true
        retries = 0
        tryEnableData(g, data)
    }

    private fun tryEnableData(g: BluetoothGatt, data: BluetoothGattCharacteristic) {
        if (enableNotify(g, data)) return
        Libre2Log.w("$SESSION: $tag enable data notifications failed, attempt=${retries + 1}")
        if (++retries <= WRITE_RETRIES) handler.postDelayed({ if (g == gatt) tryEnableData(g, data) }, WRITE_RETRY_DELAY)
        else dropConnection("notify data")
    }

    private fun onDataPart(value: ByteArray) {
        justEnabledData = false
        when (value.size) {
            20 -> {
                value.copyInto(frame, 0)
                have20 = true
                have18 = false
            }

            18 -> if (have20) {
                value.copyInto(frame, 20)
                have18 = true
            } else Libre2Log.w("$SESSION: $tag 18b part without the 20b part, dropped")

            8  -> if (have20 && have18) {
                have20 = false
                have18 = false
                value.copyInto(frame, 38)
                handleFrame(frame.copyOf())
            } else Libre2Log.w("$SESSION: $tag 8b part without the first parts, dropped")

            else -> Libre2Log.w("$SESSION: $tag unexpected data length ${value.size}")
        }
    }

    private fun handleFrame(raw: ByteArray) {
        if (closed) return
        val target = sensor ?: return
        val gen2 = target.generation == 2
        val plain = if (gen2) Libre2Gen2.decryptBle(session, raw) else raw
        if (plain == null) {
            Libre2Log.e("$ERROR: $tag frame decrypt failed")
            return
        }
        Libre2Log.d("$SESSION: $tag frame ${raw.size}b gen=${target.generation} lastFrameAgoMs=${lastFrameAgo()}")
        _lastFrameTime.value = System.currentTimeMillis()
        backoff.onData()
        armWatchdog()
        try {
            listener.onFrame(target, plain, gen2)
        } catch (e: Exception) {
            Libre2Log.e("$ERROR: $tag frame handling failed: ${e.message}", e)
        }
    }

    private fun armWatchdog() {
        timers.stop(Timer.LINK)
        timers.start(Timer.FRAMES, WATCHDOG_TIMEOUT, ::onNoFrame)
    }

    private fun armLinkTimeout() {
        timers.start(Timer.LINK, LINK_TIMEOUT, ::onLinkTimeout)
    }

    /**
     * A background connect (autoConnect) has no time limit. Android can drop the request and not tell the app,
     * for example when the phone is in deep sleep. Then the app waits for ever, and only an NFC scan starts a new
     * connect. In one night this stopped the glucose values for more than 8 hours.
     *
     * So when no data comes in [LINK_TIMEOUT] after a connect, close the request and connect again. This needs no
     * NFC scan: the new connect uses the same address and unlock data. Data from the sensor stops this timer,
     * then [onNoFrame] takes over.
     */
    private fun onLinkTimeout() {
        val g = gatt ?: return
        Libre2Log.w("$RECONNECT: $tag no data ${LINK_TIMEOUT / 1000}s after connect, phase=$phase, connect again")
        relinkWait.onOwnClose()
        closeSession()
        runCatching { g.disconnect() }
        runCatching { g.close() }
        gatt = null
        phase = Phase.NONE
        retryLater(0)
    }

    /** The sensor sends a frame every minute. A link that stays silent is dead, even if Android did not report it. */
    private fun onNoFrame() {
        val g = gatt ?: return
        Libre2Log.w("$RECONNECT: $tag no frame for ${WATCHDOG_TIMEOUT / 1000}s, the link is dead, connect again")
        relinkWait.onOwnClose()
        closeSession()
        runCatching { g.disconnect() }
        runCatching { g.close() }
        gatt = null
        phase = Phase.NONE
        retryLater(0)
    }

    private fun closeSession() {
        val s = session
        session = 0
        if (s > 0) {
            Libre2Gen2.closeSession(s)
            Libre2Log.d("$SESSION: $tag auth session closed")
        }
    }

    /** Milliseconds since the last frame, -1 when there was none. */
    private fun lastFrameAgo(): Long = _lastFrameTime.value.let { if (it == 0L) -1 else System.currentTimeMillis() - it }

    private fun stateName(state: Int): String = when (state) {
        BluetoothProfile.STATE_CONNECTED     -> "CONNECTED"
        BluetoothProfile.STATE_CONNECTING    -> "CONNECTING"
        BluetoothProfile.STATE_DISCONNECTING -> "DISCONNECTING"
        BluetoothProfile.STATE_DISCONNECTED  -> "DISCONNECTED"
        else                                 -> state.toString()
    }

    private fun characteristicName(uuid: UUID?): String = when (uuid) {
        LOGIN -> "login"
        DATA  -> "data"
        else  -> uuid.toString()
    }

    // ---- low level GATT helpers ----

    private fun enableNotify(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic): Boolean {
        if (!g.setCharacteristicNotification(characteristic, true)) return false
        val descriptor = characteristic.getDescriptor(CCCD) ?: return false
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            g.writeDescriptor(descriptor)
        }
    }

    private fun write(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(characteristic, value, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            characteristic.writeType = type
            @Suppress("DEPRECATION")
            characteristic.value = value
            @Suppress("DEPRECATION")
            g.writeCharacteristic(characteristic)
        }
    }

    private fun writeWithRetry(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, what: String, attempt: Int = 0) {
        if (g != gatt) return
        if (write(g, characteristic, value)) {
            Libre2Log.d("$SESSION: $tag wrote $what ${value.size}b attempt=$attempt")
            return
        }
        if (attempt < WRITE_RETRIES) {
            Libre2Log.w("$SESSION: $tag write $what busy, attempt=$attempt")
            handler.postDelayed({ writeWithRetry(g, characteristic, value, what, attempt + 1) }, WRITE_RETRY_DELAY)
        } else {
            Libre2Log.e("$ERROR: $tag write $what failed after ${attempt + 1} attempts")
            dropConnection("write $what")
        }
    }

    companion object {

        val SERVICE: UUID = UUID.fromString("0000fde3-0000-1000-8000-00805f9b34fb")
        val LOGIN: UUID = UUID.fromString("0000f001-0000-1000-8000-00805f9b34fb")
        val DATA: UUID = UUID.fromString("0000f002-0000-1000-8000-00805f9b34fb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        const val DEVICE_PREFIX = "ABBOTT"
        private const val FRAME_BYTES = 46
        private const val BLE_AUTH_COMMAND = 0x1f
        private const val WRITE_RETRIES = 5
        private const val WRITE_RETRY_DELAY = 100L
        private const val RECONNECT_DELAY = 5_000L
        private const val BLUETOOTH_OFF_RETRY_DELAY = 60_000L
        private const val SCAN_TIMEOUT = 60_000L
        private const val WATCHDOG_TIMEOUT = 180_000L

        /**
         * The time a connect can take before [onLinkTimeout] starts a new one. The sensor advertises only once a
         * minute, and a real log showed a background connect that took almost 5 minutes and then worked. 6 minutes
         * does not stop such a connect.
         */
        private const val LINK_TIMEOUT = 360_000L
        private const val STATUS_REMOTE_TERMINATED = 19

        /** The phases in which a gen 2 sensor checks the login. */
        private val GEN2_LOGIN = setOf(Phase.GEN2_NOTIFY_LOGIN, Phase.GEN2_CHALLENGE, Phase.GEN2_RESPONSE)
    }
}
