package com.erkantaylan.kitaplik.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.erkantaylan.kitaplik.auth.Account
import com.erkantaylan.kitaplik.catalog.formatBytes
import com.erkantaylan.kitaplik.download.DownloadState
import com.erkantaylan.kitaplik.ui.theme.Palette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(
    viewModel: CatalogViewModel,
    sourceLabel: String,
    account: Account,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    /** Null where the dev server is not on offer, which is every release build. */
    devServer: Boolean?,
    onDevServer: (Boolean) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val items = state.catalog?.items.orEmpty()
    val downloaded = items.filter { state.downloadStateOf(it) is DownloadState.Done }

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.bg)
            .semantics { testTagsAsResourceId = true }
            .verticalScroll(rememberScrollState())
    ) {
        ScreenTitle("SETTINGS")

        SectionLabel("Account")
        Panel {
            when (account) {
                is Account.SignedIn -> {
                    Field("Signed in as", account.name.ifBlank { "…" })
                    Note("The app can reach the library and nothing else on your account.")
                    Action("Sign out", "sign_out", Palette.danger, onSignOut)
                }
                Account.Ended -> {
                    Note("Your sign-in has ended.")
                    Action("Sign in", "sign_in", Palette.accent, onSignIn)
                }
                Account.SignedOut -> {
                    Note("Not signed in. Books on this phone can still be read.")
                    Action("Sign in", "sign_in", Palette.accent, onSignIn)
                }
            }
        }

        SectionLabel("Library")
        Panel {
            Field("Source", sourceLabel)
            Field("Books in the list", if (state.catalog == null) "—" else items.count { !it.onlyHere }.toString())
            Field("On this phone", "${downloaded.size} · ${formatBytes(downloaded.sumOf { it.bytes })}")
            Field("List updated", state.catalog?.generatedAt?.let(::formatInstant) ?: "—")
        }

        if (devServer != null) {
            SectionLabel("Development")
            Panel {
                Note("Reads a library served from the workstation in place of the site.")
                Action(
                    if (devServer) "Use the site" else "Use the dev server",
                    "use_dev_server", Palette.accent,
                ) { onDevServer(!devServer) }
            }
        }
    }
}

private fun formatInstant(text: String): String = runCatching {
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault()).format(Instant.parse(text))
}.getOrDefault("—")

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.panel)
            .border(1.dp, Palette.border, RoundedCornerShape(10.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) { content() }
}

@Composable
private fun Note(text: String) {
    Text(text, color = Palette.textDim, fontSize = 12.5.sp, lineHeight = 18.sp)
}

@Composable
private fun Action(label: String, tag: String, color: Color, onClick: () -> Unit) {
    Text(
        label,
        color = color,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .testTagged(tag)
            .clickableNoRipple(onClick)
            .padding(top = 14.dp, bottom = 4.dp),
    )
}

@Composable
private fun Field(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = Palette.textDim, fontSize = 13.sp)
        Text(value, color = Palette.text, fontSize = 13.sp)
    }
}
