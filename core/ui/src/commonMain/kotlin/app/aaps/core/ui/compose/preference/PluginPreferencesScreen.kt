package app.aaps.core.ui.compose.preference

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.keys.interfaces.VisibilityContext
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.ComposeScreenContent
import app.aaps.core.ui.compose.LocalSnackbarHostState
import app.aaps.core.ui.compose.stringResource
import kotlinx.coroutines.launch

/**
 * Screen for displaying plugin preferences using Compose.
 * Uses the same rendering approach as AllPreferencesScreen - collapsible sections.
 *
 * @param plugin The plugin whose preferences to display
 * @param visibilityContext Context for evaluating visibility conditions
 * @param onBackClick Callback when back button is clicked
 * @param onOpenSimpleMode opens the Simple mode switch from the Simple mode banner
 */
@Composable
fun PluginPreferencesScreen(
    plugin: PluginBase,
    visibilityContext: VisibilityContext? = null,
    onBackClick: () -> Unit,
    onOpenSimpleMode: (() -> Unit)? = null
) {
    val preferenceScreenContent = plugin.getPreferenceScreenContent()
    val title = plugin.name

    // State for inline Compose screen navigation
    var composeScreen: ComposeScreenContent? by remember { mutableStateOf(null) }

    // Back closes the inline sub-screen instead of leaving the preferences screen.
    // The sub-screen is a single level, so the handler carries no navigation info.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = composeScreen != null,
        onBackCompleted = { composeScreen = null }
    )

    // If a compose sub-screen is active, render it instead of preferences
    composeScreen?.let { screen ->
        screen.Content(onBack = { composeScreen = null })
        return
    }

    ProvidePreferenceTheme {
        CompositionLocalProvider(
            LocalNavigateToCompose provides { screen -> composeScreen = screen }
        ) {
            when (preferenceScreenContent) {
                is PreferenceSubScreenDef -> {
                    // PreferenceSubScreenDef - use same rendering as AllPreferencesScreen
                    SinglePluginPreferencesRenderer(
                        screen = preferenceScreenContent,
                        title = title,
                        visibilityContext = visibilityContext,
                        onBackClick = onBackClick,
                        onOpenSimpleMode = onOpenSimpleMode
                    )
                }

                else                      -> {
                    // Fallback for plugins without compose preferences
                    Scaffold(
                        topBar = {
                            AapsTopAppBar(
                                title = { Text(title) },
                                navigationIcon = {
                                    IconButton(onClick = onBackClick) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = stringResource(CoreUiStrings.back)
                                        )
                                    }
                                }
                            )
                        },
                        containerColor = MaterialTheme.colorScheme.background
                    ) { paddingValues ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(paddingValues),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(CoreUiStrings.no_compose_preferences),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Renderer for single plugin preferences using the same collapsible section approach as AllPreferencesScreen.
 * Shares the same code path - only difference is it displays ONE screen instead of multiple.
 */
@Composable
private fun SinglePluginPreferencesRenderer(
    screen: PreferenceSubScreenDef,
    title: String,
    visibilityContext: VisibilityContext?,
    onBackClick: () -> Unit,
    onOpenSimpleMode: (() -> Unit)?
) {
    val sectionState = rememberPreferenceSectionState()
    val snackbarHostState = LocalSnackbarHostState.current
    val snackbarScope = rememberCoroutineScope()
    val onShowMessage: (String) -> Unit = { message ->
        snackbarScope.launch { snackbarHostState.showSnackbar(message) }
    }

    // For single plugin view, start with the main section expanded
    LaunchedEffect(screen.key) {
        sectionState.toggle("${screen.key}_main", SectionLevel.TOP_LEVEL)
    }

    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(CoreUiStrings.back)
                        )
                    }
                }
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        val listState = rememberLazyListState()

        // Provide visibility context via CompositionLocal (same as AllPreferencesScreen)
        CompositionLocalProvider(
            LocalVisibilityContext provides visibilityContext
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScrollIndicators(listState),
                state = listState
            ) {
                addPreferenceBanners(screens = listOf(screen), onOpenSimpleMode = onOpenSimpleMode)
                // Use the same addPreferenceContent() as AllPreferencesScreen
                // This renders as collapsible sections, not navigation
                addPreferenceContent(
                    content = screen,
                    onShowMessage = onShowMessage,
                    sectionState = sectionState
                )
            }
        }
    }
}
