package app.aaps.implementation.di

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.notifications.SystemNotificationPlatform
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.implementation.notifications.CommonNotificationManager
import app.aaps.shared.impl.pump.ble.AndroidBleCentral
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope

/**
 * Metro bindings for classes in this module that cannot carry the annotations themselves.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object ImplementationBindings {

    /**
     * [BolusProgressData] is a plain class rather than an `@Inject` one. That was needed while the DI
     * annotations were javax, which commonMain cannot use; Metro's can, so it could now be annotated
     * instead. Providing it here gives the same graph: one instance, the application-scoped
     * CoroutineScope.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun bolusProgressData(
        ch: ConcentrationHelper,
        @ApplicationScope appScope: CoroutineScope
    ): BolusProgressData = BolusProgressData(ch, appScope)

    /**
     * The notification registry. Shared code now, with `AndroidSystemNotificationPlatform` doing the
     * Android half - together they replace the old `NotificationManagerImpl`.
     *
     * A `@Provides` rather than annotations on the class, for two reasons. The class lives in
     * commonMain and cannot carry a scope of its own, and building it registers the dismiss receiver
     * and creates the channel (through `SystemNotificationPlatform.onDismissed`), which must not
     * happen while the graph is still being assembled. A provides function runs only when something
     * first asks for a [NotificationManager].
     */
    @Provides
    @SingleIn(AppScope::class)
    fun notificationManager(
        aapsLogger: AAPSLogger,
        rh: TextResolver,
        platform: SystemNotificationPlatform,
        rxBus: RxBus,
        @ApplicationScope appScope: CoroutineScope
    ): NotificationManager = CommonNotificationManager(aapsLogger, rh, platform, rxBus, appScope)

    /** The phone's Bluetooth. The class is in `:shared:impl` with no annotations, because the watch uses it too. */
    @Provides
    @SingleIn(AppScope::class)
    fun bleCentral(context: Context, aapsLogger: AAPSLogger): BleCentral = AndroidBleCentral(context, aapsLogger)

    /**
     * The phone's Bluetooth adapter, null on a phone without Bluetooth. For the drivers that use it directly
     * rather than through [BleCentral].
     */
    @Provides
    fun bluetoothAdapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)?.adapter
}
