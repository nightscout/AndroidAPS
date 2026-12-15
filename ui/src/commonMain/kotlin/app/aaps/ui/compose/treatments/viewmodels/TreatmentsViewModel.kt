package app.aaps.ui.compose.treatments.viewmodels

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.userEntry.UserEntryPresentationHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Translator
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey

/**
 * ViewModel for TreatmentsScreen that holds all dependencies and provides child ViewModels.
 * This centralizes dependency management and simplifies the composable call site.
 */
// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class TreatmentsViewModel(
    val persistenceLayer: PersistenceLayer,
    val profileUtil: ProfileUtil,
    val profileFunction: ProfileFunction,
    val activePlugin: ActivePlugin,
    val profileRepository: ProfileRepository,
    val rh: TextResolver,
    val translator: Translator,
    val dateUtil: DateUtil,
    val decimalFormatter: DecimalFormatter,
    val uiInteraction: UiInteraction,
    val userEntryPresentationHelper: UserEntryPresentationHelper,
    val importExportPrefs: ImportExportPrefs,
    val uel: UserEntryLogger,
    val aapsLogger: AAPSLogger,
    val rxBus: RxBus,
    // Removing a record goes through the master on every role, see BatchAction.Remove.
    val batchExecutor: BatchExecutor,
    val config: Config
) : ViewModel() {

    /**
     * Whether to show the Extended Bolus tab based on pump capabilities
     */
    fun showExtendedBolusTab(): Boolean {
        return !activePlugin.activePump.isFakingTempsByExtendedBoluses &&
            activePlugin.activePump.pumpDescription.isExtendedBolusCapable
    }

    // Child ViewModels - created lazily
    val bolusCarbsViewModel: BolusCarbsViewModel by lazy {
        BolusCarbsViewModel(
            persistenceLayer = persistenceLayer,
            profileFunction = profileFunction,
            rh = rh,
            dateUtil = dateUtil,
            decimalFormatter = decimalFormatter,
            aapsLogger = aapsLogger,
            rxBus = rxBus,
            batchExecutor = batchExecutor,
            config = config
        )
    }

    val extendedBolusViewModel: ExtendedBolusViewModel by lazy {
        ExtendedBolusViewModel(
            persistenceLayer = persistenceLayer,
            rh = rh,
            dateUtil = dateUtil,
            aapsLogger = aapsLogger,
            rxBus = rxBus,
            batchExecutor = batchExecutor,
            config = config
        )
    }

    val bgViewModel: BgViewModel by lazy {
        BgViewModel(
            persistenceLayer = persistenceLayer,
            profileUtil = profileUtil,
            rh = rh,
            dateUtil = dateUtil,
            aapsLogger = aapsLogger
        )
    }

    val tempBasalViewModel: TempBasalViewModel by lazy {
        TempBasalViewModel(
            persistenceLayer = persistenceLayer,
            profileFunction = profileFunction,
            activePlugin = activePlugin,
            rh = rh,
            dateUtil = dateUtil,
            decimalFormatter = decimalFormatter,
            aapsLogger = aapsLogger,
            rxBus = rxBus,
            batchExecutor = batchExecutor,
            config = config
        )
    }

    val tempTargetViewModel: TempTargetViewModel by lazy {
        TempTargetViewModel(
            persistenceLayer = persistenceLayer,
            rh = rh,
            dateUtil = dateUtil,
            aapsLogger = aapsLogger,
            rxBus = rxBus,
            batchExecutor = batchExecutor,
            config = config
        )
    }

    val profileSwitchViewModel: ProfileSwitchViewModel by lazy {
        ProfileSwitchViewModel(
            persistenceLayer = persistenceLayer,
            profileRepository = profileRepository,
            rh = rh,
            dateUtil = dateUtil,
            aapsLogger = aapsLogger,
            rxBus = rxBus,
            batchExecutor = batchExecutor,
            config = config
        )
    }

    val careportalViewModel: CareportalViewModel by lazy {
        CareportalViewModel(
            persistenceLayer = persistenceLayer,
            rh = rh,
            dateUtil = dateUtil,
            aapsLogger = aapsLogger,
            rxBus = rxBus,
            batchExecutor = batchExecutor,
            config = config
        )
    }

    val runningModeViewModel: RunningModeViewModel by lazy {
        RunningModeViewModel(
            persistenceLayer = persistenceLayer,
            rh = rh,
            dateUtil = dateUtil,
            aapsLogger = aapsLogger,
            rxBus = rxBus,
            batchExecutor = batchExecutor,
            config = config
        )
    }

    val userEntryViewModel: UserEntryViewModel by lazy {
        UserEntryViewModel(
            persistenceLayer = persistenceLayer,
            rh = rh,
            dateUtil = dateUtil,
            aapsLogger = aapsLogger,
            rxBus = rxBus
        )
    }
}