package app.aaps.ui.compose.profileHelper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.graph.profile.ProfileCompareContent
import app.aaps.core.graph.profile.buildBasalRows
import app.aaps.core.graph.profile.buildIcRows
import app.aaps.core.graph.profile.buildIsfRows
import app.aaps.core.graph.profile.buildTargetRows
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.NumberInputRow
import app.aaps.core.ui.compose.bottomBarSafeArea
import app.aaps.core.ui.compose.clearFocusOnTap
import app.aaps.core.ui.compose.navigation.label
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.ui.compose.stringResourceOrNull
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.profileHelper.defaultProfile.DefaultProfile
import app.aaps.ui.compose.profileManagement.viewmodels.ProfileHelperViewModel
import app.aaps.ui.compose.stats.TddStatsCompose

/**
 * Enumeration of available profile calculation/source types.
 *
 * @property takesWeight its tab asks for the weight as the other choice to the TDD, because the profile can work out
 *   the TDD from it. Only Motol can. DPV takes the basal as a share of the TDD and never reads the weight, so with only
 *   a weight entered it made a profile with no basal at all.
 */
enum class ProfileType(val takesWeight: Boolean = false) {

    MOTOL_DEFAULT(takesWeight = true),
    DPV_DEFAULT,
    CURRENT,
    AVAILABLE_PROFILE,
    PROFILE_SWITCH
}

/**
 * True when a tab of [type] asks for the weight as the other choice to the TDD: only a profile that can work out the
 * TDD from it ([ProfileType.takesWeight]), and not for an adult ([DefaultProfile.estimatesTddFromWeight]).
 */
internal fun asksForWeight(type: ProfileType, age: Int): Boolean =
    type.takesWeight && DefaultProfile.estimatesTddFromWeight(age)

/**
 * True when a Motol or DPV tab has what its profile needs: a TDD, or a weight where the weight is asked for. The
 * weight is kept per tab, so one left from another type or age must not count: it let the button copy a DPV profile
 * with no basal, or do nothing at all for an adult.
 */
internal fun hasProfileInput(type: ProfileType, age: Int, tdd: Double, weight: Double): Boolean =
    tdd > 0 || (asksForWeight(type, age) && weight > 0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileHelperScreen(
    viewModel: ProfileHelperViewModel,
    onBackClick: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current

    var selectedTab by remember { mutableIntStateOf(0) }

    val profileTypes = remember {
        mutableStateListOf(
            ProfileType.MOTOL_DEFAULT,
            ProfileType.CURRENT
        )
    }
    val ages = remember { mutableStateListOf(15, 15) }
    val weights = remember { mutableStateListOf(0.0, 0.0) }
    val tdds = remember { mutableStateListOf(0.0, 0.0) }
    val pcts = remember { mutableStateListOf(32.0, 32.0) }
    val profileIndices = remember { mutableStateListOf(0, 0) }
    val profileSwitchIndices = remember { mutableStateListOf(0, 0) }

    // Check if comparison data is valid (both profiles have sufficient data)
    val isCompareTabValid = run {
        val profile0Valid = when (profileTypes[0]) {
            ProfileType.MOTOL_DEFAULT, ProfileType.DPV_DEFAULT -> hasProfileInput(profileTypes[0], ages[0], tdds[0], weights[0])
            else                                               -> true
        }
        val profile1Valid = when (profileTypes[1]) {
            ProfileType.MOTOL_DEFAULT, ProfileType.DPV_DEFAULT -> hasProfileInput(profileTypes[1], ages[1], tdds[1], weights[1])
            else                                               -> true
        }
        profile0Valid && profile1Valid
    }

    // Determine which profile index to use for Clone action
    val cloneIndex = when {
        selectedTab == 2 -> {
            // On comparison tab, prefer profile 0 if it's MOTOL/DPV, otherwise profile 1
            if (profileTypes[0] == ProfileType.MOTOL_DEFAULT || profileTypes[0] == ProfileType.DPV_DEFAULT) 0 else 1
        }

        else             -> selectedTab
    }

    // Determine if Clone button should be shown in top bar (visible on all tabs when comparison is available)
    val showCloneAction = isCompareTabValid && when (selectedTab) {
        2    -> profileTypes[0] == ProfileType.MOTOL_DEFAULT || profileTypes[0] == ProfileType.DPV_DEFAULT ||
            profileTypes[1] == ProfileType.MOTOL_DEFAULT || profileTypes[1] == ProfileType.DPV_DEFAULT

        else -> profileTypes[selectedTab] == ProfileType.MOTOL_DEFAULT || profileTypes[selectedTab] == ProfileType.DPV_DEFAULT
    }

    ProfileHelperContent(
        selectedTab = selectedTab,
        onTabSelected = { selectedTab = it },
        profileTypes = profileTypes,
        onProfileTypeChange = { index, type -> profileTypes[index] = type },
        isCompareTabValid = isCompareTabValid,
        showCloneAction = showCloneAction,
        onCloneClick = {
            viewModel.copyToLocal(
                ages[cloneIndex],
                tdds[cloneIndex],
                weights[cloneIndex],
                pcts[cloneIndex],
                profileTypes[cloneIndex]
            )
        },
        onBackClick = onBackClick,
        focusManager = focusManager,
        comparisonContent = {
            val profile0 = viewModel.getProfile(ages[0], tdds[0], weights[0], pcts[0] / 100.0, profileTypes[0], profileIndices[0], profileSwitchIndices[0])
            val profile1 = viewModel.getProfile(ages[1], tdds[1], weights[1], pcts[1] / 100.0, profileTypes[1], profileIndices[1], profileSwitchIndices[1])

            if (profile0 != null && profile1 != null) {
                val name0 = viewModel.getProfileName(ages[0], tdds[0], weights[0], pcts[0] / 100.0, profileTypes[0], profileIndices[0], profileSwitchIndices[0])
                val name1 = viewModel.getProfileName(ages[1], tdds[1], weights[1], pcts[1] / 100.0, profileTypes[1], profileIndices[1], profileSwitchIndices[1])

                val sealed1 = ProfileSealed.Pure(profile0, null)
                val sealed2 = ProfileSealed.Pure(profile1, null)

                ProfileCompareContent(
                    profile1 = sealed1,
                    profile2 = sealed2,
                    icsRows = buildIcRows(sealed1, sealed2, viewModel.dateUtil),
                    icUnits = stringResource(InterfacesStrings.profile_carbs_per_unit),
                    isfsRows = buildIsfRows(sealed1, sealed2, viewModel.profileUtil, viewModel.dateUtil),
                    isfUnits = stringResource(if (viewModel.getUnits() == GlucoseUnit.MGDL) InterfacesStrings.profile_isf_units_mgdl else InterfacesStrings.profile_isf_units_mmol),
                    basalsRows = buildBasalRows(sealed1, sealed2, viewModel.dateUtil),
                    basalUnits = stringResource(InterfacesStrings.profile_ins_units_per_hour),
                    targetsRows = buildTargetRows(sealed1, sealed2, viewModel.dateUtil, viewModel.profileUtil),
                    targetUnits = viewModel.getUnits().displayLabel,
                    profileName1 = name0,
                    profileName2 = name1
                )
            } else {
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp)
                ) {
                    Text(
                        text = stringResource(CoreUiStrings.no_profile_set),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        },
        profileTabContent = { tabIndex ->
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp)
            ) {
                when (profileTypes[tabIndex]) {
                    ProfileType.MOTOL_DEFAULT, ProfileType.DPV_DEFAULT -> {
                        val weightAsked = asksForWeight(profileTypes[tabIndex], ages[tabIndex])
                        DefaultProfileContent(
                            age = ages[tabIndex],
                            onAgeChange = { ages[tabIndex] = it },
                            weight = weights[tabIndex],
                            onWeightChange = { weights[tabIndex] = it },
                            tdd = tdds[tabIndex],
                            onTddChange = { tdds[tabIndex] = it },
                            pct = pcts[tabIndex],
                            onPctChange = { pcts[tabIndex] = it },
                            showPct = profileTypes[tabIndex] == ProfileType.DPV_DEFAULT,
                            showWeight = weightAsked && tdds[tabIndex] == 0.0,
                            // A TDD that is set is always shown, also when an age or type change brought back the weight
                            showTdd = !weightAsked || weights[tabIndex] == 0.0 || tdds[tabIndex] > 0.0,
                            modifier = Modifier.padding(16.dp)
                        )
                    }

                    ProfileType.CURRENT                                -> {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = stringResource(UiStrings.active_profile),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                            Text(
                                text = state.currentProfileName,
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }

                    ProfileType.AVAILABLE_PROFILE                      -> {
                        AvailableProfileContent(
                            profiles = state.availableProfiles.map { it.toString() },
                            selectedIndex = profileIndices[tabIndex],
                            onProfileSelected = { profileIndices[tabIndex] = it },
                            modifier = Modifier.padding(16.dp)
                        )
                    }

                    ProfileType.PROFILE_SWITCH                         -> {
                        ProfileSwitchContent(
                            profileSwitches = state.profileSwitches.map { it.originalCustomizedName },
                            selectedIndex = profileSwitchIndices[tabIndex],
                            onProfileSwitchSelected = { profileSwitchIndices[tabIndex] = it },
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }

            if (profileTypes[tabIndex] == ProfileType.MOTOL_DEFAULT || profileTypes[tabIndex] == ProfileType.DPV_DEFAULT) {
                Spacer(modifier = Modifier.height(16.dp))

                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        when {
                            state.isLoadingStats       -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = stringResource(CoreUiStrings.loading),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            state.tddStatsData != null -> {
                                state.tddStatsData?.let { data ->
                                    TddStatsCompose(tddStatsData = data)
                                }
                            }
                        }
                    }
                }
            }
        }
    )
}

/**
 * @see ProfileHelperCurrentPreview
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileHelperContent(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    profileTypes: List<ProfileType>,
    onProfileTypeChange: (Int, ProfileType) -> Unit,
    isCompareTabValid: Boolean,
    showCloneAction: Boolean,
    onCloneClick: () -> Unit,
    onBackClick: () -> Unit,
    focusManager: FocusManager,
    comparisonContent: @Composable () -> Unit,
    profileTabContent: @Composable (Int) -> Unit,
) {
    val tabTitles = listOf(
        stringResource(UiStrings.profile_tab_1),
        stringResource(UiStrings.profile_tab_2),
        stringResource(UiStrings.comparation)
    )

    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text((stringResourceOrNull(ElementType.PROFILE_HELPER.label()) ?: "")) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(CoreUiStrings.close))
                    }
                },
                actions = {}
            )
        },
        bottomBar = {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    onCloneClick()
                },
                enabled = showCloneAction,
                modifier = Modifier
                    .fillMaxWidth()
                    .bottomBarSafeArea()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    if (showCloneAction) stringResource(UiStrings.clone_label)
                    else stringResource(CoreUiStrings.ok)
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .clearFocusOnTap(focusManager)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
        ) {
            Surface(tonalElevation = 2.dp) {
                PrimaryTabRow(selectedTabIndex = selectedTab) {
                    tabTitles.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { onTabSelected(index) },
                            enabled = index != 2 || isCompareTabValid,
                            text = {
                                Text(
                                    text = title,
                                    color = if (index == 2 && !isCompareTabValid) MaterialTheme.colorScheme.error else LocalContentColor.current
                                )
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (selectedTab == 2) {
                comparisonContent()
            } else {
                // Profile type dropdown
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp)
                ) {
                    ProfileTypeDropdown(
                        selectedType = profileTypes[selectedTab],
                        onTypeSelected = { onProfileTypeChange(selectedTab, it) },
                        modifier = Modifier.padding(16.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                profileTabContent(selectedTab)
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileTypeDropdown(
    selectedType: ProfileType,
    onTypeSelected: (ProfileType) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    val profileTypeOptions = listOf(
        ProfileType.MOTOL_DEFAULT to stringResource(UiStrings.motol_default_profile),
        ProfileType.DPV_DEFAULT to stringResource(UiStrings.dpv_default_profile),
        ProfileType.CURRENT to stringResource(UiStrings.current_profile),
        ProfileType.AVAILABLE_PROFILE to stringResource(UiStrings.available_profile),
        ProfileType.PROFILE_SWITCH to stringResource(CoreUiStrings.careportal_profileswitch)
    )

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = getProfileTypeDisplayName(selectedType),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(UiStrings.profile_type)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            profileTypeOptions.forEach { (type, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        onTypeSelected(type)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun getProfileTypeDisplayName(type: ProfileType): String {
    return when (type) {
        ProfileType.MOTOL_DEFAULT     -> stringResource(UiStrings.motol_default_profile)
        ProfileType.DPV_DEFAULT       -> stringResource(UiStrings.dpv_default_profile)
        ProfileType.CURRENT           -> stringResource(UiStrings.current_profile)
        ProfileType.AVAILABLE_PROFILE -> stringResource(UiStrings.available_profile)
        ProfileType.PROFILE_SWITCH    -> stringResource(CoreUiStrings.careportal_profileswitch)
    }
}

/**
 * @see ProfileHelperMotolPreview
 * @see DefaultProfileContentPreview
 */
@Composable
fun DefaultProfileContent(
    age: Int, onAgeChange: (Int) -> Unit,
    weight: Double, onWeightChange: (Double) -> Unit,
    tdd: Double, onTddChange: (Double) -> Unit,
    pct: Double, onPctChange: (Double) -> Unit,
    showPct: Boolean, showWeight: Boolean, showTdd: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(text = stringResource(UiStrings.profile_parameters), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 16.dp))
        NumberInputRow(
            labelRef = UiStrings.age,
            value = age.toDouble(),
            onValueChange = { onAgeChange(it.toInt()) },
            valueRange = 1.0..99.0,
            step = 1.0,
            unitLabel = CoreUiStrings.units_years
        )
        if (showTdd) NumberInputRow(
            labelRef = CoreUiStrings.tdd_total,
            value = tdd,
            onValueChange = onTddChange,
            valueRange = 0.0..200.0,
            step = 1.0,
            unitLabel = CoreUiStrings.units_insulin
        )
        if (showWeight) NumberInputRow(
            labelRef = UiStrings.weight_label,
            value = weight,
            onValueChange = onWeightChange,
            valueRange = 0.0..150.0,
            step = 1.0,
            unitLabel = CoreUiStrings.units_kg
        )
        if (showPct) NumberInputRow(
            labelRef = UiStrings.basal_pct_from_tdd_label,
            value = pct,
            onValueChange = onPctChange,
            valueRange = 32.0..37.0,
            step = 1.0,
            unitLabel = CoreUiStrings.units_percent
        )
    }
}

/**
 * @see AvailableProfileContentPreview
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AvailableProfileContent(profiles: List<String>, selectedIndex: Int, onProfileSelected: (Int) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val selectedProfile = if (profiles.isNotEmpty() && selectedIndex < profiles.size) profiles[selectedIndex] else ""

    Column(modifier = modifier) {
        Text(text = stringResource(UiStrings.available_profiles), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = selectedProfile, onValueChange = {}, readOnly = true,
                label = { Text(stringResource(UiStrings.selected_profile)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                profiles.forEachIndexed { index, profile ->
                    DropdownMenuItem(text = { Text(profile) }, onClick = { onProfileSelected(index); expanded = false })
                }
            }
        }
    }
}

/**
 * @see ProfileSwitchContentPreview
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSwitchContent(profileSwitches: List<String>, selectedIndex: Int, onProfileSwitchSelected: (Int) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val selectedSwitch = if (profileSwitches.isNotEmpty() && selectedIndex < profileSwitches.size) profileSwitches[selectedIndex] else ""

    Column(modifier = modifier) {
        Text(text = stringResource(UiStrings.profile_switches), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = selectedSwitch, onValueChange = {}, readOnly = true,
                label = { Text(stringResource(CoreUiStrings.careportal_profileswitch)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                profileSwitches.forEachIndexed { index, profileSwitch ->
                    DropdownMenuItem(text = { Text(profileSwitch) }, onClick = { onProfileSwitchSelected(index); expanded = false })
                }
            }
        }
    }
}
