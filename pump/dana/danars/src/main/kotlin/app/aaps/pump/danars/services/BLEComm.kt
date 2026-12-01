package app.aaps.pump.danars.services

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.util.Base64
import androidx.core.app.ActivityCompat
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.ble.BleTransport
import app.aaps.core.interfaces.pump.ble.BleTransportListener
import app.aaps.core.interfaces.pump.ble.PairingState
import app.aaps.core.interfaces.pump.ble.PairingStep
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.extensions.scanForActivity
import app.aaps.core.utils.notifyAll
import app.aaps.core.utils.waitMillis
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.R
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.dana.keys.DanaLongKey
import app.aaps.pump.dana.keys.DanaStringComposedKey
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.comm.DanaRSAlarmCodes
import app.aaps.pump.danars.comm.DanaRSMessageHashTable
import app.aaps.pump.danars.comm.DanaRSPacket
import app.aaps.pump.danars.comm.DanaRSPacketEtcKeepConnection
import app.aaps.pump.danars.encryption.BleEncryption
import app.aaps.pump.danars.encryption.EncryptionType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.ScheduledFuture

@SingleIn(AppScope::class)
@Inject
class BLEComm(
    private val aapsLogger: AAPSLogger,
    private val rh: ResourceHelper,
    private val context: Context,
    private val rxBus: RxBus,
    private val danaRSMessageHashTable: DanaRSMessageHashTable,
    private val danaPump: DanaPump,
    private val danaRSPlugin: DanaRSPlugin,
    private val bleEncryption: BleEncryption,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val configBuilder: ConfigBuilder,
    private val notificationManager: NotificationManager,
    private val bleTransport: BleTransport,
    private val danaAlerts: DanaAlerts
) : BleTransportListener {

    companion object {

        private const val PACKET_START_BYTE = 0xA5.toByte()
        private const val PACKET_END_BYTE = 0x5A.toByte()
        private const val BLE5_PACKET_START_BYTE = 0xAA.toByte()
        private const val BLE5_PACKET_END_BYTE = 0xEE.toByte()

        // How many failed packets in a row before the log says the keys are the likely cause.
        private const val DECRYPT_FAILURE_WARN_THRESHOLD = 5

        // After a pump check answer we do not know, the queue waits this long before it connects again (#5571).
        internal const val UNKNOWN_ANSWER_PAUSE_MS = 30_000L

        // The pairing is cleared only when the unknown answers go on for this long and this many times.
        internal const val UNKNOWN_ANSWER_CLEAR_AFTER_MS = 5 * 60_000L
        internal const val UNKNOWN_ANSWER_CLEAR_AFTER_TRIES = 3
    }

    private var scheduledDisconnection: ScheduledFuture<*>? = null
    private var processedMessage: DanaRSPacket? = null
    private val mSendQueue = ArrayList<ByteArray>()
    private var connectDeviceName: String? = null
    private var connectAddress: String? = null

    private var encryption: EncryptionType = EncryptionType.ENCRYPTION_DEFAULT
        set(newValue) {
            bleEncryption.setEnhancedEncryption(newValue)
            field = newValue
        }

    @Volatile var isConnected = false
    @Volatile private var connecting = false

    /**
     * True while a connection is made, and also during the pause after a pump check answer we do not know. The queue
     * does not connect while this is true, so the pause keeps it from connecting again too early.
     */
    val isConnecting: Boolean
        get() = connecting || dateUtil.now() < reconnectNotBefore

    // See onUnknownPumpCheckAnswer
    @Volatile private var reconnectNotBefore = 0L
    private var firstUnknownAnswerAt = 0L
    private var unknownAnswerCount = 0

    /** Timeout for waiting for pump reply in [sendMessage]. Default 5 s; tests may lower this. */
    var messageTimeoutMs: Long = 5000L
    private var encryptedDataRead = false
    private var encryptedCommandSent = false
    private var pumpCheckSent = false  // Guard against duplicate ENCRYPTION__PUMP_CHECK
    private var pumpCheckOk = false  // The pump answered the pump check with OK on this connection, see onUnknownPumpCheckAnswer

    init {
        bleTransport.setListener(this)
    }

    @Synchronized
    fun connect(from: String, address: String?): Boolean {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            rxBus.send(EventShowSnackbar(context.getString(app.aaps.core.ui.R.string.need_connect_permission), EventShowSnackbar.Type.Error))
            aapsLogger.error(LTag.PUMPBTCOMM, "missing permission: $from")
            return false
        }
        aapsLogger.debug(LTag.PUMPBTCOMM, "Initializing BLEComm.")

        if (address == null) {
            aapsLogger.error(LTag.PUMPBTCOMM, "unspecified address.")
            return false
        }

        val deviceName = bleTransport.adapter.getDeviceName(address)
        if (deviceName == null) {
            aapsLogger.error(LTag.PUMPBTCOMM, "Device not found.  Unable to connect from: $from")
            return false
        }

        if (!bleTransport.adapter.isDeviceBonded(address)) {
            bleTransport.adapter.createBond(address)
            aapsLogger.debug(LTag.PUMPBTCOMM, "Bond requested, will retry after bonding completes from: $from")
            return false
        }

        isConnected = false
        encryption = EncryptionType.ENCRYPTION_DEFAULT
        encryptedDataRead = false
        encryptedCommandSent = false
        pumpCheckSent = false  // Reset the guard flag for new connection
        pumpCheckOk = false
        notificationsEnabled = false  // Same lifetime: a new connection registers notifications again
        // The queue does not call connect during the pause. A call now comes from the user (the pair wizard), who
        // wants the connection at once.
        reconnectNotBefore = 0L
        connecting = true
        bufferLength = 0
        bleTransport.updatePairingState(PairingState(step = PairingStep.CONNECTING))
        aapsLogger.debug(LTag.PUMPBTCOMM, "Trying to create a new connection from: $from")
        connectDeviceName = deviceName
        connectAddress = address

        if (!bleTransport.gatt.connect(address)) {
            aapsLogger.error(LTag.PUMPBTCOMM, "connectGatt failed from: $from")
            connecting = false
            return false
        }
        // Register for notifications early (before connection completes) to avoid
        // race condition where fast/cached connections complete before notification
        // registration in onServicesDiscovered path.
        bleTransport.gatt.enableNotifications()
        return true
    }

    @Synchronized
    fun stopConnecting() {
        connecting = false
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun disconnect(from: String) {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            aapsLogger.error(LTag.PUMPBTCOMM, "missing permission: $from")
            return
        }
        aapsLogger.debug(LTag.PUMPBTCOMM, "disconnect from: $from")

        if (!encryptedDataRead && encryptedCommandSent && encryption == EncryptionType.ENCRYPTION_BLE5) {
            // there was no response from pump after started encryption
            // assume pairing keys are invalid
            val lastClearRequest = preferences.get(DanaLongKey.LastClearKeyRequest)
            if (lastClearRequest != 0L && dateUtil.isOlderThan(lastClearRequest, 5)) {
                rxBus.send(EventShowSnackbar(rh.gs(R.string.invalidpairing), EventShowSnackbar.Type.Error))
                danaRSPlugin.changePump()
                connectAddress?.let { bleTransport.adapter.removeBond(it) }
            } else if (lastClearRequest == 0L) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Clearing pairing keys postponed")
                preferences.put(DanaLongKey.LastClearKeyRequest, dateUtil.now())
            }
        }
        if (!encryptedDataRead && encryptedCommandSent && encryption == EncryptionType.ENCRYPTION_RSv3) {
            // there was no response from pump after started encryption
            // assume pairing keys are invalid
            val lastClearRequest = preferences.get(DanaLongKey.LastClearKeyRequest)
            if (lastClearRequest != 0L && dateUtil.isOlderThan(lastClearRequest, 5)) {
                /*
                aapsLogger.error(LTag.PUMPBTCOMM, "Clearing pairing keys !!!")
                preferences.remove(DanaStringComposedKey.V3RandomParingKey, danaRSPlugin.mDeviceName)
                preferences.remove(DanaStringComposedKey.V3ParingKey, danaRSPlugin.mDeviceName)
                preferences.remove(DanaStringComposedKey.V3RandomSyncKey, danaRSPlugin.mDeviceName)
                ToastUtils.errorToast(context, R.string.invalidpairing)
                danaRSPlugin.changePump()
                */
                // Behavior change - Try to restart app
                context.scanForActivity()?.finish()
                configBuilder.exitApp("Dana BLE encryption failed", Sources.Maintenance, true)
            } else if (lastClearRequest == 0L) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Clearing pairing keys postponed")
                preferences.put(DanaLongKey.LastClearKeyRequest, dateUtil.now())
            }
        }
        // cancel previous scheduled disconnection to prevent closing upcoming connection
        scheduledDisconnection?.cancel(false)
        scheduledDisconnection = null

        synchronized(mSendQueue) { mSendQueue.clear() }
        bleTransport.gatt.disconnect()
        isConnected = false
        encryptedDataRead = false
        encryptedCommandSent = false
        pumpCheckSent = false  // Reset for next connection attempt
        pumpCheckOk = false
        notificationsEnabled = false
    }

    @SuppressLint("MissingPermission")
    @Synchronized fun close() {
        aapsLogger.debug(LTag.PUMPBTCOMM, "BluetoothAdapter close")
        bleTransport.gatt.close()
    }

    // BleTransportListener callbacks

    override fun onConnectionStateChanged(connected: Boolean) {
        onConnectionStateChangeSynchronized(connected)
    }

    override fun onServicesDiscovered(success: Boolean) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "onServicesDiscovered")
        if (success) {
            findCharacteristic()
        }
    }

    override fun onCharacteristicChanged(data: ByteArray) {
        readDataParsing(data)
    }

    override fun onCharacteristicWritten() {
        Thread {
            synchronized(mSendQueue) {
                // after message sent, check if there is the rest of the message waiting and send it
                if (mSendQueue.isNotEmpty()) {
                    val bytes = mSendQueue[0]
                    mSendQueue.removeAt(0)
                    bleTransport.gatt.writeCharacteristic(bytes)
                }
            }
        }.start()
    }

    /**
     * Notification registration completed for the current connection.
     *
     * [connect] enables notifications eagerly and [findCharacteristic] enables them again once services are
     * discovered, so one connection legitimately produces two [onDescriptorWritten] callbacks. Only the first may
     * drive the handshake: the second used to republish [PairingStep.HANDSHAKE_IN_PROGRESS], which downgrades the
     * pair wizard from a user-input step back to the progress spinner — and, unlike [PairingStep.CONNECTING],
     * restarts no timeout, so a first-time RSv3 pairing hung on the spinner instead of showing the PIN entry.
     * On real hardware the second callback is usually masked by timing; the emulated transport is synchronous and
     * hits it every time.
     */
    private var notificationsEnabled = false

    override fun onDescriptorWritten() {
        if (isConnected) return // Already connected, ignore duplicate notification enable
        if (notificationsEnabled) return // Second registration for this same connection — see the field's doc
        notificationsEnabled = true
        bleTransport.updatePairingState(PairingState(step = PairingStep.HANDSHAKE_IN_PROGRESS))
        sendConnect()
        // 1st message sent to pump after connect
    }

    @Synchronized
    private fun onConnectionStateChangeSynchronized(connected: Boolean) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "onConnectionStateChange")
        if (connected) {
            bleTransport.gatt.discoverServices()
        } else {
            close()
            isConnected = false
            connecting = false
            encryption = EncryptionType.ENCRYPTION_DEFAULT
            encryptedDataRead = false
            encryptedCommandSent = false
            pumpCheckSent = false  // Reset for next connection attempt
            pumpCheckOk = false
            notificationsEnabled = false
            rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED))
            bleTransport.updatePairingState(PairingState(step = PairingStep.IDLE))
            aapsLogger.debug(LTag.PUMPBTCOMM, "Device was disconnected")
        }
    }

    private fun findCharacteristic() {
        if (bleTransport.gatt.findCharacteristics()) {
            bleTransport.gatt.enableNotifications()
        }
    }

    private val readBuffer = ByteArray(1024)
    @Volatile private var bufferLength = 0

    // How many packets in a row failed the integrity check in getDecryptedPacket. A single failure is
    // normal on a radio link; a long run means the keys no longer match the pump (it was re-paired),
    // and the log has to tell those two apart.
    private var consecutiveDecryptFailures = 0

    private fun addToReadBuffer(buffer: ByteArray) {
        //log.debug("addToReadBuffer " + DanaRS_Packet.toHexString(buffer));
        if (buffer.isEmpty()) return

        synchronized(readBuffer) {
            // Overflow guard: a desynced stream that never yields a valid packet start would keep
            // accumulating past the fixed readBuffer capacity and crash on the arraycopy below with
            // ArrayIndexOutOfBoundsException. Drop the un-parsable backlog and keep only the newest
            // chunk (a single BLE notification, ≤20 B, which may hold a fresh packet start).
            if (bufferLength + buffer.size > readBuffer.size) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Read buffer overflow ($bufferLength + ${buffer.size} > ${readBuffer.size}); dropping unparsable backlog")
                bufferLength = 0
            }
            // Append incoming data to input buffer
            System.arraycopy(buffer, 0, readBuffer, bufferLength, buffer.size)
            bufferLength += buffer.size
        }
    }

    private fun readDataParsing(receivedData: ByteArray) {
        //aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< readDataParsing " + DanaRS_Packet.toHexString(receivedData))
        var isProcessing: Boolean
        isProcessing = true

        // decrypt 2nd level after successful connection
        val incomingBuffer =
            if (isConnected && (encryption == EncryptionType.ENCRYPTION_RSv3 || encryption == EncryptionType.ENCRYPTION_BLE5))
                bleEncryption.decryptSecondLevelPacket(receivedData).also {
                    encryptedDataRead = true
                    preferences.put(DanaLongKey.LastClearKeyRequest, 0L)
                }
            else receivedData
        addToReadBuffer(incomingBuffer)
        //aapsLogger.debug(LTag.PUMPBTCOMM, "incomingBuffer " + DanaRS_Packet.toHexString(incomingBuffer))

        while (isProcessing) {
            // The packet taken out of readBuffer this round, or null if there was no whole valid one.
            // Filled in under the lock below.
            var extracted: ByteArray? = null
            var length = 0
            synchronized(readBuffer) {
                // Find packet start [A5 A5] or [AA AA]
                if (bufferLength >= 6) {
                    for (idxStartByte in 0 until bufferLength - 2) {
                        if (readBuffer[idxStartByte] == PACKET_START_BYTE && readBuffer[idxStartByte + 1] == PACKET_START_BYTE ||
                            readBuffer[idxStartByte] == BLE5_PACKET_START_BYTE && readBuffer[idxStartByte + 1] == BLE5_PACKET_START_BYTE
                        ) {
                            if (idxStartByte > 0) {
                                // if buffer doesn't start with signature remove the leading trash
                                aapsLogger.debug(LTag.PUMPBTCOMM, "Shifting the input buffer by $idxStartByte bytes")
                                System.arraycopy(readBuffer, idxStartByte, readBuffer, 0, bufferLength - idxStartByte)
                                bufferLength -= idxStartByte
                                if (bufferLength < 0) bufferLength = 0
                            }
                            // A5 A5 LEN TYPE CODE PARAMS CHECKSUM1 CHECKSUM2 5A 5A    or
                            // AA AA LEN TYPE CODE PARAMS CHECKSUM1 CHECKSUM2 EE EE
                            //           ^---- LEN -----^
                            // total packet length 2 + 1 + readBuffer[2] + 2 + 2
                            // Unsigned: a Dana-i2 bulk history packet is up to 202 bytes long (20 records)
                            length = readBuffer[2].toInt() and 0xFF
                            // test if there is enough data loaded
                            if (length + 7 > bufferLength)
                                return
                            // Verify packed end [5A 5A]
                            if (readBuffer[length + 5] == PACKET_END_BYTE && readBuffer[length + 6] == PACKET_END_BYTE ||
                                readBuffer[length + 5] == BLE5_PACKET_END_BYTE && readBuffer[length + 6] == BLE5_PACKET_END_BYTE
                            ) {
                                // Cut the packet out under the SAME lock that validated it. This used
                                // to run after the lock was released, so addToReadBuffer - on the BLE
                                // callback thread - could zero bufferLength through its overflow guard
                                // in between. The second copy then got a negative length and threw
                                // ArrayIndexOutOfBoundsException "srcPos=10 ... length=-10".
                                val packet = ByteArray(length + 7)
                                System.arraycopy(readBuffer, 0, packet, 0, length + 7)
                                // Cut the message off the front of readBuffer. length + 7 <= bufferLength
                                // is checked above and can no longer change, so this cannot go negative.
                                System.arraycopy(readBuffer, length + 7, readBuffer, 0, bufferLength - (length + 7))
                                bufferLength -= length + 7
                                extracted = packet
                            } else {
                                aapsLogger.error(LTag.PUMPBTCOMM, "Error in input data. Resetting buffer.")
                                bufferLength = 0
                            }
                            break
                        }
                        // NB: no unconditional break here — the loop must keep scanning so that a
                        // packet start preceded by leading trash is found and re-synced (the block
                        // above shifts it to offset 0). A stray break used to exit after index 0,
                        // making that trash-skip/re-sync dead code and wedging comms on any desync.
                    }
                }
            }
            val inputBuffer = extracted
            if (inputBuffer != null) {
                // Decryption and dispatch stay OUTSIDE the lock on purpose: processMessage runs the
                // reply handlers, and holding readBuffer across that would block the BLE callback
                // thread that feeds addToReadBuffer.
                val decrypted = bleEncryption.getDecryptedPacket(inputBuffer)
                decrypted?.let { decryptedBuffer ->
                    if (decryptedBuffer[0] == BleEncryption.DANAR_PACKET__TYPE_ENCRYPTION_RESPONSE.toByte()) {
                        when (decryptedBuffer[1]) {
                            // 1st packet exchange
                            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK.toByte()          ->
                                processConnectResponse(decryptedBuffer)

                            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION.toByte()    ->
                                processEncryptionResponse(decryptedBuffer)

                            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__CHECK_PASSKEY.toByte()       ->
                                processPasskeyCheck(decryptedBuffer)

                            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_REQUEST.toByte()     ->
                                processPairingRequest(decryptedBuffer)

                            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_RETURN.toByte()      ->
                                processPairingRequest2(decryptedBuffer)

                            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__GET_PUMP_CHECK.toByte()      -> {
                                // not easy mode, request time info
                                if (decryptedBuffer[2] == 0x05.toByte()) sendTimeInfo()
                                // easy mode
                                else sendEasyMenuCheck()
                            }

                            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__GET_EASY_MENU_CHECK.toByte() ->
                                processEasyMenuCheck(decryptedBuffer)
                        }

                    } else {
                        // Retrieve message code from received buffer and last message sent
                        processMessage(decryptedBuffer)
                    }
                }
                if (decrypted == null) {
                    // getDecryptedPacket returns null only when the packet fails its own integrity
                    // checks: the length byte disagreeing with the decrypted size, or a bad CRC. That
                    // is exactly what a checksum is for, and it happens on a radio link. This used to
                    // be checkNotNull, so one corrupt packet killed the app - and with it the loop.
                    // Drop the packet instead. The command waiting for a reply times out and retries,
                    // which is what the driver already does for a packet that never arrives.
                    consecutiveDecryptFailures++
                    aapsLogger.error(LTag.PUMPBTCOMM, "Packet failed the integrity check, dropping it (failure #$consecutiveDecryptFailures)")
                    if (consecutiveDecryptFailures == DECRYPT_FAILURE_WARN_THRESHOLD)
                        aapsLogger.warn(
                            LTag.PUMPBTCOMM,
                            "$DECRYPT_FAILURE_WARN_THRESHOLD packets in a row failed to decrypt. The pairing keys probably no longer match the pump."
                        )
                } else {
                    consecutiveDecryptFailures = 0
                }
                if (synchronized(readBuffer) { bufferLength } < 6) {
                    // stop the loop
                    isProcessing = false
                }
            } else {
                // stop the loop
                isProcessing = false
            }
        }
    }

    // 1st packet v1 v3 message sent to pump after connect
    @Synchronized
    private fun sendConnect() {
        // Guard against duplicate ENCRYPTION__PUMP_CHECK packets during rapid reconnection
        if (pumpCheckSent) {
            aapsLogger.warn(LTag.PUMPBTCOMM, "ENCRYPTION__PUMP_CHECK already sent for this connection, ignoring duplicate call")
            return
        }

        val deviceName = connectDeviceName
        if (deviceName == null || deviceName == "") {
            notificationManager.post(NotificationId.DEVICE_NOT_PAIRED, TextRef.AndroidRes(R.string.pairfirst))
            return
        }

        pumpCheckSent = true  // Mark that we've sent the PUMP_CHECK for this connection attempt
        val bytes = bleEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, null, deviceName)
        aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> " + "ENCRYPTION__PUMP_CHECK (0x00)" + " " + DanaRSPacket.toHexString(bytes))
        bleTransport.gatt.writeCharacteristic(bytes)
    }

    // 1st packet response
    private fun processConnectResponse(decryptedBuffer: ByteArray) {
        // AAPS sends one pump check per connection, so a second answer belongs to a check sent just before, on the same
        // radio link (see onUnknownPumpCheckAnswer). The pump already said OK and the handshake goes on: leave it alone.
        if (pumpCheckOk) {
            aapsLogger.warn(LTag.PUMPBTCOMM, "<<<<< ENCRYPTION__PUMP_CHECK second answer (${decryptedBuffer.size} bytes) ignored, the pump already answered OK")
            return
        }
        // Read again on every connection by the easy menu check (0xF4), pumps without easy mode keep false
        danaPump.isEasyModeEnabled = false
        danaPump.isConfigUD = false
        // response OK v1
        if (decryptedBuffer.size == 4 && decryptedBuffer[2] == 'O'.code.toByte() && decryptedBuffer[3] == 'K'.code.toByte()) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + "ENCRYPTION__PUMP_CHECK (OK)" + " " + DanaRSPacket.toHexString(decryptedBuffer))
            unknownAnswerCount = 0
            pumpCheckOk = true
            encryption = EncryptionType.ENCRYPTION_DEFAULT
            danaPump.ignoreUserPassword = false
            // Grab pairing key from preferences if exists
            val pairingKey = preferences.get(DanaStringComposedKey.ParingKey, danaRSPlugin.mDeviceName)
            aapsLogger.debug(LTag.PUMPBTCOMM, if (pairingKey.isNotEmpty()) "Using stored pairing key" else "No stored pairing key")
            if (pairingKey.isNotEmpty()) {
                sendPasskeyCheck(pairingKey)
            } else {
                // Stored pairing key does not exist, request pairing
                sendPairingRequest()
            }
            // response OK v3
        } else if (decryptedBuffer.size == 9 && decryptedBuffer[2] == 'O'.code.toByte() && decryptedBuffer[3] == 'K'.code.toByte()) {
            // v3 2nd layer encryption
            unknownAnswerCount = 0
            pumpCheckOk = true
            encryption = EncryptionType.ENCRYPTION_RSv3
            danaPump.ignoreUserPassword = true
            danaPump.hwModel = decryptedBuffer[5].toInt()
            danaPump.protocol = decryptedBuffer[7].toInt()
            // grab randomSyncKey
            preferences.put(DanaStringComposedKey.V3RandomSyncKey, danaRSPlugin.mDeviceName, value = String.format("%02x", decryptedBuffer[decryptedBuffer.size - 1]))

            if (danaPump.hwModel == 0x05) {
                aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + "ENCRYPTION__PUMP_CHECK V3 (OK)" + " " + secret(decryptedBuffer))
                // Dana RS Pump
                sendV3PairingInformation()
            } else if (danaPump.hwModel == 0x06) {
                aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + "ENCRYPTION__PUMP_CHECK V3 EASY (OK)" + " " + secret(decryptedBuffer))
                // Dana RS Easy
                sendEasyMenuCheck()
            }
            // response OK BLE5
        } else if (decryptedBuffer.size == 14 && decryptedBuffer[2] == 'O'.code.toByte() && decryptedBuffer[3] == 'K'.code.toByte()) {
            // v3 2nd layer encryption
            unknownAnswerCount = 0
            pumpCheckOk = true
            encryption = EncryptionType.ENCRYPTION_BLE5
            danaPump.ignoreUserPassword = true
            danaPump.hwModel = decryptedBuffer[5].toInt()
            danaPump.protocol = decryptedBuffer[7].toInt()
            val pairingKey = DanaRSPacket.asciiStringFromBuff(decryptedBuffer, 8, 6) // used while bonding
            if (decryptedBuffer[8] != 0.toByte()) {
                if (isValidBle5Key(pairingKey)) preferences.put(DanaStringComposedKey.Ble5PairingKey, danaRSPlugin.mDeviceName, value = pairingKey)
                else aapsLogger.error(LTag.PUMPBTCOMM, "The pump sent a pairing key that is not 6 digits, not stored")
            }

            // The key must be 6 digits. BleEncryption.setBle5Key reads it as numbers, and anything else threw inside
            // the Bluetooth callback: the handshake then stopped with no message at all.
            val storedPairingKey = preferences.get(DanaStringComposedKey.Ble5PairingKey, danaRSPlugin.mDeviceName)
            if (!isValidBle5Key(storedPairingKey)) {
                if (storedPairingKey.isNotBlank()) aapsLogger.error(LTag.PUMPBTCOMM, "Stored pairing key is not 6 digits")
                connectAddress?.let { bleTransport.adapter.removeBond(it) }
                disconnect("Non existing pairing key")
                return
            }

            aapsLogger.debug(
                LTag.PUMPBTCOMM,
                "<<<<< ENCRYPTION__PUMP_CHECK BLE5 (OK) model=0x%02X protocol=0x%02X %s".format(danaPump.hwModel, danaPump.protocol, secret(decryptedBuffer))
            )
            when (danaPump.hwModel) {
                // Dana-i BLE5 and Dana-i2 use the same key setup
                0x09, 0x0B -> {
                    bleEncryption.setBle5Key(storedPairingKey.encodeToByteArray())
                    sendBLE5PairingInformation()
                }

                // Pumps with easy mode: first check if easy mode is on, processEasyMenuCheck continues
                0x0A, 0x0C -> {
                    bleEncryption.setBle5Key(storedPairingKey.encodeToByteArray())
                    sendEasyMenuCheck()
                }

                else       -> {
                    // Without this branch an unknown model made the handshake stop without any message
                    val message = rh.gs(R.string.danars_unsupported_model, "0x%02X".format(danaPump.hwModel))
                    aapsLogger.error(LTag.PUMPBTCOMM, message)
                    bleTransport.updatePairingState(PairingState(step = PairingStep.ERROR, errorMessage = message))
                    mSendQueue.clear()
                    rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED, message))
                }
            }
            // response PUMP : error status. Dana-i2 adds 1 byte of error flags.
            // It must not fall into the wrong serial branch below, that would clear the pairing.
        } else if ((decryptedBuffer.size == 6 || decryptedBuffer.size == 7) && decryptedBuffer[2] == 'P'.code.toByte() && decryptedBuffer[3] == 'U'.code.toByte() && decryptedBuffer[4] == 'M'.code.toByte() && decryptedBuffer[5] == 'P'.code.toByte()) {
            val errorFlags = if (decryptedBuffer.size == 7) decryptedBuffer[6].toInt() and 0xFF else null
            val alarms = DanaRSAlarmCodes.ofPumpCheckFlags(errorFlags)
            // The first alarm in the order of the flags names the error on the screens
            val errorText = rh.gs(alarms.first().title)
            aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< ENCRYPTION__PUMP_CHECK (PUMP) $errorText ${DanaRSPacket.toHexString(decryptedBuffer)}")
            bleTransport.updatePairingState(PairingState(step = PairingStep.ERROR, errorMessage = errorText))
            mSendQueue.clear()
            rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED, errorText))
            alarms.forEach { danaAlerts.alarm(it) }
            // response BUSY: error status
        } else if (decryptedBuffer.size == 6 && decryptedBuffer[2] == 'B'.code.toByte() && decryptedBuffer[3] == 'U'.code.toByte() && decryptedBuffer[4] == 'S'.code.toByte() && decryptedBuffer[5] == 'Y'.code.toByte()) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + "ENCRYPTION__PUMP_CHECK (BUSY)" + " " + DanaRSPacket.toHexString(decryptedBuffer))
            bleTransport.updatePairingState(PairingState(step = PairingStep.ERROR, errorMessage = rh.gs(app.aaps.core.ui.R.string.pump_busy)))
            mSendQueue.clear()
            rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED, rh.gs(app.aaps.core.ui.R.string.pump_busy)))
        } else {
            onUnknownPumpCheckAnswer(decryptedBuffer)
        }
    }

    private fun isValidBle5Key(key: String): Boolean = key.length == 6 && key.all { it in '0'..'9' }

    /**
     * The pump answered the pump check with something we do not know, for example the empty `02 00` of #5571.
     *
     * This used to clear the pairing at once. Tests on a real Dana-i2 show that it is not a pairing problem: the pump
     * answers `02 00` to a second pump check that comes while it still handles the first one. That happens when AAPS
     * connects again within a second: Android keeps the radio link up for a moment after a disconnect, so the pump
     * sees both checks on one link. At the first really new link it answers OK. A wrong pump name or an old bond gives
     * no answer at all.
     *
     * When the pump already answered OK on this connection, processConnectResponse ignores the `02 00`, as the
     * handshake goes on. Otherwise the link is closed at once, which also empties the send queue of this class (not the
     * command queue), and the queue waits [UNKNOWN_ANSWER_PAUSE_MS] before it connects again. The pairing is cleared
     * only when the pump keeps answering like this, at least [UNKNOWN_ANSWER_CLEAR_AFTER_TRIES] times over
     * [UNKNOWN_ANSWER_CLEAR_AFTER_MS] with no OK answer between them. The Dana RS was not tested this way, so the
     * clearing stays for that case.
     */
    private fun onUnknownPumpCheckAnswer(decryptedBuffer: ByteArray) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + "ENCRYPTION__PUMP_CHECK (ERROR)" + " " + DanaRSPacket.toHexString(decryptedBuffer))
        val now = dateUtil.now()
        if (unknownAnswerCount == 0) firstUnknownAnswerAt = now
        unknownAnswerCount++
        val clearPairing = unknownAnswerCount >= UNKNOWN_ANSWER_CLEAR_AFTER_TRIES && now - firstUnknownAnswerAt >= UNKNOWN_ANSWER_CLEAR_AFTER_MS
        val errorText = rh.gs(app.aaps.core.ui.R.string.connection_error)
        bleTransport.updatePairingState(PairingState(step = PairingStep.ERROR, errorMessage = errorText))
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED, errorText))
        reconnectNotBefore = now + UNKNOWN_ANSWER_PAUSE_MS
        disconnect("Unknown pump check answer")
        if (clearPairing) {
            aapsLogger.error(LTag.PUMPBTCOMM, "Unknown pump check answer $unknownAnswerCount times in ${(now - firstUnknownAnswerAt) / 1000} s, clearing the pairing")
            unknownAnswerCount = 0
            danaRSPlugin.clearPairing()
            notificationManager.post(NotificationId.WRONG_SERIAL_NUMBER, TextRef.AndroidRes(app.aaps.core.ui.R.string.password_cleared))
        } else {
            aapsLogger.warn(LTag.PUMPBTCOMM, "Unknown pump check answer #$unknownAnswerCount, next connection in ${UNKNOWN_ANSWER_PAUSE_MS / 1000} s")
        }
    }

    // 2nd packet v1 check passkey
    private fun sendPasskeyCheck(pairingKey: String) {
        val encodedPairingKey = DanaRSPacket.hexToBytes(pairingKey)
        val bytes = bleEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__CHECK_PASSKEY, encodedPairingKey, null)
        aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> " + "ENCRYPTION__CHECK_PASSKEY" + " " + secret(bytes))
        bleTransport.gatt.writeCharacteristic(bytes)
    }

    // 2nd packet v1 response
    private fun processPasskeyCheck(decryptedBuffer: ByteArray) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + "ENCRYPTION__CHECK_PASSKEY" + " " + DanaRSPacket.toHexString(decryptedBuffer))
        // Paring is not requested, sending time info
        if (decryptedBuffer[2] == 0x00.toByte()) sendTimeInfo()
        // Pairing on pump is requested
        else sendPairingRequest()
    }

    // 2nd packet v3
    // 0x00 Start encryption, 0x01 Request pairing
    private fun sendV3PairingInformation() {
        val randomPairingKey = preferences.get(DanaStringComposedKey.V3RandomParingKey, danaRSPlugin.mDeviceName)
        val pairingKey = preferences.get(DanaStringComposedKey.V3ParingKey, danaRSPlugin.mDeviceName)
        if (randomPairingKey.isNotEmpty() && pairingKey.isNotEmpty()) {
            val tPairingKey = Base64.decode(pairingKey, Base64.DEFAULT)
            val tRandomPairingKey = Base64.decode(randomPairingKey, Base64.DEFAULT)
            var tRandomSyncKey: Byte = 0
            val randomSyncKey = preferences.get(DanaStringComposedKey.V3RandomSyncKey, danaRSPlugin.mDeviceName)
            if (randomSyncKey.isNotEmpty()) {
                tRandomSyncKey = randomSyncKey.toInt(16).toByte()
            }
            bleEncryption.setPairingKeys(tPairingKey, tRandomPairingKey, tRandomSyncKey)
            sendV3PairingInformation(0)
        } else {
            sendV3PairingInformation(1)
        }
    }

    // 2nd packet BLE5
    private fun sendBLE5PairingInformation() {
        val params = ByteArray(4)
        val bytes: ByteArray = bleEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION, params, null)
        aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> " + "ENCRYPTION__TIME_INFORMATION BLE5" + " " + DanaRSPacket.toHexString(bytes))
        bleTransport.gatt.writeCharacteristic(bytes)
    }

    private fun sendV3PairingInformation(requestNewPairing: Int) {
        val params = byteArrayOf(requestNewPairing.toByte())
        val bytes: ByteArray = bleEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION, params, null)
        aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> " + "ENCRYPTION__TIME_INFORMATION" + " " + DanaRSPacket.toHexString(bytes))
        bleTransport.gatt.writeCharacteristic(bytes)
    }

    // 2nd packet response
    private fun processEncryptionResponse(decryptedBuffer: ByteArray) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + "ENCRYPTION__TIME_INFORMATION " + secret(decryptedBuffer))
        if (encryption == EncryptionType.ENCRYPTION_BLE5) {
            isConnected = true
            connecting = false
            bleTransport.updatePairingState(PairingState(step = PairingStep.CONNECTED))
            aapsLogger.debug(LTag.PUMPBTCOMM, "Connect !!")
        } else if (encryption == EncryptionType.ENCRYPTION_RSv3) {
            // decryptedBuffer[2] : 0x00 OK  0x01 Error, No pairing
            if (decryptedBuffer[2] == 0x00.toByte()) {
                val randomPairingKey = preferences.get(DanaStringComposedKey.V3RandomParingKey, danaRSPlugin.mDeviceName)
                val pairingKey = preferences.get(DanaStringComposedKey.V3ParingKey, danaRSPlugin.mDeviceName)
                if (randomPairingKey.isNotEmpty() && pairingKey.isNotEmpty()) {
                    // expecting successful connect
                    isConnected = true
                    connecting = false
                    bleTransport.updatePairingState(PairingState(step = PairingStep.CONNECTED))
                    aapsLogger.debug(LTag.PUMPBTCOMM, "Connect !!")
                    // Send one message to confirm communication
                } else {
                    bleTransport.updatePairingState(PairingState(step = PairingStep.WAITING_FOR_PIN))
                    aapsLogger.debug(LTag.PUMPBTCOMM, "Request pairing keys !!")
                }
            } else {
                sendV3PairingInformation(1)
            }

        } else {
            val size = decryptedBuffer.size
            var pass: Int = (decryptedBuffer[size - 1].toInt() and 0x000000FF shl 8) + (decryptedBuffer[size - 2].toInt() and 0x000000FF)
            pass = pass xor 3463
            danaPump.rsPassword = String.format("%04X", pass)
            aapsLogger.debug(LTag.PUMPBTCOMM, "Pump user password received")
            if (!danaPump.isRSPasswordOK) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Wrong pump password")
                notificationManager.post(NotificationId.WRONG_PUMP_PASSWORD, TextRef.AndroidRes(R.string.wrongpumppassword))
                bleTransport.updatePairingState(PairingState(step = PairingStep.WAITING_FOR_PASSWORD))
                disconnect("WrongPassword")
            } else {
                notificationManager.dismiss(NotificationId.WRONG_PUMP_PASSWORD)
                rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTED))
                isConnected = true
                connecting = false
                bleTransport.updatePairingState(PairingState(step = PairingStep.CONNECTED))
                aapsLogger.debug(LTag.PUMPBTCOMM, "RS connected and status read")
            }
        }
    }

    // 3rd packet v1 existing pairing
    private fun sendTimeInfo() {
        val bytes = bleEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION, null, null)
        aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> " + "ENCRYPTION__TIME_INFORMATION" + " " + DanaRSPacket.toHexString(bytes))
        bleTransport.gatt.writeCharacteristic(bytes)
    }

    //2nd or 3rd packet v1 pairing doesn't exist
    private fun sendPairingRequest() {
        // On pump pairing request is displayed and is waiting for confirmation
        bleTransport.updatePairingState(PairingState(step = PairingStep.WAITING_FOR_PAIRING_CONFIRM))
        val bytes = bleEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_REQUEST, null, null)
        aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> " + "ENCRYPTION__PASSKEY_REQUEST" + " " + DanaRSPacket.toHexString(bytes))
        bleTransport.gatt.writeCharacteristic(bytes)
    }

    // 3rd packet v3 : only after entering PIN codes
    fun finishV3Pairing() {
        val randomPairingKey = preferences.get(DanaStringComposedKey.V3RandomParingKey, danaRSPlugin.mDeviceName)
        val pairingKey = preferences.get(DanaStringComposedKey.V3ParingKey, danaRSPlugin.mDeviceName)
        if (randomPairingKey.isNotEmpty() && pairingKey.isNotEmpty()) {
            val tPairingKey = Base64.decode(pairingKey, Base64.DEFAULT)
            val tRandomPairingKey = Base64.decode(randomPairingKey, Base64.DEFAULT)
            val tRandomSyncKey: Byte = 0
            bleEncryption.setPairingKeys(tPairingKey, tRandomPairingKey, tRandomSyncKey)
            sendV3PairingInformation(0)
        } else throw java.lang.IllegalStateException("This should not be reached")
    }

    // 2nd or 3rd packet v1 response
    private fun processPairingRequest(decryptedBuffer: ByteArray) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + "ENCRYPTION__PASSKEY_REQUEST " + DanaRSPacket.toHexString(decryptedBuffer))
        if (decryptedBuffer[2] != 0x00.toByte()) {
            disconnect("passkey request failed")
        }
    }

    // 2nd or 3rd packet v1 response
    private fun processPairingRequest2(decryptedBuffer: ByteArray) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + "ENCRYPTION__PASSKEY_RETURN " + secret(decryptedBuffer))
        // Paring is successful, sending time info
        sendTimeInfo()
        val pairingKey = byteArrayOf(decryptedBuffer[2], decryptedBuffer[3])
        // store pairing key to preferences
        preferences.put(DanaStringComposedKey.ParingKey, danaRSPlugin.mDeviceName, value = DanaRSPacket.bytesToHex(pairingKey))
        aapsLogger.debug(LTag.PUMPBTCOMM, "Got pairing key")
    }

    /**
     * Stands in for a handshake packet that holds the pump password or pairing key material. The debug log is
     * what "Send logs" shares for support, and those bytes let anyone near the pump pose as this phone
     * (#5205). The length is still logged, which is what matters when a handshake fails.
     */
    private fun secret(packet: ByteArray): String = "(${packet.size} bytes, not logged: holds pairing data)"

    // 3rd packet Easy menu pump
    private fun sendEasyMenuCheck() {
        val bytes: ByteArray = bleEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__GET_EASY_MENU_CHECK, null, null)
        aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> ENCRYPTION__GET_EASY_MENU_CHECK ${DanaRSPacket.toHexString(bytes)}")
        bleTransport.gatt.writeCharacteristic(bytes)
    }

    // 3rd packet Easy menu response
    private fun processEasyMenuCheck(decryptedBuffer: ByteArray) {
        // Easy menu: 0x00 normal mode, 0x01 easy menu, 0x02 no easy menu. Basal unit: 0x00 U/h, 0x01 U/d
        danaPump.isEasyModeEnabled = decryptedBuffer[2] == 0x01.toByte()
        danaPump.isConfigUD = decryptedBuffer[3] == 0x01.toByte()
        aapsLogger.debug(
            LTag.PUMPBTCOMM,
            "<<<<< ENCRYPTION__GET_EASY_MENU_CHECK easyMode=${danaPump.isEasyModeEnabled} basalUnitUD=${danaPump.isConfigUD} ${DanaRSPacket.toHexString(decryptedBuffer)}"
        )

        // request time information
        when (encryption) {
            EncryptionType.ENCRYPTION_RSv3 -> sendV3PairingInformation()
            EncryptionType.ENCRYPTION_BLE5 -> sendBLE5PairingInformation()
            else                           -> sendTimeInfo()
        }
    }

    // the rest of packets
    // @Synchronized: this is a single-request-in-flight request/response primitive — it sets the shared
    // processedMessage, does a check-then-act on mSendQueue, writes, then blocks for the reply. Without
    // serialization a second caller (e.g. a post-bolus appScope coroutine) could interleave packets and
    // clobber processedMessage mid-exchange. The reply path (processMessage) takes no `this` lock, so
    // holding it across the reply wait is deadlock-safe.
    @Synchronized
    fun sendMessage(message: DanaRSPacket) {
        encryptedCommandSent = true
        processedMessage = message
        val command = byteArrayOf(message.type.toByte(), message.opCode.toByte())
        val params = message.getRequestParams()
        // `connecting`, not isConnecting: during the pause after an unknown pump check answer there is no link
        if (!isConnected && !connecting) {
            aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> IGNORING (NOT CONNECTED) " + message.friendlyName + " " + DanaRSPacket.toHexString(command) + " " + DanaRSPacket.toHexString(params))
            return
        }
        aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> " + message.friendlyName + " " + DanaRSPacket.toHexString(command) + " " + DanaRSPacket.toHexString(params))
        var bytes = bleEncryption.getEncryptedPacket(message.opCode, params, null)
        // aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> " + DanaRS_Packet.toHexString(bytes))
        if (encryption != EncryptionType.ENCRYPTION_DEFAULT)
            bytes = bleEncryption.encryptSecondLevelPacket(bytes)
        // If there is another message not completely sent, add to queue only
        if (mSendQueue.isNotEmpty()) {
            // Split to parts per 20 bytes max
            while (true) {
                if (bytes.size > 20) {
                    val addBytes = ByteArray(20)
                    System.arraycopy(bytes, 0, addBytes, 0, addBytes.size)
                    val reBytes = ByteArray(bytes.size - addBytes.size)
                    System.arraycopy(bytes, addBytes.size, reBytes, 0, reBytes.size)
                    bytes = reBytes
                    synchronized(mSendQueue) { mSendQueue.add(addBytes) }
                } else {
                    synchronized(mSendQueue) { mSendQueue.add(bytes) }
                    break
                }
            }
        } else {
            if (bytes.size > 20) {
                // Cut first 20 bytes
                val sendBytes = ByteArray(20)
                System.arraycopy(bytes, 0, sendBytes, 0, sendBytes.size)
                var reBytes = ByteArray(bytes.size - sendBytes.size)
                System.arraycopy(bytes, sendBytes.size, reBytes, 0, reBytes.size)
                bytes = reBytes
                // The rest split to parts per 20 bytes max, and queued BEFORE the first part is written. The write
                // callback sends the next queued part. A callback that came before the queueing found nothing, the
                // message was never completed and the pump never answered ("Reply not received"). A profile upload of the
                // emulator UI test under load got no answer at all, which fits. A real phone's callback is only slower,
                // not ordered.
                while (true) {
                    if (bytes.size > 20) {
                        val addBytes = ByteArray(20)
                        System.arraycopy(bytes, 0, addBytes, 0, addBytes.size)
                        reBytes = ByteArray(bytes.size - addBytes.size)
                        System.arraycopy(bytes, addBytes.size, reBytes, 0, reBytes.size)
                        bytes = reBytes
                        synchronized(mSendQueue) { mSendQueue.add(addBytes) }
                    } else {
                        synchronized(mSendQueue) { mSendQueue.add(bytes) }
                        break
                    }
                }
                // and send
                bleTransport.gatt.writeCharacteristic(sendBytes)
            } else {
                bleTransport.gatt.writeCharacteristic(bytes)
            }
        }
        // The rest from queue is send from onCharacteristicWrite (after sending 1st part)
        synchronized(message) {
            if (!message.isReceived) {
                aapsLogger.debug(LTag.PUMPBTCOMM, "waiting for reply " + message.friendlyName + " on thread " + Thread.currentThread().name)
                try {
                    message.waitMillis(messageTimeoutMs)
                } catch (e: InterruptedException) {
                    aapsLogger.error(LTag.PUMPBTCOMM, "sendMessage InterruptedException", e)
                }
                aapsLogger.debug(LTag.PUMPBTCOMM, "wait finished " + message.friendlyName + " isReceived=" + message.isReceived + " on thread " + Thread.currentThread().name)
            } else {
                aapsLogger.debug(LTag.PUMPBTCOMM, "already received " + message.friendlyName + " (no wait needed)")
            }
        }

        //SystemClock.sleep(200);
        if (!message.isReceived) {
            aapsLogger.warn(LTag.PUMPBTCOMM, "Reply not received " + message.friendlyName)
            message.handleMessageNotReceived()
            disconnect("Reply not received")
        }
        // verify encryption for v3 & BLE
        if (message is DanaRSPacketEtcKeepConnection && !message.isReceived)
            disconnect("KeepAlive not received")
    }

    // process common packet response
    private fun processMessage(decryptedBuffer: ByteArray) {
        val originalCommand = processedMessage?.command ?: 0xFFFF
        val receivedCommand = DanaRSPacket().getCommand(decryptedBuffer)
        val message: DanaRSPacket? = if (originalCommand == receivedCommand) {
            // it's response to last message
            processedMessage
        } else {
            // it's not response to last message, create new instance
            danaRSMessageHashTable.findMessage(receivedCommand)
        }
        if (message != null) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + message.friendlyName + " " + DanaRSPacket.toHexString(decryptedBuffer))
            // process received data
            message.handleMessage(decryptedBuffer)
            aapsLogger.debug(LTag.PUMPBTCOMM, "handleMessage done " + message.friendlyName + " setting received on thread " + Thread.currentThread().name)
            message.setReceived()
            synchronized(message) {
                aapsLogger.debug(LTag.PUMPBTCOMM, "notifyAll " + message.friendlyName + " processedMessage===message: " + (processedMessage === message))
                // notify to sendMessage
                message.notifyAll()
            }
        } else aapsLogger.error(LTag.PUMPBTCOMM, "Unknown message received " + DanaRSPacket.toHexString(decryptedBuffer))
    }

}
