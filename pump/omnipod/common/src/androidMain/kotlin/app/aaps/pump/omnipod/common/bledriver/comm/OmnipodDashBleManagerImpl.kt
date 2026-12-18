package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import dev.zacsweers.metro.Inject
import io.reactivex.rxjava3.core.Observable

/** [DashBleManager] with Rx around it, for the Dash driver. */
@Inject
class OmnipodDashBleManagerImpl(
    aapsLogger: AAPSLogger,
    podState: OmnipodDashPodStateManager,
    config: Config,
    bleConnectionFactory: BleConnectionFactory,
    bleDeviceManager: BleDeviceManager,
) : DashBleManager(aapsLogger, podState, config, bleConnectionFactory, bleDeviceManager), OmnipodBleManager {

    override fun pairNewPod(): Observable<PodEvent> = Observable.create { pairNewPod(it.asPodEventSink()) }
}
