package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.play.Sources
import io.github.xnick417x.tunr.sources.AddError
import io.github.xnick417x.tunr.sources.SourceNotAdded
import io.github.xnick417x.tunr.sources.UserSource
import kotlinx.coroutines.launch

@Composable
fun SourcesSheet(): Unit = Sheet(stringResource(R.string.settings_sources)) {
    val list = Sources.list
    var address by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    fun add() {
        if (address.isBlank() || asking) return
        asking = true
        problem = null
        scope.launch {
            try {
                val found = Sources.finder.check(address, list)
                Sheets.show { AddSource(found) }
            } catch (e: SourceNotAdded) {
                problem = said(e.why)
            }
            asking = false
        }
    }
    T(stringResource(if (list.isEmpty()) R.string.settings_sources_empty else R.string.settings_sources_note), Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp), size = 13.sp, color = Ink.dim, lines = 5, height = 17.sp)
    list.forEachIndexed { i, s ->
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(s.name, weight = FontWeight.Medium)
                T(s.host, size = 12.5.sp, color = Ink.dim)
            }
            if (i > 0) IconButton(Glyph.ChevronUp, stringResource(R.string.move_up)) { change { l -> l.toMutableList().apply { add(i - 1, removeAt(i)) } } }
            IconButton(Glyph.Trash2, stringResource(R.string.ui_remove)) { change { l -> l - s } }
            Box(Modifier.toggleable(s.enabled, null, Press, role = Role.Switch) { on -> change { l -> l.map { if (it.url == s.url) it.copy(enabled = on) else it } } }.semantics { contentDescription = s.name }) { Switch(s.enabled) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Field(address, stringResource(R.string.settings_source_address), onDone = ::add) {
                address = it
                problem = null
            }
        }
        Pill(if (asking) "…" else stringResource(R.string.settings_source_add), bright = true, onTap = ::add)
    }
    problem?.let { T(stringResource(it), Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp), size = 13.sp, color = LocalAccent.current, lines = 4, height = 17.sp) }
    if (list.isNotEmpty()) {
        Toggle(stringResource(R.string.sources_mobile), stringResource(R.string.sources_mobile_desc), Prefs.sourcesMobile) { Prefs.sourcesMobile = it }
        Toggle(stringResource(R.string.settings_sources_downloads), stringResource(R.string.sources_downloads_desc), Prefs.sourcesDownload) { Prefs.sourcesDownload = it }
    }
}

private fun change(edit: (List<UserSource>) -> List<UserSource>) {
    if (!Sources.change(edit)) Toasts.show(App.text(R.string.sources_not_saved))
}

private fun said(e: AddError) = when (e) {
    AddError.BadAddress -> R.string.settings_source_bad_address
    AddError.Insecure -> R.string.settings_source_insecure
    AddError.Unreachable -> R.string.settings_source_unreachable
    AddError.NotASource -> R.string.settings_source_not_a_source
    AddError.NoSearch -> R.string.settings_source_no_search
    AddError.Declined -> R.string.settings_source_declined
    AddError.AlreadyAdded -> R.string.settings_source_already_added
}

// Says what the source gets to know before it's asked for any song.
@Composable
private fun AddSource(s: UserSource): Unit = Sheet(stringResource(R.string.dialog_add_source_title)) {
    T(stringResource(R.string.dialog_add_source_body, s.name, s.host), Modifier.padding(horizontal = 20.dp), size = 14.sp, color = Ink.dim, lines = 14, height = 19.sp)
    Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(10.dp)) {
        Pill(stringResource(R.string.ui_cancel), Modifier.weight(1f)) { Sheets.show { SourcesSheet() } }
        Pill(stringResource(R.string.dialog_add_source), Modifier.weight(1f), bright = true) {
            change { it + s }
            Sheets.show { SourcesSheet() }
        }
    }
}
