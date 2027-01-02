package app.aaps.pump.tandem.common.comm.link

import android.content.Context
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.ui.extensions.runOnUiThread
import app.aaps.pump.tandem.common.util.PumpX2L
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import com.jwoglom.pumpx2.pump.PumpState
import com.jwoglom.pumpx2.pump.TandemError
import com.jwoglom.pumpx2.pump.bluetooth.TandemBluetoothHandler
import com.jwoglom.pumpx2.pump.bluetooth.TandemConfig
import com.jwoglom.pumpx2.pump.bluetooth.TandemPump
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.authentication.AbstractCentralChallengeResponse
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import com.welie.blessed.BluetoothPeripheral
import com.welie.blessed.ConnectionState
import com.welie.blessed.HciStatus
import dev.zacsweers.metro.Inject

/**
 * The real link: pumpX2 over Bluetooth (blessed). pumpX2 does the scan, the bond, the JPAKE authentication, the packets
 * and the signing of control requests. This class only passes its calls on to the [listener].
 */
class PumpX2TandemLink(
    context: Context,
    config: TandemConfig,
    private val listener: TandemLinkListener,
    private val pumpUtil: TandemPumpUtil,
    private val aapsLogger: AAPSLogger,
    private val timberTree: PumpX2L
) : TandemPump(context, config), TandemLink {

    private lateinit var peripheral: BluetoothPeripheral

    @Volatile private var bluetoothHandler: TandemBluetoothHandler? = null

    override fun start() {
        val handler = bluetoothHandler ?: createBluetoothHandler()
        handler.startScan()
    }

    private fun createBluetoothHandler(): TandemBluetoothHandler {
        aapsLogger.info(TAG, "createBluetoothHandler for Communication")

        runOnUiThread {
            bluetoothHandler = TandemBluetoothHandler.getInstance(context, this, timberTree)
        }

        while (bluetoothHandler == null) {
            aapsLogger.debug(TAG, "Waiting for bluetoothHandler on ui thread")
            pumpUtil.sleep(500)
        }

        return bluetoothHandler!!
    }

    override fun awaitReady(): Boolean {
        var times = 0
        while (!::peripheral.isInitialized && times < 10) {
            aapsLogger.warn(LTag.PUMPCOMM, "Waiting for peripheral before sending a command")
            pumpUtil.sleep(1000)
            times++
        }

        if (!::peripheral.isInitialized) {
            aapsLogger.warn(LTag.PUMPCOMM, "No peripheral: command is not sent")
            return false
        }
        return true
    }

    override fun isLinkUp(): Boolean =
        ::peripheral.isInitialized && peripheral.state == ConnectionState.CONNECTED

    override fun send(request: Message) {
        sendCommand(peripheral, request)
    }

    override fun close() {
        // Tears the handler down for good and clears the pumpX2 singleton, so the next link builds a fresh one.
        pumpUtil.forceResetBluetoothHandler(bluetoothHandler)
        bluetoothHandler = null
    }

    override fun onInitialPumpConnection(peripheral: BluetoothPeripheral) {
        aapsLogger.info(TAG, "onInitialPumpConnection: $peripheral")
        this.peripheral = peripheral
        listener.onInitialConnection()
        super.onInitialPumpConnection(peripheral)
    }

    override fun onPumpConnected(peripheral: BluetoothPeripheral?) {
        aapsLogger.info(TAG, "onPumpConnected: $peripheral")
        listener.onConnected()
        // pumpX2 sends ApiVersionRequest, PumpVersionRequest and TimeSinceResetRequest here.
        super.onPumpConnected(peripheral)
    }

    override fun onReceiveMessage(peripheral: BluetoothPeripheral, message: Message) {
        listener.onMessage(message)
    }

    override fun onReceiveQualifyingEvent(peripheral: BluetoothPeripheral, events: Set<QualifyingEvent>) {
        listener.onQualifyingEvents(events)
    }

    override fun onWaitingForPairingCode(peripheral: BluetoothPeripheral?, centralChallenge: AbstractCentralChallengeResponse?) {
        aapsLogger.info(TAG, "onWaitingForPairingCode")

        val pairingCodePS = PumpState.getPairingCode(context)
        if (pairingCodePS != null) {
            aapsLogger.info(TAG, "Taking PairCode from PumpState.")
            pair(peripheral, centralChallenge, pairingCodePS)
            return
        }

        aapsLogger.info(TAG, "PumpState doesn't have PairCode, reading from local configuration.")
        val pairingCode = listener.storedPairingCode() ?: return
        pair(peripheral, centralChallenge, pairingCode)
    }

    override fun onPumpCriticalError(peripheral: BluetoothPeripheral?, reason: TandemError?) {
        listener.onCriticalError(reason)
        super.onPumpCriticalError(peripheral, reason)
    }

    override fun onPumpDisconnected(peripheral: BluetoothPeripheral?, status: HciStatus?): Boolean {
        val mayReconnect = listener.onDisconnected(status?.toString())
        // pumpX2 connects again by itself (after 250 ms) only when both agree.
        return mayReconnect && super.onPumpDisconnected(peripheral, status)
    }

    companion object {

        private val TAG = LTag.PUMPBTCOMM
    }
}

/** Makes [PumpX2TandemLink]s: the real Bluetooth link to the pump. */
@Inject
class PumpX2TandemLinkFactory(
    private val context: Context,
    private val pumpUtil: TandemPumpUtil,
    private val aapsLogger: AAPSLogger,
    private val timberTree: PumpX2L
) : TandemLinkFactory {

    override fun create(address: String, listener: TandemLinkListener): TandemLink {
        PumpState.enableActionsAffectingInsulinDelivery()

        val config = TandemConfig()
            .withFilterToBluetoothMac(address)
            .withPairingCodeType(TandemPumpUtil.PAIRING_CODE_TYPE)

        return PumpX2TandemLink(
            context = context,
            config = config,
            listener = listener,
            pumpUtil = pumpUtil,
            aapsLogger = aapsLogger,
            timberTree = timberTree
        )
    }
}
