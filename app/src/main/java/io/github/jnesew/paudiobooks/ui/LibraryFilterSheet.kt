package io.github.jnesew.paudiobooks.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import io.github.jnesew.paudiobooks.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryFilterSheet(
    selection: FacetSelection, options: Map<LibraryFacet, List<LibraryFacetOption>>,
    matchingBooks: Int, onDismiss: () -> Unit,
    onToggle: (LibraryFacet, String) -> Unit, onClear: () -> Unit
) {
    val fields = options.keys.toList()
    var current by rememberSaveable { mutableStateOf(LibraryFacet.GENRE) }
    val tab = fields.indexOf(current).coerceAtLeast(0)
    val field = fields[tab]
    val selected = selection[field]
    val queries = LibraryFacet.entries.associateWith { rememberSaveable { mutableStateOf("") } }
    val lists = LibraryFacet.entries.associateWith { rememberLazyListState() }
    var query by queries.getValue(field)
    val missing = stringResource(when (field) {
        LibraryFacet.GENRE -> R.string.no_genre
        LibraryFacet.AUTHOR -> R.string.no_author
        else -> R.string.catalog_unknown
    })
    val choices = options.getValue(field).map {
        it.copy(label = it.label?.let { label -> catalogLabel(field, label) } ?: missing)
    }.filter { librarySearchKey(it.label.orEmpty()).contains(librarySearchKey(query)) }
    val title = stringResource(R.string.library_filters)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState,
        modifier = Modifier.semantics { paneTitle = title },
        contentWindowInsets = { WindowInsets.safeDrawing }) {
        // Size the content, not the sheet's anchor/offset layout. The modal
        // then measures the panel at its natural height and docks it at the bottom.
        BoxWithConstraints(Modifier.fillMaxWidth().fillMaxHeight(.86f)) {
            // Keep the tabs and Close reachable even above a large landscape keyboard.
            val compact = maxHeight < 400.dp
            Column(Modifier.fillMaxSize()) {
                if (!compact) FilterSheetHeader(matchingBooks, onClear, onDismiss)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val tabs: @Composable () -> Unit = {
                        fields.forEachIndexed { index, item ->
                            val count = selection[item].size
                            val label = when (item) {
                                LibraryFacet.GENRE -> R.string.filter_genres
                                LibraryFacet.AUTHOR -> R.string.filter_authors
                                LibraryFacet.LANGUAGE -> R.string.catalog_language
                                LibraryFacet.ABRIDGEMENT -> R.string.catalog_abridgement
                            }
                            Tab(selected = tab == index, onClick = { current = item }, text = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(stringResource(label))
                                    if (count > 0) Badge(containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer) { Text(stringResource(R.string.count_value, count)) }
                                }
                            })
                        }
                    }
                    if (fields.size == 2) {
                        PrimaryTabRow(selectedTabIndex = tab, modifier = Modifier.weight(1f), tabs = tabs)
                    } else {
                        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp,
                            modifier = Modifier.weight(1f), tabs = tabs)
                    }
                    if (compact) IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                }
                if (!compact) FacetSearch(field, query) { query = it }
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = lists.getValue(field),
                    contentPadding = PaddingValues(bottom = 16.dp)) {
                    if (compact) item(key = "search") {
                        FilterSheetHeader(matchingBooks, onClear, null)
                        FacetSearch(field, query) { query = it }
                    }
                    if (choices.isEmpty()) item { Text(stringResource(R.string.no_matches), Modifier.padding(24.dp)) }
                    items(choices, key = { it.key }) { option ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .toggleable(option.key in selected, role = Role.Checkbox, onValueChange = { onToggle(field, option.key) })
                            .padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Checkbox(checked = option.key in selected, onCheckedChange = null)
                            Text(option.label ?: missing, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.count_value, option.count), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterSheetHeader(matchingBooks: Int, onClear: () -> Unit, onDismiss: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.library_filters), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Text(pluralStringResource(R.plurals.library_book_count, matchingBooks, matchingBooks),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content))
        }
        TextButton(onClick = onClear) { Text(stringResource(R.string.clear_library_filters)) }
        if (onDismiss != null) IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
    }
}

@Composable
private fun FacetSearch(field: LibraryFacet, query: String, onQuery: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(when (field) {
            LibraryFacet.GENRE -> R.string.genres_match_any
            LibraryFacet.AUTHOR -> R.string.authors_match_any
            else -> R.string.catalog_match_any
        }),
            style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(query, { onQuery(it.take(512)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(when (field) {
                LibraryFacet.GENRE -> R.string.find_genre
                LibraryFacet.AUTHOR -> R.string.find_author
                else -> R.string.catalog_find
            })) })
    }
}

@Composable
internal fun catalogLabel(field: LibraryFacet, value: String): String = when (field) {
    LibraryFacet.LANGUAGE -> java.util.Locale.forLanguageTag(value)
        .getDisplayLanguage(androidx.compose.ui.platform.LocalConfiguration.current.locales[0]).ifBlank { value }
    LibraryFacet.ABRIDGEMENT -> when (value) {
        "abridged" -> stringResource(R.string.catalog_abridged)
        "unabridged" -> stringResource(R.string.catalog_unabridged)
        else -> value
    }
    else -> value
}
