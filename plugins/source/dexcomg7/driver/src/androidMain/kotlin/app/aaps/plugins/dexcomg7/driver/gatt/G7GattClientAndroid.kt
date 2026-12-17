package app.aaps.plugins.dexcomg7.driver.gatt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import app.aaps.plugins.dexcomg7.driver.G7Log
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Platform GATT client for ONE+ / G7 Direct family UUIDs.
 *
 * Auth/ExtraData for KEKS; Control for EGV (Ob1 style).
 *
 * Mirrors Ob1/xDrip constraints:
 * - **one outstanding GATT op** at a time (avoids Android 13+ status 201 /
 *   [BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY])
 * - CCCD: ExtraData notify → Authentication **indication** before ready
 * - ExtraData writes use [WRITE_TYPE_NO_RESPONSE]; Auth and **Control** use [WRITE_TYPE_DEFAULT]
 *   (Control write-with-response is required by ONE+; no-response → peer status 19 after auth)
 *
 * ⚠️ ASYNC IMPACT: callbacks on binder thread; await* / connect / writes block bleExecutor only.
 */
@SuppressLint("MissingPermission")
class G7GattClientAndroid(
    private val appContext: Context,
    private val profile: OemDeviceProfile = DeviceProfileRegistry.resolve(),
) : G7GattClient {

    private val bluetoothManager =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var device: BluetoothDevice? = null

    /** The device of the last link. Kept after the link closes, so [removeBond] works between two links. */
    @Volatile private var lastDevice: BluetoothDevice? = null
    @Volatile private var authChar: BluetoothGattCharacteristic? = null
    @Volatile private var extraChar: BluetoothGattCharacteristic? = null
    @Volatile private var controlChar: BluetoothGattCharacteristic? = null
    @Volatile private var backfillChar: BluetoothGattCharacteristic? = null
    @Volatile private var connected = false
    /** True while an optional post-ready MTU request is in flight (do not re-discover). */
    @Volatile private var pendingPostReadyMtu = false
    @Volatile private var lastCloseElapsedMs = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val readyLatch = AtomicReferenceLatch()

    /** BALANCED requests sent on the current link by [G7LinkParameterPolicy]; reset in connect(). */
    @Volatile private var normalRequestsThisLink = 0

    /** The `autoConnect` flag of the connect that is running, see [holdAwakeAfterAutoConnect]. */
    @Volatile private var connectingWithAutoConnect = false

    /** GATT status of the last STATE_DISCONNECTED of the current link; null after connect() starts. */
    @Volatile private var lastLinkDownStatus: Int? = null
    /** Tagged Auth/ExtraData frames for KEKS (Ob1 routes by UUID). */
    private val keksQueue = LinkedBlockingQueue<TaggedKeksNotify>(32)
    private val controlQueue = LinkedBlockingQueue<ByteArray>(32)
    private val backfillQueue = LinkedBlockingQueue<ByteArray>(64)

    /** Serializes writeCharacteristic / writeDescriptor from bleExecutor. */
    private val gattOpLock = Any()
    private val pendingOpLatch = AtomicReferenceLatch()
    private val pendingOpStatus = AtomicInteger(BluetoothGatt.GATT_SUCCESS)

    /**
     * CCCD setup state machine (runs on binder callbacks — must not block waiting for itself).
     * Ob1 order: ExtraData notification, then Authentication indication.
     */
    private enum class CccdPhase { NONE, EXTRA, AUTH, DONE }

    @Volatile private var cccdPhase = CccdPhase.NONE

    /** Juggluco-style bond wait — counted down from [bondReceiver] on BOND_BONDED. */
    @Volatile private var bondCompleteLatch: CountDownLatch? = null
    @Volatile private var bondReceiverRegistered = false
    /** True after Auth/Extra CCCD teardown until restored — forces restore even on early bonded. */
    @Volatile private var keksCccdTornDown = false
    /** Set from bond receiver; consumed on bleExecutor under [gattOpLock]. */
    @Volatile private var requestKeksTeardown = false

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
            val d = readBondIntentDevice(intent) ?: return
            val current = device
            if (current == null || !d.address.equals(current.address, ignoreCase = true)) return
            val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
            when (state) {
                BluetoothDevice.BOND_BONDING -> {
                    G7Log.i(
                        "${G7LogMarkers.SESSION}: BOND_BONDING — request KEKS CCCD teardown (Juggluco)",
                    )
                    // Do not touch GATT from the receiver thread — bleExecutor performs teardown.
                    requestKeksTeardown = true
                }
                BluetoothDevice.BOND_BONDED -> {
                    G7Log.i("${G7LogMarkers.SESSION}: BOND_BONDED (receiver)")
                    bondCompleteLatch?.countDown()
                }
                BluetoothDevice.BOND_NONE -> {
                    G7Log.w("${G7LogMarkers.SESSION}: BOND_NONE during wait")
                }
            }
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (!isCurrentGatt(g)) {
                G7Log.d(
                    "${G7LogMarkers.SESSION}: ignore stale gatt state=$newState status=$status",
                )
                return
            }
            G7Log.i(
                "${G7LogMarkers.SESSION}: gatt state=$newState status=$status",
            )
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected = true
                holdAwakeAfterAutoConnect()
                // Juggluco's Dex/ONE+ path lets the OS negotiate the interval. Forcing HIGH
                // (7.5 ms) correlated with peer status 19 right after the post-auth 0x4E, so this
                // is off by default (see [OemDeviceProfile.forceHighConnectionPriority]).
                if (profile.forceHighConnectionPriority) {
                    try {
                        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                    } catch (_: Throwable) {
                    }
                }
                // Juggluco: wait out BOND_BONDING before discoverServices.
                val bond = g.device?.bondState ?: BluetoothDevice.BOND_NONE
                if (bond == BluetoothDevice.BOND_BONDING) {
                    G7Log.i(
                        "${G7LogMarkers.SESSION}: wait BOND_BONDING before discover",
                    )
                    scheduleDiscoverWhenBondReady(g)
                } else {
                    beginPostConnect(g)
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                G7Log.i(
                    "${G7LogMarkers.SESSION}: link down status=$status " +
                        G7AudioLinkState.describe(appContext, bluetoothManager.adapter),
                )
                connected = false
                lastLinkDownStatus = status
                readyLatch.fail("disconnected status=$status")
                completePendingOp(BluetoothGatt.GATT_FAILURE)
                poisonNotifyQueues()
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (!isCurrentGatt(g)) return
            G7Log.i("${G7LogMarkers.SESSION}: mtu=$mtu status=$status")
            if (pendingPostReadyMtu) {
                pendingPostReadyMtu = false
                return
            }
            g.discoverServices()
        }

        /**
         * Android reports the parameters of the link after every change. Not in the public SDK (hidden
         * since API 26), so it has no `override`; Android still calls it, because it is the same method
         * of [BluetoothGattCallback].
         *
         * Always logged, so the parameters are visible without an HCI snoop log. When the sensor's own
         * preferred parameters gave the link a peripheral latency, ask for Android's normal ones; a
         * normal link is left alone. See [G7LinkParameterPolicy].
         */
        @Suppress("unused")
        fun onConnectionUpdated(g: BluetoothGatt, interval: Int, latency: Int, timeout: Int, status: Int) {
            if (!isCurrentGatt(g)) return
            G7Log.i("${G7LogMarkers.SESSION}: link params ${G7LinkParameterPolicy.describe(interval, latency, timeout, status)}")
            if (status != BluetoothGatt.GATT_SUCCESS) return
            if (G7LinkParameterPolicy.requestNormalAfterUpdate(latency, normalRequestsThisLink)) {
                normalRequestsThisLink++
                requestPriority(g, BluetoothGatt.CONNECTION_PRIORITY_BALANCED, "normal (latency $latency)")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (!isCurrentGatt(g)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                readyLatch.fail("discover status=$status")
                return
            }
            val delayMs = profile.postDiscoverDelayMs
            if (delayMs > 0L) {
                G7Log.d(
                    "${G7LogMarkers.SESSION}: post-discover settle ${delayMs}ms",
                )
                // Never sleep on the binder thread — schedule CCCD after Ob1-style pause.
                mainHandler.postDelayed({ beginCccdSetup(g) }, delayMs)
            } else {
                beginCccdSetup(g)
            }
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (!isCurrentGatt(g)) return
            G7Log.d(
                "${G7LogMarkers.SESSION}: descriptorWrite uuid=${descriptor.uuid} status=$status phase=$cccdPhase",
            )
            // bleExecutor-driven CCCD (Control / Backfill / bond teardown) uses the op latch.
            if (cccdPhase == CccdPhase.DONE || cccdPhase == CccdPhase.NONE) {
                completePendingOp(status)
                return
            }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                readyLatch.fail("CCCD write status=$status phase=$cccdPhase")
                cccdPhase = CccdPhase.NONE
                return
            }
            when (cccdPhase) {
                CccdPhase.EXTRA -> {
                    cccdPhase = CccdPhase.AUTH
                    if (!submitAuthCccd(g)) {
                        readyLatch.fail("Auth CCCD submit failed")
                        cccdPhase = CccdPhase.NONE
                    }
                }
                CccdPhase.AUTH -> {
                    cccdPhase = CccdPhase.DONE
                    readyLatch.complete()
                    G7Log.i(
                        "${G7LogMarkers.SESSION}: gatt ready control=${controlChar != null} " +
                            "backfill=${backfillChar != null}",
                    )
                    maybeRequestMtuAfterReady(g)
                }
                else -> Unit
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (!isCurrentGatt(g)) return
            G7Log.d(
                "${G7LogMarkers.SESSION}: charWrite uuid=${characteristic.uuid} status=$status",
            )
            completePendingOp(status)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (!isCurrentGatt(g)) return
            onNotify(characteristic.uuid, characteristic.value)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (!isCurrentGatt(g)) return
            onNotify(characteristic.uuid, value)
        }

        private fun onNotify(uuid: UUID, value: ByteArray?) {
            if (value == null) return
            val copy = value.copyOf()
            when (uuid) {
                G7GattUuids.Authentication ->
                    keksQueue.offer(TaggedKeksNotify(G7KeksNotifySource.AUTHENTICATION, copy))
                G7GattUuids.ExtraData ->
                    keksQueue.offer(TaggedKeksNotify(G7KeksNotifySource.EXTRA_DATA, copy))
                G7GattUuids.Control -> controlQueue.offer(copy)
                G7GattUuids.ProbablyBackfill -> backfillQueue.offer(copy)
            }
        }
    }

    /**
     * Keeps the processor awake for a moment after an `autoConnect` brought the link up.
     *
     * A watch waits for the sensor with a standing connect and no wake lock, so the device may be
     * asleep when the sensor connects. The discovery and the notification setup that follow run on
     * timers, and a suspended processor stretches those (a 500 ms wait took 27.7 s in a field log)
     * until the sensor gives up. The session takes its own lock when [connect] returns; this one
     * covers the seconds before that and ends by itself.
     */
    private fun holdAwakeAfterAutoConnect() {
        if (!connectingWithAutoConnect) return
        try {
            val power = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AndroidAPS::DexcomG7LinkUp")
                .acquire(LINK_UP_WAKE_LOCK_MS)
        } catch (t: Throwable) {
            G7Log.w("${G7LogMarkers.SESSION}: link-up wakeLock ${t.message}")
        }
    }

    override fun connect(deviceAddress: String, autoConnect: Boolean) {
        connectingWithAutoConnect = autoConnect
        // Close any prior GATT without poisoning queues — then clear. Previously
        // clear()+disconnectInternal() re-inserted empty sentinels so KEKS awaitNotify
        // returned immediately ("notify timeout step=0" in the same ms as Auth write).
        disconnectInternal(poisonQueues = false)
        awaitPostCloseSettle()
        keksQueue.clear()
        controlQueue.clear()
        backfillQueue.clear()
        readyLatch.reset()
        lastLinkDownStatus = null
        normalRequestsThisLink = 0
        cccdPhase = CccdPhase.NONE
        pendingPostReadyMtu = false
        pendingOpLatch.reset()
        if (deviceAddress.isBlank()) {
            error("G7_GATT: device address blank — scan UI required")
        }
        val adapter = bluetoothManager.adapter
            ?: error("G7_GATT: Bluetooth adapter null")
        if (!adapter.isEnabled) {
            error("G7_GATT: Bluetooth disabled")
        }
        val handoff = profile.scanHandoffMs.coerceAtLeast(0L)
        if (handoff > 0L) {
            G7Log.d(
                "${G7LogMarkers.SESSION}: scan→connect handoff ${handoff}ms",
            )
            sleepQuiet(handoff)
        }
        val remote: BluetoothDevice = try {
            adapter.getRemoteDevice(deviceAddress)
        } catch (_: Throwable) {
            error("G7_GATT: invalid address")
        }
        device = remote
        lastDevice = remote
        G7Log.i(
            "${G7LogMarkers.SESSION}: connectGatt autoConnect=$autoConnect " +
                "mtuOnConnect=${profile.requestMtuOnConnect}",
        )
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            remote.connectGatt(appContext, autoConnect, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            @Suppress("DEPRECATION")
            remote.connectGatt(appContext, autoConnect, callback)
        }
        val timeout = if (autoConnect) {
            maxOf(profile.connectTimeoutMs, profile.autoConnectTimeoutMs)
        } else {
            profile.connectTimeoutMs
        }
        val ok = readyLatch.await(timeout)
        if (!ok) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: connect timeout autoConnect=$autoConnect " +
                    G7AudioLinkState.describe(appContext, adapter),
            )
            disconnectInternal(poisonQueues = true)
            error("G7_GATT: connect/discover timeout ${timeout}ms")
        }
        val err = readyLatch.error
        if (err != null) {
            disconnectInternal(poisonQueues = true)
            error("G7_GATT: $err")
        }
        // Drop CCCD-setup noise / late disconnect sentinels before KEKS awaits Auth notifies.
        keksQueue.clear()
        controlQueue.clear()
        backfillQueue.clear()
    }

    override fun disconnect() {
        // Ends a connect that is still waiting, so stop() does not hang for the whole autoConnect
        // wait (up to [OemDeviceProfile.autoConnectTimeoutMs]). connect() resets the latch first,
        // so this cannot fail a later connect.
        readyLatch.fail("disconnect requested")
        disconnectInternal(poisonQueues = true)
    }

    override fun lastLinkDownStatus(): Int? = lastLinkDownStatus

    override fun isConnected(): Boolean = connected && gatt != null

    private fun requestPriority(g: BluetoothGatt, priority: Int, why: String) {
        try {
            val asked = g.requestConnectionPriority(priority)
            G7Log.i("${G7LogMarkers.SESSION}: link priority $why asked=$asked")
        } catch (e: Throwable) {
            G7Log.w("${G7LogMarkers.SESSION}: link priority $why failed, ${e.javaClass.simpleName}")
        }
    }

    override fun writeAuthentication(payload: ByteArray?) {
        // Ob1: Authentication uses WRITE_TYPE_DEFAULT.
        writeChar(
            characteristic = authChar,
            payload = payload,
            label = "Auth",
            writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
        )
    }

    override fun writeExtraData(payload: ByteArray?) {
        if (payload == null || payload.isEmpty()) return
        // Ob1 doNext: ExtraData in ≤20-byte chunks, WRITE_TYPE_NO_RESPONSE, short gaps.
        var offset = 0
        while (offset < payload.size) {
            val end = minOf(offset + EXTRA_DATA_CHUNK, payload.size)
            writeChar(
                characteristic = extraChar,
                payload = payload.copyOfRange(offset, end),
                label = "ExtraData",
                writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE,
            )
            offset = end
            if (offset < payload.size) {
                sleepQuiet(EXTRA_DATA_CHUNK_GAP_MS)
            }
        }
        sleepQuiet(EXTRA_DATA_AFTER_MS)
    }

    override fun writeControl(payload: ByteArray?) {
        // Control (0x4E EGlucose request, 0x59 backfill, 0x26 SessionStart) MUST be written WITH
        // response. Juggluco forces charact[0].setWriteType(WRITE_TYPE_DEFAULT) (DexGattCallback);
        // sending 0x4E as WRITE_TYPE_NO_RESPONSE made the ONE+ terminate the link with peer
        // status 19 ~3 s after auth (field log 00:29:54, no EGV ever streamed).
        writeChar(
            characteristic = controlChar,
            payload = payload,
            label = "Control",
            writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
        )
    }

    override fun enableControlNotifications() {
        val g = gatt ?: error("G7_GATT: not connected")
        val c = controlChar ?: error("G7_GATT: Control characteristic missing")
        // Juggluco Dex path: Control NOTIFY then immediate 0x4E. Ob1 uses indications —
        // try notify first, fall back to indicate if the stack rejects it.
        try {
            runBlockingDescriptorWrite(g, c, indicate = false)
            G7Log.i("${G7LogMarkers.SESSION}: Control notifications enabled")
        } catch (t: Throwable) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: Control NOTIFY failed (${t.message}) — INDICATE fallback",
            )
            enableControlIndications()
        }
    }

    override fun enableControlIndications() {
        val g = gatt ?: error("G7_GATT: not connected")
        val c = controlChar ?: error("G7_GATT: Control characteristic missing")
        runBlockingDescriptorWrite(g, c, indicate = true)
        G7Log.i("${G7LogMarkers.SESSION}: Control indications enabled")
    }

    override fun enableBackfillNotifications() {
        val g = gatt ?: error("G7_GATT: not connected")
        val c = backfillChar ?: error("G7_GATT: ProbablyBackfill characteristic missing")
        // Ob1 uses notifications (not indications) on ProbablyBackfill.
        runBlockingDescriptorWrite(g, c, indicate = false)
        G7Log.i("${G7LogMarkers.SESSION}: Backfill notifications enabled")
    }

    override fun isBonded(): Boolean {
        val d = device ?: return false
        return d.bondState == BluetoothDevice.BOND_BONDED
    }

    override fun createBond(): Boolean {
        val d = device ?: error("G7_GATT: no device for bond")
        ensureBondReceiverRegistered()
        // Arm latch BEFORE createBond so a fast BOND_BONDED cannot be missed
        // (race between createBond() and awaitBondComplete latch assign).
        if (bondCompleteLatch == null) {
            bondCompleteLatch = CountDownLatch(1)
        }
        if (d.bondState == BluetoothDevice.BOND_BONDED) {
            G7Log.i("${G7LogMarkers.SESSION}: already bonded")
            bondCompleteLatch?.countDown()
            return true
        }
        // Juggluco: createBond(TRANSPORT_LE) via reflection — critical on Samsung.
        G7Log.i("${G7LogMarkers.SESSION}: createBond TRANSPORT_LE")
        return createBondLe(d)
    }

    override fun removeBond(): Boolean {
        val d = device ?: lastDevice ?: return false
        val state = try {
            d.bondState
        } catch (_: Throwable) {
            return false
        }
        if (state == BluetoothDevice.BOND_NONE) {
            G7Log.i("${G7LogMarkers.SESSION}: removeBond no-op (already BOND_NONE)")
            return true
        }
        return try {
            val method = d.javaClass.getMethod("removeBond")
            val ok = method.invoke(d) as Boolean
            G7Log.i(
                "${G7LogMarkers.SESSION}: removeBond (hidden API) result=$ok wasState=$state",
            )
            ok
        } catch (t: Throwable) {
            G7Log.e(
                "${G7LogMarkers.ERROR}: removeBond unavailable: ${t.message}",
                t,
            )
            false
        }
    }

    override fun awaitBondComplete(timeoutMs: Long): Boolean {
        ensureBondReceiverRegistered()
        val latch = bondCompleteLatch ?: CountDownLatch(1).also { bondCompleteLatch = it }

        // Already bonded (including race where BOND_BONDED arrived before this call).
        if (isBonded()) {
            G7Log.i("${G7LogMarkers.SESSION}: Android bond already complete")
            return finishBondWithKeksCccdRestore()
        }

        val state = try {
            device?.bondState
        } catch (_: Throwable) {
            null
        }
        if (state == BluetoothDevice.BOND_BONDING || requestKeksTeardown) {
            tearDownKeksCccdsBlocking()
        }

        val deadline = SystemClock.elapsedRealtime() + timeoutMs.coerceAtLeast(1L)
        var bonded = false
        try {
            while (SystemClock.elapsedRealtime() < deadline) {
                if (!isConnected()) {
                    G7Log.e(
                        "${G7LogMarkers.ERROR}: GATT disconnected during bond wait",
                    )
                    return false
                }
                if (requestKeksTeardown) {
                    tearDownKeksCccdsBlocking()
                }
                if (isBonded()) {
                    bonded = true
                    break
                }
                try {
                    latch.await(200L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
            if (!bonded) {
                bonded = isBonded()
            }
        } finally {
            bondCompleteLatch = null
        }

        if (bonded && isConnected()) {
            G7Log.i("${G7LogMarkers.SESSION}: Android bond complete — restore KEKS CCCDs")
            return finishBondWithKeksCccdRestore()
        }

        // Timed out: still try restore so the next KEKS step is not deaf.
        if (isConnected() && keksCccdTornDown) {
            restoreKeksSubscriptionsAfterBond()
        }
        G7Log.e(
            "${G7LogMarkers.ERROR}: bond wait timed out / not bonded after ${timeoutMs}ms",
        )
        return false
    }

    /** Bond OK only if KEKS CCCDs are usable again after optional Juggluco teardown. */
    private fun finishBondWithKeksCccdRestore(): Boolean {
        if (!keksCccdTornDown) return true
        val restored = restoreKeksSubscriptionsAfterBond()
        if (!restored) {
            G7Log.e(
                "${G7LogMarkers.ERROR}: bond OK but KEKS CCCD restore failed",
            )
        }
        return restored
    }

    private fun beginPostConnect(g: BluetoothGatt) {
        if (profile.requestMtu && profile.requestMtuOnConnect) {
            val mtu = profile.preferredMtu.coerceIn(23, 517)
            if (!g.requestMtu(mtu)) {
                g.discoverServices()
            }
        } else {
            // Juggluco Dex/ONE+ never requests MTU (stays at 23). Discover straight away.
            g.discoverServices()
        }
    }

    private fun scheduleDiscoverWhenBondReady(g: BluetoothGatt) {
        val deadline = SystemClock.elapsedRealtime() + BOND_BONDING_WAIT_MS
        fun tick() {
            if (!isCurrentGatt(g) || !connected) return
            val state = try {
                g.device?.bondState
            } catch (_: Throwable) {
                null
            }
            if (state == null || state != BluetoothDevice.BOND_BONDING) {
                beginPostConnect(g)
                return
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                readyLatch.fail("bond stuck in BOND_BONDING")
                return
            }
            mainHandler.postDelayed({ tick() }, 100L)
        }
        mainHandler.post { tick() }
    }

    private fun createBondLe(device: BluetoothDevice): Boolean {
        return try {
            val intType = Int::class.javaPrimitiveType ?: Integer.TYPE
            val method = device.javaClass.getMethod("createBond", intType)
            val ok = method.invoke(device, BluetoothDevice.TRANSPORT_LE) as Boolean
            if (!ok) {
                G7Log.w(
                    "${G7LogMarkers.SESSION}: createBond(TRANSPORT_LE) returned false — fallback",
                )
                device.createBond()
            } else {
                true
            }
        } catch (t: Throwable) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: createBond(TRANSPORT_LE) unavailable: ${t.message}",
            )
            device.createBond()
        }
    }

    private fun ensureBondReceiverRegistered() {
        if (bondReceiverRegistered) return
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(bondReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(bondReceiver, filter)
            }
            bondReceiverRegistered = true
            G7Log.d("${G7LogMarkers.SESSION}: bond receiver registered")
        } catch (t: Throwable) {
            G7Log.e("${G7LogMarkers.ERROR}: bond receiver ${t.message}", t)
        }
    }

    private fun unregisterBondReceiver() {
        if (!bondReceiverRegistered) return
        try {
            appContext.unregisterReceiver(bondReceiver)
        } catch (_: Throwable) {
        }
        bondReceiverRegistered = false
        bondCompleteLatch = null
    }

    private fun readBondIntentDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    /**
     * Juggluco `bonded()` BOND_BONDING: drop Auth/Extra subscriptions on **bleExecutor**
     * under [gattOpLock] (never from the BroadcastReceiver — avoids pendingOpLatch races).
     */
    private fun tearDownKeksCccdsBlocking() {
        requestKeksTeardown = false
        if (keksCccdTornDown) return
        val g = gatt ?: return
        try {
            authChar?.let { runBlockingDescriptorDisable(g, it) }
            extraChar?.let { runBlockingDescriptorDisable(g, it) }
            keksCccdTornDown = true
            G7Log.i("${G7LogMarkers.SESSION}: KEKS CCCDs torn down for bonding")
        } catch (t: Throwable) {
            G7Log.e(
                "${G7LogMarkers.ERROR}: KEKS CCCD teardown failed: ${t.message}",
                t,
            )
        }
    }

    /**
     * After BOND_BONDED: re-enable Extra notify + Auth indication so libkeks can finish
     * AuthStatus → GET_DATA (we do not jump to Control here — that is [G7EgvSession]).
     * @return false if enable writes failed (caller must not treat bond as auth-ready)
     */
    private fun restoreKeksSubscriptionsAfterBond(): Boolean {
        val g = gatt ?: return false
        if (!connected) {
            keksCccdTornDown = false
            return false
        }
        return try {
            val extra = extraChar
            if (extra != null) {
                runBlockingDescriptorWrite(g, extra, indicate = false)
            }
            val auth = authChar
            if (auth != null) {
                val indicate = auth.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
                runBlockingDescriptorWrite(g, auth, indicate = indicate)
            }
            keksQueue.clear()
            keksCccdTornDown = false
            G7Log.i(
                "${G7LogMarkers.SESSION}: KEKS CCCDs restored after bond",
            )
            true
        } catch (t: Throwable) {
            G7Log.e(
                "${G7LogMarkers.ERROR}: restore KEKS CCCDs after bond: ${t.message}",
                t,
            )
            // Best-effort rediscover if subscriptions are dead (Juggluco rediscovers when needed).
            try {
                g.discoverServices()
            } catch (_: Throwable) {
            }
            false
        }
    }

    private fun runBlockingDescriptorDisable(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
    ) {
        synchronized(gattOpLock) {
            pendingOpLatch.reset()
            pendingOpStatus.set(BluetoothGatt.GATT_SUCCESS)
            g.setCharacteristicNotification(characteristic, false)
            val cccd = characteristic.getDescriptor(G7GattUuids.CharacteristicUpdateNotification)
                ?: return
            val disable = BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            val submitted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val status = g.writeDescriptor(cccd, disable)
                if (status != BluetoothStatusCodes.SUCCESS && status != BluetoothGatt.GATT_SUCCESS) {
                    error("G7_GATT: disableDescriptor status=$status")
                }
                true
            } else {
                @Suppress("DEPRECATION")
                cccd.value = disable
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
            if (!submitted) {
                error("G7_GATT: disableDescriptor failed")
            }
            if (!pendingOpLatch.await(GATT_OP_TIMEOUT_MS)) {
                error("G7_GATT: disableDescriptor timeout")
            }
            val err = pendingOpLatch.error
            if (err != null) error("G7_GATT: $err")
            val status = pendingOpStatus.get()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                error("G7_GATT: disable descriptor status=$status")
            }
        }
    }

    override fun awaitKeksNotify(timeoutMs: Long): G7KeksNotify? {
        val v = keksQueue.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: return null
        if (v === KEKS_DISCONNECT_SENTINEL) return null
        return G7KeksNotify(v.source, v.payload)
    }

    override fun awaitNotify(timeoutMs: Long): ByteArray? = awaitKeksNotify(timeoutMs)?.payload

    override fun awaitControlNotify(timeoutMs: Long): ByteArray? = pollNotify(controlQueue, timeoutMs)

    override fun awaitBackfillNotify(timeoutMs: Long): ByteArray? = pollNotify(backfillQueue, timeoutMs)

    /**
     * Only the identity [DISCONNECT_SENTINEL] means "stop waiting".
     * Do not treat any empty [ByteArray] as disconnect — that raced with connect().
     */
    private fun pollNotify(queue: LinkedBlockingQueue<ByteArray>, timeoutMs: Long): ByteArray? {
        val v = queue.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: return null
        if (v === DISCONNECT_SENTINEL) return null
        return v
    }

    private fun beginCccdSetup(g: BluetoothGatt) {
        if (!isCurrentGatt(g)) return
        val service = g.getService(G7GattUuids.CgmService)
        if (service == null) {
            readyLatch.fail("CGM service missing")
            return
        }
        authChar = service.getCharacteristic(G7GattUuids.Authentication)
        extraChar = service.getCharacteristic(G7GattUuids.ExtraData)
        controlChar = service.getCharacteristic(G7GattUuids.Control)
        backfillChar = service.getCharacteristic(G7GattUuids.ProbablyBackfill)
        if (authChar == null) {
            readyLatch.fail("Authentication characteristic missing")
            return
        }
        if (extraChar != null) {
            cccdPhase = CccdPhase.EXTRA
            if (!submitEnableCccd(g, extraChar!!, indicate = false)) {
                readyLatch.fail("ExtraData CCCD submit failed")
            }
        } else {
            cccdPhase = CccdPhase.AUTH
            if (!submitAuthCccd(g)) {
                readyLatch.fail("Auth CCCD submit failed")
            }
        }
    }

    private fun maybeRequestMtuAfterReady(g: BluetoothGatt) {
        // Off by default for ONE+ (Juggluco Dex never requests MTU — see OemDeviceProfile.requestMtu).
        if (!profile.requestMtu) return
        if (profile.requestMtuOnConnect) return
        val mtu = profile.preferredMtu.coerceIn(23, 517)
        if (mtu <= 23) return
        pendingPostReadyMtu = true
        if (!g.requestMtu(mtu)) {
            pendingPostReadyMtu = false
        } else {
            G7Log.d(
                "${G7LogMarkers.SESSION}: post-ready requestMtu=$mtu",
            )
        }
    }

    private fun awaitPostCloseSettle() {
        val settle = profile.postCloseSettleMs.coerceAtLeast(0L)
        if (settle <= 0L || lastCloseElapsedMs <= 0L) return
        val elapsed = SystemClock.elapsedRealtime() - lastCloseElapsedMs
        val remaining = settle - elapsed
        if (remaining > 0L) {
            G7Log.d(
                "${G7LogMarkers.SESSION}: post-close settle ${remaining}ms (floor=${settle}ms)",
            )
            sleepQuiet(remaining)
        }
    }

    private fun refreshGatt(g: BluetoothGatt?) {
        if (!profile.useGattRefresh || g == null) return
        try {
            val method = BluetoothGatt::class.java.getMethod("refresh")
            val ok = method.invoke(g) as? Boolean ?: false
            G7Log.d("${G7LogMarkers.SESSION}: gatt.refresh()=$ok")
        } catch (t: Throwable) {
            G7Log.d("${G7LogMarkers.SESSION}: gatt.refresh unavailable: ${t.message}")
        }
    }

    private fun submitAuthCccd(g: BluetoothGatt): Boolean {
        val auth = authChar ?: return false
        // Ob1 KEKS path: setupIndication(Authentication); fall back to notify if needed.
        val indicate = auth.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
        return submitEnableCccd(g, auth, indicate = indicate)
    }

    /**
     * Non-blocking CCCD submit for the discover-time state machine (binder thread).
     */
    private fun submitEnableCccd(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        indicate: Boolean,
    ): Boolean {
        g.setCharacteristicNotification(characteristic, true)
        val cccd = characteristic.getDescriptor(G7GattUuids.CharacteristicUpdateNotification)
            ?: return false
        val enable = if (indicate) {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val status = g.writeDescriptor(cccd, enable)
            status == BluetoothStatusCodes.SUCCESS || status == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            cccd.value = enable
            @Suppress("DEPRECATION")
            g.writeDescriptor(cccd)
        }
    }

    private fun runBlockingDescriptorWrite(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        indicate: Boolean,
    ) {
        synchronized(gattOpLock) {
            pendingOpLatch.reset()
            pendingOpStatus.set(BluetoothGatt.GATT_SUCCESS)
            g.setCharacteristicNotification(characteristic, true)
            val cccd = characteristic.getDescriptor(G7GattUuids.CharacteristicUpdateNotification)
                ?: error("G7_GATT: CCCD missing")
            val enable = if (indicate) {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            val submitted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val status = g.writeDescriptor(cccd, enable)
                if (status != BluetoothStatusCodes.SUCCESS && status != BluetoothGatt.GATT_SUCCESS) {
                    error("G7_GATT: writeDescriptor status=$status")
                }
                true
            } else {
                @Suppress("DEPRECATION")
                cccd.value = enable
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
            if (!submitted) {
                error("G7_GATT: writeDescriptor failed")
            }
            if (!pendingOpLatch.await(GATT_OP_TIMEOUT_MS)) {
                error("G7_GATT: writeDescriptor timeout")
            }
            val err = pendingOpLatch.error
            if (err != null) error("G7_GATT: $err")
            val status = pendingOpStatus.get()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                error("G7_GATT: descriptor status=$status")
            }
        }
    }

    private fun writeChar(
        characteristic: BluetoothGattCharacteristic?,
        payload: ByteArray?,
        label: String,
        writeType: Int?,
    ) {
        if (payload == null || payload.isEmpty()) return
        val g = gatt ?: error("G7_GATT: not connected ($label)")
        val c = characteristic ?: error("G7_GATT: missing $label characteristic")
        val resolvedType = writeType ?: if (
            c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        ) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        synchronized(gattOpLock) {
            pendingOpLatch.reset()
            pendingOpStatus.set(BluetoothGatt.GATT_SUCCESS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val status = g.writeCharacteristic(c, payload, resolvedType)
                if (status != BluetoothStatusCodes.SUCCESS && status != BluetoothGatt.GATT_SUCCESS) {
                    // 201 = ERROR_GATT_WRITE_REQUEST_BUSY — surface clearly for logcat.
                    error("G7_GATT: write $label status=$status")
                }
            } else {
                @Suppress("DEPRECATION")
                c.value = payload
                @Suppress("DEPRECATION")
                c.writeType = resolvedType
                @Suppress("DEPRECATION")
                if (!g.writeCharacteristic(c)) {
                    error("G7_GATT: write $label failed")
                }
            }
            if (!pendingOpLatch.await(GATT_OP_TIMEOUT_MS)) {
                error("G7_GATT: write $label timeout")
            }
            val err = pendingOpLatch.error
            if (err != null) error("G7_GATT: write $label $err")
            val cbStatus = pendingOpStatus.get()
            if (cbStatus != BluetoothGatt.GATT_SUCCESS) {
                error("G7_GATT: write $label callback status=$cbStatus")
            }
            G7Log.d("${G7LogMarkers.SESSION}: wrote $label ${payload.size}b")
        }
    }

    private fun completePendingOp(status: Int) {
        pendingOpStatus.set(status)
        if (status != BluetoothGatt.GATT_SUCCESS) {
            pendingOpLatch.fail("status=$status")
        } else {
            pendingOpLatch.complete()
        }
    }

    /** Ignore binder callbacks from a GATT instance we already closed/replaced. */
    private fun isCurrentGatt(g: BluetoothGatt): Boolean = g === gatt

    private fun disconnectInternal(poisonQueues: Boolean) {
        connected = false
        cccdPhase = CccdPhase.NONE
        pendingPostReadyMtu = false
        keksCccdTornDown = false
        requestKeksTeardown = false
        bondCompleteLatch?.countDown()
        unregisterBondReceiver()
        mainHandler.removeCallbacksAndMessages(null)
        completePendingOp(BluetoothGatt.GATT_FAILURE)
        if (poisonQueues) {
            poisonNotifyQueues()
        }
        // Detach before close so async DISCONNECTED on the old instance cannot fail the
        // next connect()'s readyLatch (classic Android BLE race → G7_GATT: disconnected).
        val closing = gatt
        gatt = null
        device = null
        authChar = null
        extraChar = null
        controlChar = null
        backfillChar = null
        refreshGatt(closing)
        try {
            closing?.disconnect()
        } catch (_: Throwable) {
        }
        try {
            closing?.close()
        } catch (_: Throwable) {
        }
        if (closing != null) {
            lastCloseElapsedMs = SystemClock.elapsedRealtime()
        }
    }

    private fun poisonNotifyQueues() {
        keksQueue.offer(KEKS_DISCONNECT_SENTINEL)
        controlQueue.offer(DISCONNECT_SENTINEL)
        backfillQueue.offer(DISCONNECT_SENTINEL)
    }

    private fun sleepQuiet(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private class AtomicReferenceLatch {
        @Volatile var error: String? = null
            private set
        private var latch = CountDownLatch(1)

        fun reset() {
            error = null
            latch = CountDownLatch(1)
        }

        fun complete() {
            error = null
            latch.countDown()
        }

        fun fail(reason: String) {
            error = reason
            latch.countDown()
        }

        fun await(timeoutMs: Long): Boolean = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    /** Internal KEKS queue frame; [KEKS_DISCONNECT_SENTINEL] is identity-checked. */
    private class TaggedKeksNotify(
        val source: G7KeksNotifySource,
        val payload: ByteArray,
    )

    companion object {
        private const val GATT_OP_TIMEOUT_MS = 10_000L

        /** Discovery and notification setup took 1.8 s on a Galaxy Watch 5. See [holdAwakeAfterAutoConnect]. */
        private const val LINK_UP_WAKE_LOCK_MS = 6_000L
        private const val EXTRA_DATA_CHUNK = 20
        private const val EXTRA_DATA_CHUNK_GAP_MS = 40L
        private const val BOND_BONDING_WAIT_MS = 45_000L
        /** Ob1 sleeps ~500ms after ExtraData chunks before Auth write. */
        private const val EXTRA_DATA_AFTER_MS = 500L

        /** Identity sentinel for Control/Backfill await* unblock on disconnect. */
        private val DISCONNECT_SENTINEL = ByteArray(0)

        /** Identity sentinel for KEKS await* unblock on disconnect. */
        private val KEKS_DISCONNECT_SENTINEL = TaggedKeksNotify(
            G7KeksNotifySource.AUTHENTICATION,
            ByteArray(0),
        )
    }
}
