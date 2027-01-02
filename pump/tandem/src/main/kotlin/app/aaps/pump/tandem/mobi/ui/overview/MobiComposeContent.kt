package app.aaps.pump.tandem.mobi.ui.overview

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.pump.tandem.common.events.EventPumpConnectionParametersChanged
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.comm.ui.CoreCartridgeActionsModel
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.events.TandemPairingStatus
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.pump.tandem.mobi.ui.TandemUiController
import app.aaps.pump.tandem.mobi.ui.actions.Actions
import app.aaps.pump.tandem.mobi.ui.actions.DebugCommands
import app.aaps.pump.tandem.mobi.ui.actions.PumpInfo
import app.aaps.pump.tandem.mobi.ui.actions.SoundConfiguration
import app.aaps.pump.tandem.mobi.ui.actions.cartridge.CartridgeActions
import app.aaps.pump.tandem.mobi.ui.actions.cartridge.ChangeCartridgeScreen
import app.aaps.pump.tandem.mobi.ui.actions.cartridge.FillCannulaScreen
import app.aaps.pump.tandem.mobi.ui.actions.cartridge.FillTubingScreen
import app.aaps.pump.tandem.mobi.ui.actions.cartridge.SiteReminder
import app.aaps.pump.tandem.mobi.ui.data.DataDisplayMain
import app.aaps.pump.tandem.mobi.ui.data.History
import app.aaps.pump.tandem.mobi.ui.data.Notifications
import app.aaps.pump.tandem.mobi.ui.data.QualifyingEvents
import app.aaps.pump.tandem.mobi.ui.wizard.TandemPairWizardHost

import app.aaps.core.ui.R as Rco

private enum class MobiScreen {
    OVERVIEW,
    DATA,
    DATA_NOTIFICATIONS,
    DATA_EVENTS,
    DATA_HISTORY,

    ACTIONS,
    ACTIONS_CARTRIDGE_ACTIONS,
    ACTIONS_CHANGE_CARTRIDGE,
    ACTIONS_FILL_TUBING,
    ACTIONS_FILL_CANNULA,
    ACTIONS_PUMP_INFO,
    ACTIONS_DEBUG_COMMANDS,
    ACTIONS_SITE_REMINDER,
    ACTIONS_SOUND_CONFIGURATION,

    PAIR_WIZARD
}

class MobiComposeContent(
    private val pluginName: String,
    private val tandemPumpStatus: TandemPumpStatus,
    private val aapsLogger: AAPSLogger,
    private val rxBus: RxBus,
    private val resourceHelper: ResourceHelper,
    private val tandemUiController: TandemUiController,
    private val tandemPumpUtil: TandemPumpUtil,
    private val preferences: Preferences,
    private val blePreCheck: BlePreCheck
) : ComposablePluginContent {


    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val overviewViewModel: MobiOverviewViewModel = metroViewModel()
        val coreCartridgeActionsModel: CoreCartridgeActionsModel = metroViewModel()

        // Navigation state
        var currentScreen by remember { mutableStateOf(MobiScreen.OVERVIEW) }

        var currentWizardStep by remember { mutableIntStateOf(1) }

        // The system Back (button or gesture) goes where the toolbar arrow goes. The arrows handle only a tap on them;
        // without this, the system Back on a pump sub-screen sent the whole app to the background.
        BackHandler(enabled = currentScreen != MobiScreen.OVERVIEW) {
            currentScreen = when (currentScreen) {
                MobiScreen.ACTIONS -> {
                    tandemUiController.disposeTandemUiCommunication(TandemUiController.AdditionalConfigurationScreens.Actions)
                    MobiScreen.OVERVIEW
                }

                MobiScreen.DATA -> {
                    tandemUiController.disposeTandemUiCommunication(TandemUiController.AdditionalConfigurationScreens.Data)
                    MobiScreen.OVERVIEW
                }

                MobiScreen.DATA_NOTIFICATIONS, MobiScreen.DATA_EVENTS, MobiScreen.DATA_HISTORY -> MobiScreen.DATA

                MobiScreen.ACTIONS_CARTRIDGE_ACTIONS, MobiScreen.ACTIONS_PUMP_INFO,
                MobiScreen.ACTIONS_SITE_REMINDER, MobiScreen.ACTIONS_SOUND_CONFIGURATION -> MobiScreen.ACTIONS

                MobiScreen.ACTIONS_DEBUG_COMMANDS -> MobiScreen.ACTIONS_PUMP_INFO

                // These have their own BackHandler (cancel or confirm), which comes first; this is only a fallback.
                MobiScreen.ACTIONS_CHANGE_CARTRIDGE, MobiScreen.ACTIONS_FILL_TUBING,
                MobiScreen.ACTIONS_FILL_CANNULA -> MobiScreen.ACTIONS_CARTRIDGE_ACTIONS

                MobiScreen.PAIR_WIZARD -> MobiScreen.OVERVIEW
                MobiScreen.OVERVIEW -> MobiScreen.OVERVIEW
            }
        }


        val overviewNavIcon: @Composable () -> Unit = {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Rco.string.back))
            }
        }

        val nvaIconBackFromActions: @Composable () -> Unit = {
            IconButton(onClick = {
                currentScreen = MobiScreen.OVERVIEW
                tandemUiController.disposeTandemUiCommunication(TandemUiController.AdditionalConfigurationScreens.Actions)
            }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Rco.string.back))
            }
        }

        val nvaIconBackFromData: @Composable () -> Unit = {
            IconButton(onClick = {
                currentScreen = MobiScreen.OVERVIEW
                tandemUiController.disposeTandemUiCommunication(TandemUiController.AdditionalConfigurationScreens.Data)
            }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Rco.string.back))
            }
        }


        val navIconBackToData: @Composable () -> Unit = {
            IconButton(onClick = { currentScreen = MobiScreen.DATA }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Rco.string.back))
            }
        }

        val navIconBackToActions: @Composable () -> Unit = {
            IconButton(onClick = { currentScreen = MobiScreen.ACTIONS }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Rco.string.back))
            }
        }

        val navIconBackToPumpInfo: @Composable () -> Unit = {
            IconButton(onClick = { currentScreen = MobiScreen.ACTIONS_PUMP_INFO }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Rco.string.back))
            }
        }

        val navIconBackToCartridgeActions: @Composable () -> Unit = {
            IconButton(onClick = { currentScreen = MobiScreen.ACTIONS_CARTRIDGE_ACTIONS }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Rco.string.back))
            }
        }

        val noNavigationIcon: @Composable () -> Unit = {}


        val settingsAction: @Composable RowScope.() -> Unit = {
            onSettings?.let { action ->
                IconButton(onClick = action) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(Rco.string.settings))
                }
            }
        }

        LaunchedEffect(currentScreen, currentWizardStep) {
                setToolbarConfig(
                    when (currentScreen) {
                        MobiScreen.OVERVIEW                  -> ToolbarConfig(title = pluginName, navigationIcon = overviewNavIcon, actions = settingsAction)
                        MobiScreen.ACTIONS                   -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.ui_a_title),
                            navigationIcon = nvaIconBackFromActions, actions = {})

                        MobiScreen.DATA                      -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.data_data),
                            navigationIcon = nvaIconBackFromData, actions = {})

                        MobiScreen.DATA_NOTIFICATIONS        -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.data_notifications),
                            navigationIcon = navIconBackToData, actions = {})

                        MobiScreen.DATA_EVENTS               -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.data_events),
                            navigationIcon = navIconBackToData, actions = {})

                        MobiScreen.DATA_HISTORY              -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.data_pump_history),
                            navigationIcon = navIconBackToData, actions = {})

                        MobiScreen.ACTIONS_CARTRIDGE_ACTIONS -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.ca_label),
                            navigationIcon = navIconBackToActions, actions = {})

                        MobiScreen.ACTIONS_PUMP_INFO         -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.pi_title),
                            navigationIcon = navIconBackToActions, actions = {})

                        MobiScreen.ACTIONS_DEBUG_COMMANDS    -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.debug_commands_title),
                            navigationIcon = navIconBackToPumpInfo, actions = {})

                        MobiScreen.ACTIONS_CHANGE_CARTRIDGE  -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.cc_title),
                            navigationIcon = if (currentWizardStep == 1)
                                navIconBackToCartridgeActions
                            else
                                noNavigationIcon , actions = {})

                        MobiScreen.ACTIONS_FILL_TUBING       -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.ft_title),
                            navigationIcon =
                                if (currentWizardStep == 1)
                                    navIconBackToCartridgeActions
                                else
                                    noNavigationIcon, actions = {})

                        MobiScreen.ACTIONS_FILL_CANNULA      -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.fc_title),
                            navigationIcon = if (currentWizardStep == 1)
                                navIconBackToCartridgeActions
                            else
                                noNavigationIcon, actions = {})

                        MobiScreen.ACTIONS_SITE_REMINDER     -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.sr_title),
                            navigationIcon = navIconBackToCartridgeActions, actions = {})

                        MobiScreen.ACTIONS_SOUND_CONFIGURATION -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.sc_title),
                            navigationIcon = navIconBackToActions, actions = {})

                        MobiScreen.PAIR_WIZARD     -> ToolbarConfig(
                            title = resourceHelper.gs(R.string.tandem_wizard_title),
                            navigationIcon = navIconBackToCartridgeActions, actions = {})

                    }
                )
        }

        // Handle one-time events from overview
        LaunchedEffect(overviewViewModel) {
            overviewViewModel.events.collect { event ->
                when (event) {
                    MobiOverviewEvent.OpenEvents           -> currentScreen = MobiScreen.DATA_EVENTS
                    MobiOverviewEvent.OpenHistory          -> currentScreen = MobiScreen.DATA_HISTORY
                    MobiOverviewEvent.OpenNotification     -> currentScreen = MobiScreen.DATA_NOTIFICATIONS
                    MobiOverviewEvent.StartActions         -> currentScreen = MobiScreen.ACTIONS
                    MobiOverviewEvent.StartData            -> currentScreen = MobiScreen.DATA
                    MobiOverviewEvent.StartPairing         -> {
                        aapsLogger.info(LTag.PUMP, "Received StartPairing event -> switching to PAIR_WIZARD (was $currentScreen)")
                        currentScreen = MobiScreen.PAIR_WIZARD
                    }
                }
            }
        }


        // Release the UI-workflow comm locks whenever navigation LEAVES the Actions/Data
        // screens. Those screens latch preventConnect + preventQueueExecution on entry
        // (refreshMainAppData START_ACTIONS / START_DATA) and the only other release is the
        // ACTIONS-tab toolbar back-arrow - so leaving via the system back gesture, a bottom
        // tab switch or any future route stalled the command queue in "busy" indefinitely.
        val actionsScreens = setOf(
            MobiScreen.ACTIONS,
            MobiScreen.ACTIONS_CARTRIDGE_ACTIONS,
            MobiScreen.ACTIONS_CHANGE_CARTRIDGE,
            MobiScreen.ACTIONS_FILL_TUBING,
            MobiScreen.ACTIONS_FILL_CANNULA,
            MobiScreen.ACTIONS_PUMP_INFO,
            MobiScreen.ACTIONS_DEBUG_COMMANDS,
            MobiScreen.ACTIONS_SITE_REMINDER
        )
        val dataScreens = setOf(MobiScreen.DATA,
                                MobiScreen.DATA_NOTIFICATIONS,
                                MobiScreen.DATA_EVENTS,
                                MobiScreen.DATA_HISTORY)
        var lastScreen by remember { mutableStateOf<MobiScreen?>(null) }
        LaunchedEffect(currentScreen) {
            val leftActions = lastScreen in actionsScreens && currentScreen !in actionsScreens
            val leftData = lastScreen in dataScreens && currentScreen !in dataScreens
            if (leftActions || leftData) {
                aapsLogger.info(
                    LTag.PUMP,
                    "Leaving ${lastScreen} -> ${currentScreen}: releasing UI workflow comm locks " +
                        "(leftActions=$leftActions, leftData=$leftData, preventQueueExecution=${tandemPumpStatus.preventQueueExecution})"
                )
                tandemUiController.disposeTandemUiCommunication(
                    TandemUiController.AdditionalConfigurationScreens.Data.takeIf { leftData }
                        ?: TandemUiController.AdditionalConfigurationScreens.Actions
                )
            }
            lastScreen = currentScreen
        }

        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, _ ->
                tandemPumpStatus.preventQueueExecution = false
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }

        when (currentScreen) {

            MobiScreen.OVERVIEW      -> {
                MobiOverviewScreen(
                    viewModel = overviewViewModel
                )
            }

            MobiScreen.DATA -> {
                DataDisplayMain(
                    sendPumpCommands = { messages -> tandemUiController.sendPumpCommands(messages) },
                    aapsLogger = aapsLogger,
                    resourceHelper = resourceHelper,
                    showHeader = false,
                    navigateToPumpHistory = {
                        currentScreen = MobiScreen.DATA_HISTORY
                    },
                    navigateToEvents = {
                        currentScreen = MobiScreen.DATA_EVENTS
                    },
                    navigateToNotifications = {
                        currentScreen = MobiScreen.DATA_NOTIFICATIONS
                    },
                    refreshMainAppData = { refreshData -> tandemUiController.refreshMainAppData(refreshData = refreshData)},
                )
            }

            MobiScreen.DATA_HISTORY -> {
                History(
                    refreshDatabase = { target, queryParameters -> tandemUiController.refreshDatabase(target, queryParameters) },
                    refreshMainAppData = { refreshData -> tandemUiController.refreshMainAppData(refreshData = refreshData)},
                    aapsLogger = aapsLogger,
                    resourceHelper = resourceHelper
                )
            }

            MobiScreen.DATA_EVENTS -> {
                QualifyingEvents (
                    aapsLogger = aapsLogger,
                    refreshDatabase = { target, queryParameters -> tandemUiController.refreshDatabase(target, queryParameters) },
                    refreshMainAppData = { refreshData -> tandemUiController.refreshMainAppData(refreshData = refreshData)}
                )
            }

            MobiScreen.DATA_NOTIFICATIONS -> {
                Notifications(
                    resourceHelper = resourceHelper,
                    aapsLogger = aapsLogger,
                    showHeader = false,
                    sendPumpCommands = { messages -> tandemUiController.sendPumpCommands(messages) },
                    refreshMainAppData = { refreshData -> tandemUiController.refreshMainAppData(refreshData = refreshData)},
                    navigateBack = {
                        currentScreen = MobiScreen.DATA
                    }
                )
            }

            MobiScreen.ACTIONS -> {
                Actions(
                    sendPumpCommands = { messages -> tandemUiController.sendPumpCommands(messages) },
                    aapsLogger = aapsLogger,
                    resourceHelper = resourceHelper,
                    refreshMainAppData = { data -> tandemUiController.refreshMainAppData(data) },
                    navigateToPumpInfo = {
                        currentScreen = MobiScreen.ACTIONS_PUMP_INFO
                    },
                    navigateToCartridgeActions = {
                        currentScreen = MobiScreen.ACTIONS_CARTRIDGE_ACTIONS
                    },
                    navigateToSoundConfiguration = {
                        currentScreen = MobiScreen.ACTIONS_SOUND_CONFIGURATION
                    }
                )
            }

            MobiScreen.ACTIONS_PUMP_INFO -> {
                PumpInfo(
                    resourceHelper = resourceHelper,
                    tandemPumpStatus = tandemPumpStatus,
                    navigateToDebugCommands = {
                        currentScreen = MobiScreen.ACTIONS_DEBUG_COMMANDS
                    },
                    showDebugCommands = tandemUiController.config.isEngineeringMode(),
                )
            }

            MobiScreen.ACTIONS_DEBUG_COMMANDS -> if (tandemUiController.config.isEngineeringMode()) {
                DebugCommands(
                    sendPumpCommands = { messages -> tandemUiController.sendPumpCommands(messages) },
                    resourceHelper = resourceHelper,
                    aapsLogger = aapsLogger,
                    showHeader = false,
                    navigateBack = {
                        currentScreen = MobiScreen.ACTIONS_PUMP_INFO
                    },
                )
            }

            MobiScreen.ACTIONS_CARTRIDGE_ACTIONS -> {
                CartridgeActions(
                    aapsLogger = aapsLogger,
                    sendPumpCommands = { messages -> tandemUiController.sendPumpCommands(messages) },
                    resourceHelper = resourceHelper,
                    showHeader = false,
                    coreCartridgeActionsModel = coreCartridgeActionsModel,
                    navigateToChangeCartridge = {
                        currentScreen = MobiScreen.ACTIONS_CHANGE_CARTRIDGE
                    },
                    navigateToFillTubing = {
                        currentScreen = MobiScreen.ACTIONS_FILL_TUBING
                    },
                    navigateToFillCannula = {
                        currentScreen = MobiScreen.ACTIONS_FILL_CANNULA
                    },
                    navigateToSiteReminder = {
                        currentScreen = MobiScreen.ACTIONS_SITE_REMINDER
                    },
                    navigateBack = {
                        currentScreen = MobiScreen.ACTIONS
                    },
                )
            }


            MobiScreen.ACTIONS_CHANGE_CARTRIDGE -> {
                ChangeCartridgeScreen(
                    aapsLogger = aapsLogger,
                    sendPumpCommands = { messages -> tandemUiController.sendPumpCommands(messages) },
                    resourceHelper = resourceHelper,
                    showHeader = false,
                    refreshMainAppData = { data -> tandemUiController.refreshMainAppData(data) },
                    coreCartridgeActionsModel = coreCartridgeActionsModel,
                    onStepChanged = { step ->
                        currentWizardStep = step
                    },
                    navigateBack = {
                        currentScreen = MobiScreen.ACTIONS_CARTRIDGE_ACTIONS
                    },
                )
            }


            MobiScreen.ACTIONS_FILL_TUBING -> {
                FillTubingScreen(
                    aapsLogger = aapsLogger,
                    sendPumpCommands = { messages -> tandemUiController.sendPumpCommands(messages) },
                    resourceHelper = resourceHelper,
                    showHeader = false,
                    refreshMainAppData = { data -> tandemUiController.refreshMainAppData(data) },
                    coreCartridgeActionsModel = coreCartridgeActionsModel,
                    onStepChanged = { step ->
                        currentWizardStep = step
                    },
                    navigateBack = {
                        currentScreen = MobiScreen.ACTIONS_CARTRIDGE_ACTIONS
                    },
                )
            }


            MobiScreen.ACTIONS_FILL_CANNULA -> {
                FillCannulaScreen(
                    aapsLogger = aapsLogger,
                    sendPumpCommands = { messages -> tandemUiController.sendPumpCommands(messages) },
                    resourceHelper = resourceHelper,
                    showHeader = false,
                    coreCartridgeActionsModel = coreCartridgeActionsModel,
                    refreshMainAppData = { data -> tandemUiController.refreshMainAppData(data) },
                    onStepChanged = { step ->
                        currentWizardStep = step
                    },
                    navigateBack = {
                        currentScreen = MobiScreen.ACTIONS_CARTRIDGE_ACTIONS
                    }
                )
            }


            MobiScreen.ACTIONS_SITE_REMINDER -> {
                SiteReminder(
                    resourceHelper = resourceHelper,
                    aapsLogger = aapsLogger,
                    showHeader = false,
                    refreshMainAppData = { data -> tandemUiController.refreshMainAppData(data) },
                    pumpStatusData = tandemPumpStatus,
                    navigateBack = {
                        currentScreen = MobiScreen.ACTIONS_CARTRIDGE_ACTIONS
                    }
                )
            }

            MobiScreen.ACTIONS_SOUND_CONFIGURATION -> {
                SoundConfiguration(
                    sendPumpCommands = { messages -> tandemUiController.sendPumpCommands(messages) },
                    resourceHelper = resourceHelper,
                    preferences = preferences,
                    aapsLogger = aapsLogger
                )
            }

            MobiScreen.PAIR_WIZARD -> {
                aapsLogger.info(LTag.PUMP, "PAIR_WIZARD screen shown: starting pairing workflow")
                tandemPumpStatus.lastPairingStatus = TandemPairingStatus.Unknown
                tandemPumpStatus.preventQueueExecution = true
                KeepScreenOnEffect()
                TandemPairWizardHost(
                    blePreCheck = blePreCheck,
                    onFinish = {
                        aapsLogger.info(
                            LTag.PUMP,
                            "Pairing finish: clearing preventReconnect=${tandemPumpUtil.preventReconnect} -> false, preventQueueExecution -> false"
                        )
                        tandemPumpStatus.preventQueueExecution = false
                        tandemPumpUtil.preventReconnect = false
                        if (tandemPumpStatus.lastPairingStatus==TandemPairingStatus.PairingSuccess) {
                            rxBus.send(EventPumpConnectionParametersChanged())
                        }
                        currentScreen = MobiScreen.OVERVIEW
                    }
                )
            }

        }
    }
}


