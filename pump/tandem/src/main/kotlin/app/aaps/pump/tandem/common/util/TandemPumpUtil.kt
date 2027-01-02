package app.aaps.pump.tandem.common.util

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.common.driver.connector.defs.PumpCommandType
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import app.aaps.pump.tandem.common.util.PumpUtil
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.events.EventRefreshPumpData
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.driver.connector.def.TandemCustomCommand
import com.jwoglom.pumpx2.pump.PumpState
import com.jwoglom.pumpx2.pump.bluetooth.TandemBluetoothHandler
import com.jwoglom.pumpx2.pump.messages.models.PairingCodeType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn


@SingleIn(AppScope::class)
@Inject
class TandemPumpUtil(
    aapsLogger: AAPSLogger,
    rxBus: RxBus,
    context: Context,
    resourceHelper: ResourceHelper,
    pumpSync: PumpSync,
    preferences: Preferences,
    var tandemPumpStatus: TandemPumpStatus,

): PumpUtil(aapsLogger, rxBus, context, resourceHelper, preferences) {


    fun getTimeFromPumpAsEpochMillis(pumpTime: Long): Long {
        return Dates.fromJan12008EpochSecondsToDate(pumpTime).toEpochMilli()
    }


    override fun resetDriverStatusToConnected() {
        workWithStatusAndCommand(StatusChange.SetStatus, PumpDriverState.Connected, null)
    }


    fun getIntPreferenceOrDefault(intPreferenceKey: IntPreferenceKey, defaultValue: Int? =null): Int {
        return if (preferences.getIfExists(intPreferenceKey)==null)
            defaultValue ?: intPreferenceKey.defaultValue
        else
            preferences.get(intPreferenceKey)
    }


    /** A pump is paired: its address is stored, and the last step of the pairing has set the status to 100. */
    fun isPumpPaired(): Boolean =
        getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, 0) == PAIR_STATUS_DONE &&
            getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpAddress, "").isNotEmpty()


    fun getStringPreferenceOrDefault(stringPreferenceKey: StringPreferenceKey, defaultValue: String? =null): String {
        return if (preferences.getIfExists(stringPreferenceKey)==null)
            defaultValue ?: stringPreferenceKey.defaultValue
        else
            preferences.get(stringPreferenceKey)
    }


    fun getStringPreferenceOrDefaultOrNull(stringPreferenceKey: StringPreferenceKey, defaultValue: String? =null): String? {
        return if (preferences.getIfExists(stringPreferenceKey)==null)
            defaultValue ?: stringPreferenceKey.defaultValue
        else
            preferences.get(stringPreferenceKey)
    }


    fun getBooleanPreferenceOrDefault(booleanPreferenceKey: BooleanPreferenceKey, defaultValue: Boolean? =null): Boolean {
        return if (preferences.getIfExists(booleanPreferenceKey)==null)
            defaultValue ?: booleanPreferenceKey.defaultValue
        else
            preferences.get(booleanPreferenceKey)
    }


    override fun setPumpCommandExecutionActivity(pumpDriverState: PumpDriverState, pumpCommandType: PumpCommandType?) {
        val commandType: PumpCommandType? = currentCommand
        val customCommandTypeInterface : TandemCustomCommand? = customCommandType as TandemCustomCommand?

        if (commandType == null) {
            currentActivity = resourceHelper.gs(pumpDriverState.resourceId)
        } else {
            if (commandType == PumpCommandType.CustomCommand) {
                currentActivity = customCommandTypeInterface?.getDescription() ?: resourceHelper.gs(commandType.resourceId)
            } else {
                if (commandType == PumpCommandType.GetHistoryWithParameters) {
                    val progress: String = historyProgress.orEmpty()
                    currentActivity = resourceHelper.gs(commandType.resourceId, progress)
                } else {
                    currentActivity = resourceHelper.gs(commandType.resourceId)
                }
            }
        }
    }


    fun refreshPumpStatus(data: List<RefreshData>) {
        rxBus.send(EventRefreshPumpData(data))
    }


    var historyProgress: String? = null
        set(status) {
            field = status
            setPumpCommandExecutionActivity(pumpDriverState = if (status==null) PumpDriverState.Connected
                                            else PumpDriverState.ExecutingCommand, PumpCommandType.GetHistoryWithParameters)
        }

    /**
     * Clear all pairing data to allow re-pairing with a pump
     * This can be called without needing a TandemPairingManager instance
     */
    /**
     * Forcibly tears down the pumpx2 TandemBluetoothHandler singleton: cancels
     * any live peripheral connection, stops the BluetoothCentralManager, and
     * clears the static singleton so the next getInstance() call constructs a
     * fresh handler bound to whichever TandemPump asks for it.
     *
     * Steps 1–3 (Handler neutralization, peripheral cancel, central stop) are
     * still done here because pumpx2's resetInstance() only nulls the static
     * field — it does not tear down the live BLE state.
     */
    fun forceResetBluetoothHandler(handler: TandemBluetoothHandler?) {
        val wasPreventReconnect = preventReconnect
        preventReconnect = true
        aapsLogger.info(LTag.PUMPBTCOMM, "forceResetBluetoothHandler: preventReconnect $wasPreventReconnect -> true (handler=${handler != null})")
        try {
            handler?.let { h ->
                // 1. Neutralize the handler's internal android.os.Handler BEFORE cancelling
                //    the connection. blessed dispatches onDisconnectedPeripheral back to the
                //    main Looper, and its default path posts a 250ms immediateConnectToPeripheral
                //    runnable on this handler. If we only call removeCallbacksAndMessages, the
                //    post-cancellation disconnect callback still races in afterwards and enqueues
                //    NEW reconnect runnables on the live handler, reviving the orphan.
                //
                //    Instead, reflection-swap the final `handler` field with a dead Handler
                //    whose sendMessageAtTime always returns false. Any subsequent postDelayed
                //    from the stale peripheralCallback / centralManagerCallback becomes a no-op.
                try {
                    val handlerField = TandemBluetoothHandler::class.java.getDeclaredField("handler")
                    handlerField.isAccessible = true
                    val androidHandler = handlerField.get(h) as? android.os.Handler
                    androidHandler?.removeCallbacksAndMessages(null)

                    val inert = object : android.os.Handler(android.os.Looper.getMainLooper()) {
                        override fun sendMessageAtTime(msg: android.os.Message, uptimeMillis: Long): Boolean = false
                    }
                    handlerField.set(h, inert)
                    aapsLogger.info(LTag.PUMPBTCOMM, "forceResetBluetoothHandler: neutralized internal Handler")
                } catch (e: Exception) {
                    aapsLogger.error(LTag.PUMPBTCOMM, "Failed to neutralize TandemBluetoothHandler.handler", e)
                }

                // 2. Cancel every live peripheral so blessed drops the actual GATT link.
                //    onDisconnectedPeripheral will fire after this, but its postDelayed
                //    reconnect is now a silent no-op thanks to step 1.
                h.central?.let { central ->
                    for (peripheral in central.connectedPeripherals) {
                        aapsLogger.info(LTag.PUMPBTCOMM, "forceResetBluetoothHandler: cancelling connection to ${peripheral.address}")
                        central.cancelConnection(peripheral)
                    }
                }

                // 3. Close the central itself (stopScan + close).
                try {
                    h.stop()
                } catch (e: IllegalArgumentException) {
                    aapsLogger.error(LTag.PUMPBTCOMM, "Ignoring IllegalArgumentException during handler.stop()", e)
                }
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPBTCOMM, "Error while tearing down TandemBluetoothHandler", e)
        }

        // 4. Clear the static singleton so the next getInstance() constructs a fresh handler
        //    bound to whichever TandemPump asks for it.
        try {
            TandemBluetoothHandler.resetInstance()
            aapsLogger.info(LTag.PUMPBTCOMM, "TandemBluetoothHandler singleton cleared")
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPBTCOMM, "Failed to reset TandemBluetoothHandler singleton", e)
        }
    }


    /**
     * Removes the Android-level BT bond for the given pump address. Uses reflection to
     * reach BluetoothDevice.removeBond() which is @hide but publicly reachable on all
     * Android versions. Call this BEFORE clearing the address pref, otherwise there's
     * nothing to unbond against. Async — returns quickly; actual unbond arrives via
     * ACTION_BOND_STATE_CHANGED broadcast.
     */
    @SuppressLint("MissingPermission")
    fun removeAndroidBond(btAddress: String?): Boolean {
        if (btAddress.isNullOrEmpty()) {
            aapsLogger.info(LTag.PUMPBTCOMM, "removeAndroidBond: no address provided, skipping")
            return false
        }
        return try {
            val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = manager?.adapter
            if (adapter == null) {
                aapsLogger.warn(LTag.PUMPBTCOMM, "removeAndroidBond: BluetoothAdapter unavailable")
                return false
            }
            val device = adapter.getRemoteDevice(btAddress)
            if (device.bondState != BluetoothDevice.BOND_BONDED) {
                aapsLogger.info(LTag.PUMPBTCOMM, "removeAndroidBond: $btAddress not bonded (state=${device.bondState}), skipping")
                return false
            }
            val method = device.javaClass.getMethod("removeBond")
            val ok = method.invoke(device) as Boolean
            aapsLogger.info(LTag.PUMPBTCOMM, "removeAndroidBond: $btAddress removeBond queued=$ok")
            ok
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPBTCOMM, "removeAndroidBond failed for $btAddress", e)
            false
        }
    }


    /**
     * Mobi-only replacement for [PumpUtil.clearError].
     *
     * The shared `clearError()` sets `errorType = null`, and that setter does `pumpErrorType!!`,
     * so it throws NPE whenever an error is latched (it broke the reconnect the wizard triggers
     * after pairing). `pump/common` is out of scope here, so clear only the details and leave the
     * core `errorType` latch in place. Its only Tandem consumer is
     * `TandemMobiPumpPlugin.isConnecting()`, which already ignores a latched PumpUnreachable.
     */
    fun clearErrorDetails() {
        if (errorDetails.isNotEmpty()) {
            errorDetails = ""
        }
    }


    fun clearAllPairingData() {
        aapsLogger.info(LTag.PUMPCOMM, "TandemPumpUtil: Clearing all pairing data for re-pairing")

        // Clear preferences
        preferences.put(TandemIntPreferenceKey.PumpPairStatus, -1)
        preferences.put(TandemStringPreferenceKey.PumpAddress, "")
        preferences.put(TandemStringPreferenceKey.PumpPairCode, "")
        preferences.put(TandemStringPreferenceKey.PumpSerial, "")
        preferences.put(TandemStringPreferenceKey.PumpName, "")
        preferences.put(TandemStringPreferenceKey.PumpVersionResponse, "")
        preferences.put(TandemStringPreferenceKey.PumpApiVersion, "")

        // Clear PumpX2 library state
        try {
            PumpState.resetState(context)
            aapsLogger.info(LTag.PUMPCOMM, "TandemPumpUtil: PumpState cleared successfully")
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPCOMM, "TandemPumpUtil: Error clearing PumpState", e)
        }

        // Reset pump status
        tandemPumpStatus.serialNumber = 0L
        //tandemPumpStatus.errorDescription = ""
        clearErrorDetails()

        aapsLogger.info(LTag.PUMPCOMM, "TandemPumpUtil: All pairing data cleared successfully")
    }


    private val pumpIdRounds = PumpIdRounds(
        load = { preferences.get(TandemStringNonPreferenceKey.PumpIdRounds) },
        save = { preferences.put(TandemStringNonPreferenceKey.PumpIdRounds, it) },
        onReadError = { aapsLogger.error(LTag.PUMPCOMM, "PumpIdRounds: stored state cannot be read, starting again at round 0", it) }
    )


    /**
     * Gives the pump id for the AAPS database. We don't use the real pumpId (each item has a lot of entries), but
     * the id of the bolus or TBR, with a prefix, so that we can tell them apart.
     *
     * The pump id is 16-bit and comes again after 65535, so it is first made a full id (round × 65536 + id) with
     * [PumpIdRounds]. All TBR and bolus ids, of the driver and of the history, must come through here, so that the
     * same pump id always gives the same database id.
     */
    fun getPrefixedIdForDb(pumpEventId: Long, isBolus: Boolean): Long {
        val prefix = if (isBolus) BOLUS_PREFIX else TBR_PREFIX
        val serial = tandemPumpStatus.serialNumber

        if (serial == 0L || pumpEventId !in 0 until PumpIdRounds.ID_RANGE) {
            aapsLogger.error(LTag.PUMPCOMM, "getPrefixedIdForDb: id stored without round [serial=$serial, pumpEventId=$pumpEventId, isBolus=$isBolus]")
            return prefix + pumpEventId
        }

        val kind = if (isBolus) PumpIdRounds.Kind.BOLUS else PumpIdRounds.Kind.TBR
        return prefix + pumpIdRounds.toFullId(serial.toString(), kind, pumpEventId)
    }


    fun getSuspendIdForDb(sequenceId: Long): Long {
        return SUSPEND_PREFIX + sequenceId
    }


    init {
        driverStatusInternal = PumpDriverState.Connecting
    }


    companion object {
        @JvmStatic val MAX_BOLUS_SEGMENTS: Int = 16
        @JvmStatic val MAX_BOLUS: Double = 25.0

        var PAIRING_CODE_TYPE = PairingCodeType.SHORT_6CHAR  // defaults to 6char for Mobi (if we would implement tslim, we could set this differently from main pumpPlugin class

        const val PAIR_STATUS_DONE = 100

        /** The pump refused the pairing code, or none is stored. */
        const val PAIR_STATUS_CODE_NOT_VALID = -2

        /** No pump is paired. */
        const val PAIR_STATUS_NONE = -1

        const val TBR_PREFIX: Int =      100000000
        const val BOLUS_PREFIX: Int =    500000000
        const val SUSPEND_PREFIX: Int = 1500000000
    }


}
