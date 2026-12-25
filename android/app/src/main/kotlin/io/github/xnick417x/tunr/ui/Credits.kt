package io.github.xnick417x.tunr.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.engine.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
private data class Work(val name: String, val license: String, val link: String? = null, val texts: List<Int> = emptyList())

@Serializable
private data class Works(val items: List<Work>, val texts: List<String>)

// Everything open source in the app, with its license; "licenses.py" writes the list.
@Composable
fun CreditsScreen() {
    val context = LocalContext.current
    var all by remember { mutableStateOf<Works?>(null) }
    LaunchedEffect(Unit) {
        all = withContext(Dispatchers.IO) { json.decodeFromString(Works.serializer(), context.assets.open("licenses.json").bufferedReader().readText()) }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current) {
        item { TopLine(stringResource(R.string.open_source)) }
        val works = all
        if (works == null) item { Waiting() } else items(works.items) { w ->
            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).tap { Sheets.show { LicenseSheet(w, works.texts) } }.padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    T(w.name, size = 14.5.sp, weight = FontWeight.Medium)
                    T(w.license, Modifier.padding(top = 2.dp), size = 12.sp, color = Ink.dim)
                }
                Icon(Glyph.ChevronRight, size = 16.dp, color = Ink.faint)
            }
        }
    }
}

@Composable
private fun LicenseSheet(w: Work, texts: List<String>) = Sheet(w.name, scroll = false) {
    val context = LocalContext.current
    w.link?.let { url -> MenuRow(Glyph.Globe, stringResource(R.string.settings_open_in_browser)) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } } }
    // Long texts are laid out a paragraph at a time.
    val parts = remember(w) { w.texts.flatMap { texts[it].split("\n\n") + "" }.ifEmpty { listOf(w.license) } }
    LazyColumn(Modifier.heightIn(max = sheetRoom()).padding(horizontal = 20.dp)) {
        items(parts) { T(it, Modifier.padding(bottom = 9.dp), size = 11.5.sp, color = Ink.dim, lines = 1000, height = 15.5.sp) }
    }
}
