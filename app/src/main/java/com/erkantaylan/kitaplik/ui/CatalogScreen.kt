package com.erkantaylan.kitaplik.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import com.erkantaylan.kitaplik.catalog.ItemKind
import com.erkantaylan.kitaplik.catalog.LibraryItem
import com.erkantaylan.kitaplik.catalog.formatBytes
import com.erkantaylan.kitaplik.download.DownloadState
import com.erkantaylan.kitaplik.open.ExternalOpener
import com.erkantaylan.kitaplik.ui.theme.Palette
import com.erkantaylan.kitaplik.ui.theme.formatColor
import com.erkantaylan.kitaplik.ui.theme.formatTextColor

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CatalogScreen(
    viewModel: CatalogViewModel,
    title: String = "KİTAPLIK",
    onlyDownloaded: Boolean = false,
    onOpen: (LibraryItem) -> Unit = {},
    /** Null where adding is not on offer: signed out, or reading from the dev server. */
    onAdd: (() -> Unit)? = null,
    /** Shown in place of the list, for a tab that has nothing to say without signing in. */
    instead: (@Composable () -> Unit)? = null,
    /** News above the list: a sign-in that ended, books being added. */
    notices: @Composable () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // "On device" is the same catalog narrowed to what has actually been
    // downloaded, so both tabs share one view model and one download state.
    val sections = remember(state.sections, state.downloads, onlyDownloaded) {
        if (!onlyDownloaded) state.sections
        else state.sections
            .map { s -> s.copy(items = s.items.filter {
                state.downloadStateOf(it) is DownloadState.Done }) }
            .filter { it.items.isNotEmpty() }
    }.let { all ->
        // What only this phone has is not in the library, so not on its shelves.
        if (onlyDownloaded) all
        else all.map { s -> s.copy(items = s.items.filterNot { it.onlyHere }) }
            .filter { it.items.isNotEmpty() }
    }
    // Deleting the only copy there is deserves a question; the rest can be
    // downloaded again.
    var deleting by remember { mutableStateOf<LibraryItem?>(null) }

    // Nested below the shell's handler, so it runs first: back undoes the
    // search or the filter before it walks the tabs back.
    BackHandler(enabled = state.query.isNotEmpty() || state.formatFilter != null) {
        viewModel.clearFilters()
    }

    val shown = sections.sumOf { it.items.size }
    val shownBytes = sections.sumOf { s -> s.items.sumOf { it.bytes } }

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.bg)
            .semantics { testTagsAsResourceId = true }
    ) {
        Header(
            title = title,
            shown = shown,
            total = when {
                instead != null -> null
                onlyDownloaded -> shown
                else -> state.catalog?.items?.count { !it.onlyHere }
            },
            totalBytes = shownBytes,
            onRefresh = viewModel::refresh,
            onAdd = onAdd,
        )

        if (instead != null) {
            Centre(instead)
            return@Column
        }

        notices()

        // An old list is still worth having; it only has to say so. Outside the
        // list, which would keep its place and leave this above the top edge.
        if (state.catalog != null && state.error != null && !onlyDownloaded) {
            Banner("${state.error} This is the last list the phone has.",
                   action = "Try again", tag = "retry", onAction = viewModel::refresh)
        }

        SearchField(value = state.query, onValueChange = viewModel::onQueryChange)

        if (state.availableFormats.isNotEmpty()) {
            FormatFilterRow(
                formats = state.availableFormats,
                active = state.formatFilter,
                onToggle = viewModel::onFormatFilterToggle,
            )
        }

        when {
            state.loading -> Centre { CircularProgressIndicator(color = Palette.accent) }

            state.catalog == null && state.error != null ->
                Centre { ErrorPanel(state.error!!, viewModel::refresh) }

            sections.isEmpty() && state.error == null -> Centre {
                Text(
                    when {
                        state.query.isNotBlank() || state.formatFilter != null -> "Nothing matches."
                        onlyDownloaded -> "Nothing on this phone yet."
                        else -> "The library is empty."
                    },
                    color = Palette.text,
                    fontSize = 13.sp,
                )
            }

            else -> PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = viewModel::refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    sections.forEach { section ->
                        item(key = "header-${section.category}") {
                            SectionHeader(section.category)
                        }
                        items(section.items, key = { it.id }) { item ->
                            ItemRow(
                                item = item,
                                downloadState = state.downloadStateOf(item),
                                onTap = {
                                    onItemTap(context, viewModel, item,
                                              state.downloadStateOf(item), onOpen)
                                },
                                onLongPress = {
                                    if (item.onlyHere) deleting = item else viewModel.delete(item)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = Palette.panel,
            title = { Text("Delete this book?", color = Palette.text) },
            text = {
                Text(
                    "\"${item.title}\" is only on this phone. The library does not have it, " +
                        "so it cannot be downloaded again.",
                    color = Palette.text,
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.delete(item); deleting = null }) {
                    Text("Delete", color = Palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Keep", color = Palette.accent) }
            },
        )
    }
}

@Composable
private fun Header(
    title: String,
    shown: Int,
    total: Int?,
    totalBytes: Long,
    onRefresh: () -> Unit,
    onAdd: (() -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = Palette.textDim,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp,
            modifier = Modifier.weight(1f),
        )
        if (onAdd != null) {
            Text(
                "+ Add",
                color = Palette.accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .testTag("add_book")
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { onAdd() }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        if (total != null) {
            val count = if (shown == total) "$total" else "$shown/$total"
            Text(
                "$count · ${formatBytes(totalBytes)}  ↻",
                color = Palette.textDim,
                fontSize = 12.sp,
                modifier = Modifier
                    .testTag("refresh")
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { onRefresh() }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.panel)
            .border(1.dp, Palette.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        if (value.isEmpty()) {
            Text("Search title, author or shelf", color = Palette.textDim, fontSize = 14.sp)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = Palette.text, fontSize = 14.sp),
            cursorBrush = SolidColor(Palette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search"),
        )
    }
}

@Composable
private fun FormatFilterRow(
    formats: List<String>,
    active: String?,
    onToggle: (String) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        formats.forEach { format ->
            val selected = active == format
            val kind = ItemKind.of(format)
            Text(
                kind.label,
                color = if (selected) Palette.text else Palette.textDim,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                modifier = Modifier
                    .testTag("filter:$format")
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) formatColor(format) else Palette.panel)
                    .border(
                        1.dp,
                        if (selected) formatColor(format) else Palette.border,
                        RoundedCornerShape(6.dp),
                    )
                    .clickable { onToggle(format) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun SectionHeader(category: String) {
    Text(
        category.replace('-', ' ').uppercase(),
        color = Palette.accent,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.2.sp,
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.bg)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/**
 * Tap does whatever the item needs next: download it, cancel an in-flight
 * download, or open a finished one. Long press deletes the local copy.
 */
private fun onItemTap(
    context: android.content.Context,
    viewModel: CatalogViewModel,
    item: LibraryItem,
    downloadState: DownloadState,
    onOpen: (LibraryItem) -> Unit,
) {
    when (downloadState) {
        is DownloadState.InProgress -> viewModel.cancel(item)
        is DownloadState.Absent, is DownloadState.Failed -> viewModel.download(item)
        is DownloadState.Done -> when (item.kind) {
            ItemKind.PDF -> {
                val result = ExternalOpener.open(context, item, viewModel.fileFor(item))
                if (result is ExternalOpener.Result.NoHandler) {
                    Toast.makeText(
                        context,
                        "No app installed that opens ${result.mimeType}",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            // EPUB and markdown are read in the app.
            ItemKind.EPUB, ItemKind.MARKDOWN -> onOpen(item)

            else -> Toast.makeText(
                context, "Cannot open a ${item.kind.label} file", Toast.LENGTH_SHORT
            ).show()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(
    item: LibraryItem,
    downloadState: DownloadState,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp)
            .testTag("item:${item.id}")
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.panel)
            .border(1.dp, Palette.border, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .padding(12.dp),
    ) {
        // The title gets the full width and is never truncated.
        Text(
            item.title,
            color = Palette.text,
            fontSize = 15.sp,
            lineHeight = 21.sp,
        )
        if (item.author.isNotBlank()) {
            Text(
                if (item.year.isNotBlank()) "${item.author} · ${item.year}" else item.author,
                color = Palette.textDim,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        MetaRow(item, downloadState)

        if (downloadState is DownloadState.InProgress) {
            LinearProgressIndicator(
                progress = { downloadState.fraction },
                color = Palette.accent,
                trackColor = Palette.panel2,
                drawStopIndicator = {},
                gapSize = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
        }
    }
}

/**
 * Secondary line under the title: format, size, and whatever else earns a
 * place later (downloaded state, progress, date added). Each field is its own
 * composable separated by a dot, so adding one is a single line.
 */
@Composable
private fun MetaRow(item: LibraryItem, downloadState: DownloadState) {
    Row(
        Modifier.padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            item.kind.label,
            color = formatTextColor(item.format),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp,
        )
        MetaSeparator()
        Text(
            formatBytes(item.bytes),
            color = Palette.textDim,
            fontSize = 11.sp,
        )
        when (downloadState) {
            is DownloadState.Absent -> Unit
            is DownloadState.InProgress -> {
                MetaSeparator()
                Text(
                    "${(downloadState.fraction * 100).toInt()}% · tap to cancel",
                    color = Palette.accent,
                    fontSize = 11.sp,
                )
            }
            is DownloadState.Done -> {
                MetaSeparator()
                Text(
                    "on device · tap to " +
                        if (item.kind == ItemKind.PDF) "open externally" else "read",
                    color = Palette.epubText,
                    fontSize = 11.sp,
                )
            }
            is DownloadState.Failed -> {
                MetaSeparator()
                Text(
                    downloadState.message,
                    color = Palette.danger,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun MetaSeparator() {
    Text(
        "·",
        color = Palette.textDim,
        fontSize = 11.sp,
        modifier = Modifier.padding(horizontal = 6.dp),
    )
}

@Composable
private fun ErrorPanel(message: String, onRetry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "Cannot reach the library",
            color = Palette.danger,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            message,
            color = Palette.text,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )
        MainButton("Try again", "retry", onClick = onRetry)
    }
}

@Composable
private fun Centre(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}
