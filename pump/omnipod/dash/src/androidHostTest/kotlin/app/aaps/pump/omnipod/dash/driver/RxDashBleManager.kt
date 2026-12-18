package app.aaps.pump.omnipod.dash.driver

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.OmnipodBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.asPodEventSink
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import io.reactivex.rxjava3.core.Observable

/**
 * [DashBleManager] with the Rx calls that the driver used before its manager moved to flows. Only for the tests of the
 * link, which check what each operation reports with a `TestObserver`. Each `Observable` runs its operation when it is
 * subscribed, on the subscribing thread, as before.
 */
class RxDashBleManager(
    aapsLogger: AAPSLogger,
    podState: OmnipodDashPodStateManager,
    config: Config,
    bleConnectionFactory: BleConnectionFactory,
    bleDeviceManager: BleDeviceManager,
) : DashBleManager(aapsLogger, podState, config, bleConnectionFactory, bleDeviceManager), OmnipodBleManager {

    override fun pairNewPod(): Observable<PodEvent> = Observable.create { pairNewPod(it.asPodEventSink()) }
}
