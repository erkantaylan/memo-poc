package com.erkantaylan.kitaplik.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.erkantaylan.kitaplik.catalog.LibraryItem
import com.erkantaylan.kitaplik.catalog.Shelf
import com.erkantaylan.kitaplik.catalog.formatBytes
import com.erkantaylan.kitaplik.ui.theme.Palette
import com.erkantaylan.kitaplik.upload.AddState
import com.erkantaylan.kitaplik.upload.NewBook
import com.erkantaylan.kitaplik.upload.Upload

/** Between choosing a file and sending it: what it is, and what adding it means. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun AddBookScreen(
    state: AddState,
    shelves: List<Shelf>,
    /** Null while signed in; otherwise what to show in place of the send button. */
    signIn: (@Composable () -> Unit)?,
    onChange: (AddState.Details) -> Unit,
    onSend: () -> Unit,
    onOpenExisting: (LibraryItem) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.bg)
            .imePadding()
            .semantics { testTagsAsResourceId = true }
            .verticalScroll(rememberScrollState())
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ScreenTitle("ADD A BOOK")
            Text(
                "Cancel",
                color = Palette.textDim,
                fontSize = 13.sp,
                modifier = Modifier
                    .testTagged("add:cancel")
                    .clickableNoRipple(onClose)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (state) {
                AddState.Closed -> Unit
                AddState.Reading -> Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                    CircularProgressIndicator(color = Palette.accent)
                }

                is AddState.Problem -> {
                    Text(state.message, color = Palette.danger, fontSize = 15.sp, lineHeight = 21.sp)
                    MainButton("Close", "add:close", onClick = onClose)
                }

                is AddState.AlreadyThere -> {
                    Text("This book is already in the library.", color = Palette.text, fontSize = 16.sp)
                    Text(state.item.title, color = Palette.textDim, fontSize = 14.sp, lineHeight = 20.sp)
                    MainButton("Open it", "add:open") { onOpenExisting(state.item) }
                }

                is AddState.Details -> Details(state, shelves, signIn, onChange, onSend)
            }
        }
    }
}

@Composable
private fun Details(
    state: AddState.Details,
    shelves: List<Shelf>,
    signIn: (@Composable () -> Unit)?,
    onChange: (AddState.Details) -> Unit,
    onSend: () -> Unit,
) {
    Text(
        "${state.outgoing.filename} · ${formatBytes(state.outgoing.file.length())}",
        color = Palette.textDim,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    )
    Field("Title", state.title, "add:title") { onChange(state.copy(title = it)) }
    Field("Author", state.author, "add:author") { onChange(state.copy(author = it)) }
    if (shelves.isNotEmpty()) {
        ShelfPicker(shelves, state.shelf) { onChange(state.copy(shelf = it)) }
    }
    Text(
        "Everyone who uses the library will see this book. Once added, it cannot be changed or deleted from the app.",
        color = Palette.text,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    )
    if (signIn != null) signIn()
    else MainButton("Add to the library", "add:send", enabled = state.title.isNotBlank(), onClick = onSend)
}

@Composable
private fun Field(label: String, value: String, tag: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = Palette.textDim, fontSize = 12.5.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            textStyle = TextStyle(color = Palette.text, fontSize = 15.sp, lineHeight = 21.sp),
            cursorBrush = SolidColor(Palette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .testTagged(tag)
                .clip(RoundedCornerShape(8.dp))
                .background(Palette.panel)
                .border(1.dp, Palette.border, RoundedCornerShape(8.dp))
                .padding(12.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShelfPicker(shelves: List<Shelf>, chosen: String, onChoose: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Shelf (optional)", color = Palette.textDim, fontSize = 12.5.sp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            shelves.forEach { shelf ->
                val selected = shelf.key == chosen
                Text(
                    shelf.name,
                    color = if (selected) Palette.bg else Palette.text,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .testTagged("shelf:${shelf.key}")
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (selected) Palette.accent else Palette.panel)
                        .border(1.dp, if (selected) Palette.accent else Palette.border, RoundedCornerShape(6.dp))
                        .clickable { onChoose(if (selected) "" else shelf.key) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** Books on their way, above the list, until the person has seen how it went. */
@Composable
fun UploadStrip(
    uploads: List<Upload>,
    onOpen: (bookId: String) -> Unit,
    onAgain: (NewBook) -> Unit,
    onClearFinished: () -> Unit,
) {
    uploads.forEach { upload ->
        when (upload) {
            is Upload.Waiting -> Banner("Waiting for a connection to add \"${upload.title}\".")
            is Upload.Sending -> {
                Banner(
                    if (upload.fraction < 1f) "Adding \"${upload.title}\": ${(upload.fraction * 100).toInt()}%"
                    else "The library is checking \"${upload.title}\"."
                )
                LinearProgressIndicator(
                    progress = { upload.fraction },
                    color = Palette.accent,
                    trackColor = Palette.panel2,
                    drawStopIndicator = {},
                    gapSize = 0.dp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            is Upload.Added -> Banner(
                if (upload.alreadyThere) "\"${upload.title}\" was already in the library."
                else "\"${upload.title}\" is in the library.",
                action = "Open",
                tag = "upload:open",
            ) { onOpen(upload.bookId) }
            is Upload.Failed -> Banner(
                "\"${upload.title}\" was not added. ${upload.reason}",
                action = if (upload.again != null) "Try again" else null,
                tag = "upload:again",
            ) { upload.again?.let(onAgain) }
        }
    }
    if (uploads.any { it is Upload.Added || it is Upload.Failed }) {
        Text(
            "Clear",
            color = Palette.textDim,
            fontSize = 12.sp,
            modifier = Modifier
                .testTagged("upload:clear")
                .clickableNoRipple(onClearFinished)
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        )
    }
}
