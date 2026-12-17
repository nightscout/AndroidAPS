package app.aaps.ui.compose.preferences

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
import androidx.compose.ui.Modifier
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.ComposeScreenContent
import app.aaps.core.ui.compose.LocalSnackbarHostState
import app.aaps.core.ui.compose.preference.LocalHighlightKey
import app.aaps.core.ui.compose.preference.LocalNavigateToCompose
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.preference.ProvidePreferenceTheme
import app.aaps.core.ui.compose.preference.SectionLevel
import app.aaps.core.ui.compose.preference.addPreferenceBanners
import app.aaps.core.ui.compose.preference.addPreferenceContent
import app.aaps.core.ui.compose.preference.rememberPreferenceSectionState
import app.aaps.core.ui.compose.preference.verticalScrollIndicators
import app.aaps.core.ui.compose.stringResource
import kotlinx.coroutines.launch

/**
 * Screen that displays a preference screen definition.
 * Used when navigating from search results to a specific screen.
 *
 * @param screenDef The preference screen definition to display
 * @param highlightKey Optional preference key to highlight (for search navigation)
 * @param onBackClick Callback when back button is clicked
 * @param onOpenSimpleMode opens the Simple mode switch from the Simple mode banner. Null when the
 *   switch is on this screen.
 */
@Composable
fun PreferenceScreenView(
    screenDef: PreferenceSubScreenDef,
    highlightKey: String? = null,
    onBackClick: () -> Unit,
    onOpenSimpleMode: (() -> Unit)? = null
) {
    // A screen built with titleResId = 0 has no title of its own and falls back to its key.
    val titleRef = screenDef.title
    val title = if (titleRef is TextRef.AndroidRes && titleRef.id == 0) screenDef.key else stringResource(titleRef)

    val sectionState = rememberPreferenceSectionState()
    val snackbarHostState = LocalSnackbarHostState.current
    val snackbarScope = rememberCoroutineScope()
    val onShowMessage: (String) -> Unit = { message ->
        snackbarScope.launch { snackbarHostState.showSnackbar(message) }
    }
    var composeScreen: ComposeScreenContent? by remember { mutableStateOf(null) }
    // Kept here, above the early return below, so back from an opened screen returns to the same place.
    val listState = rememberLazyListState()

    // Auto-expand the main section
    LaunchedEffect(screenDef.key) {
        sectionState.toggle("${screenDef.key}_main", SectionLevel.TOP_LEVEL)
    }

    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = composeScreen != null,
        onBackCompleted = { composeScreen = null }
    )

    composeScreen?.let { screen ->
        screen.Content(onBack = { composeScreen = null })
        return
    }

    CompositionLocalProvider(
        LocalHighlightKey provides highlightKey,
        LocalNavigateToCompose provides { screen -> composeScreen = screen }
    ) {
        ProvidePreferenceTheme {
            Scaffold(
                topBar = {
                    AapsTopAppBar(
                        title = {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleLarge
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onBackClick) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(CoreUiStrings.back)
                                )
                            }
                        }
                    )
                }
            ) { paddingValues ->
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .verticalScrollIndicators(listState),
                    state = listState
                ) {
                    addPreferenceBanners(screens = listOf(screenDef), onOpenSimpleMode = onOpenSimpleMode)
                    addPreferenceContent(
                        content = screenDef,
                        onShowMessage = onShowMessage,
                        sectionState = sectionState
                    )
                }
            }
        }
    }
}
