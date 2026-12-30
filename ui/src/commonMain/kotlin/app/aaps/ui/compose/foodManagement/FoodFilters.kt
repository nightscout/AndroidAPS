package app.aaps.ui.compose.foodManagement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.ui.CoreUiStrings
import app.aaps.ui.UiStrings

/** A filter on a category or a subcategory of a food or a dish. */
sealed interface GroupFilter {

    /** No filter. */
    data object All : GroupFilter

    /** Only the items that have no value, so they can be found and sorted out. */
    data object None : GroupFilter

    data class Named(val name: String) : GroupFilter

    /** True when an item with this category (or subcategory) passes the filter. */
    fun matches(value: String?): Boolean = when (this) {
        All      -> true
        None     -> value.isNullOrBlank()
        is Named -> value == name
    }
}

/**
 * The choices of one filter list, besides "All".
 *
 * @param names the values used, sorted
 * @param hasNone true when "None" is a useful choice: some items have no value, and others have one
 */
data class GroupChoices(val names: List<String> = emptyList(), val hasNone: Boolean = false) {

    companion object {

        fun of(values: List<String?>): GroupChoices {
            val names = values.mapNotNull { it?.trim()?.takeIf { v -> v.isNotEmpty() } }.distinct().sortedBy { nameSortKey(it) }
            return GroupChoices(names, hasNone = names.isNotEmpty() && values.any { it.isNullOrBlank() })
        }
    }
}

private const val ACCENTED = "àáâãäåāăąçćčďèéêëēėęěìíîïīįłñńňòóôõöøōőřśšşťùúûüūůűųýÿźżž"
private const val PLAIN = "aaaaaaaaacccdeeeeeeeeiiiiiilnnnoooooooorssstuuuuuuuuyyzzz"

/**
 * The key to sort names from A to Z: case and accents do not count, so "Écrasé" comes with the "E"
 * and not after "Z". Kept in common code, where no collator is available.
 */
fun nameSortKey(name: String): String = buildString(name.length) {
    name.lowercase().forEach { c ->
        when (c) {
            'æ'  -> append("ae")
            'œ'  -> append("oe")
            'ß'  -> append("ss")
            else -> ACCENTED.indexOf(c).let { i -> append(if (i >= 0) PLAIN[i] else c) }
        }
    }
}

/**
 * The filters at the top of a list: the category on the left, the subcategory on the right, both
 * with a fixed width, so many groups do not take room from the list. A list is not shown when no
 * item uses it. With [sortByName], a button on the right switches between the newest first and A to Z.
 * With [favoritesOnly], a star on the left shows only the favorites, or all the items again.
 */
@Composable
internal fun GroupFilterRow(
    categories: GroupChoices,
    subCategories: GroupChoices,
    category: GroupFilter,
    subCategory: GroupFilter,
    onCategory: (GroupFilter) -> Unit,
    onSubCategory: (GroupFilter) -> Unit,
    sortByName: Boolean? = null,
    onSortByName: (Boolean) -> Unit = {},
    favoritesOnly: Boolean? = null,
    onFavoritesOnly: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val showCategory = categories.names.isNotEmpty() || category != GroupFilter.All
    val showSubCategory = showCategory && (subCategories.names.isNotEmpty() || subCategory != GroupFilter.All)
    if (!showCategory && sortByName == null && favoritesOnly == null) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = AapsSpacing.extraLarge),
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (favoritesOnly != null) FavoriteStar(
            favorite = favoritesOnly,
            label = stringResource(UiStrings.food_filter_favorites),
            onToggle = onFavoritesOnly,
        )
        if (showCategory) GroupFilterField(
            label = stringResource(CoreUiStrings.category),
            choices = categories,
            selected = category,
            onSelect = onCategory,
            modifier = Modifier.weight(1f)
        )
        if (showSubCategory) GroupFilterField(
            label = stringResource(CoreUiStrings.subcategory),
            choices = subCategories,
            selected = subCategory,
            onSelect = onSubCategory,
            modifier = Modifier.weight(1f)
        )
        // The lists keep their width when one of them is not shown.
        else Spacer(Modifier.weight(1f))
        if (sortByName != null) {
            val sortLabel = stringResource(if (sortByName) UiStrings.food_sort_name else UiStrings.food_sort_recent)
            val sortDescription = stringResource(UiStrings.food_sort_description, sortLabel)
            // Small side margins: on a 360 dp wide phone the two lists need the room.
            TextButton(
                onClick = { onSortByName(!sortByName) },
                contentPadding = PaddingValues(horizontal = AapsSpacing.small),
                modifier = Modifier.semantics { contentDescription = sortDescription }
            ) {
                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(AapsSpacing.small))
                Text(sortLabel)
            }
        }
    }
}

/**
 * A star that can be switched on and off: filled when [favorite]. A screen reader says [label] and
 * whether it is on.
 */
@Composable
internal fun FavoriteStar(favorite: Boolean, label: String, onToggle: (Boolean) -> Unit) {
    IconToggleButton(
        checked = favorite,
        onCheckedChange = onToggle,
        modifier = Modifier.size(AapsSpacing.compactIconButtonSize).semantics { contentDescription = label }
    ) {
        Icon(
            imageVector = if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
            contentDescription = null,
            modifier = Modifier.size(AapsSpacing.chipIconSize),
            tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** A list to pick "All", one of the values, or "None" (last). It cannot be typed in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupFilterField(label: String, choices: GroupChoices, selected: GroupFilter, onSelect: (GroupFilter) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    // The list cannot be typed in: once a choice is made it gives the focus back, so it is not
    // shown as the active field.
    val focusManager = LocalFocusManager.current
    val all = stringResource(UiStrings.food_filter_all)
    val none = stringResource(UiStrings.food_filter_none)
    val options = buildList {
        add(GroupFilter.All to all)
        choices.names.forEach { add(GroupFilter.Named(it) to it) }
        if (choices.hasNone || selected == GroupFilter.None) add(GroupFilter.None to none)
    }
    val text = when (selected) {
        GroupFilter.All      -> all
        GroupFilter.None     -> none
        is GroupFilter.Named -> selected.name
    }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        CompactTextField(
            value = text,
            onValueChange = {},
            readOnly = true,
            label = label,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false; focusManager.clearFocus() }) {
            options.forEach { (filter, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = { onSelect(filter); expanded = false; focusManager.clearFocus() },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                )
            }
        }
    }
}
