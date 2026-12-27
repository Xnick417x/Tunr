package io.github.xnick417x.tunr.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Lyrics
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.play.Lyric
import io.github.xnick417x.tunr.play.Playback
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MOST = 2 shl 20

// UTF-8, or UTF-16 when the file starts with its mark. Null: it isn't text.
fun decoded(b: ByteArray): String? {
    val mark = b.take(2).map { it.toInt() and 0xFF }
    val set = if (mark == listOf(0xFF, 0xFE) || mark == listOf(0xFE, 0xFF)) Charsets.UTF_16 else Charsets.UTF_8
    return try {
        set.newDecoder().decode(ByteBuffer.wrap(b)).toString().takeIf { '\u0000' !in it }
    } catch (e: CharacterCodingException) {
        null
    }
}

// No more of a file than says that it's too long.
private fun start(from: java.io.InputStream): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val some = ByteArray(1 shl 16)
    while (out.size() <= MOST) out.write(some, 0, from.read(some).takeIf { it >= 0 } ?: break)
    return out.toByteArray()
}

@Composable
fun FindLyrics() = Sheet(stringResource(R.string.dialog_lyrics_title)) {
    val t = Playback.track ?: return@Sheet
    val (context, resources, scope) = Triple(LocalContext.current, LocalResources.current, rememberCoroutineScope())
    var song by remember { mutableStateOf(t.title) }
    var artist by remember { mutableStateOf(t.artists.firstOrNull()?.name.orEmpty()) }
    var found by remember { mutableStateOf<List<Lyrics>?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun take(l: Lyrics) {
        Sheets.close()
        if (Playback.track?.id == t.id) Lyric.use(l)
    }
    fun search() {
        if (busy || song.isBlank()) return
        busy = true
        act {
            try {
                found = Lyric.find(t, song.trim(), artist.trim())
            } finally {
                busy = false
            }
        }
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { at: Uri? ->
        if (at != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(at)?.use(::start) }.getOrNull() }
            val text = bytes?.takeIf { it.size <= MOST }?.let(::decoded)
            when {
                bytes == null -> Toasts.show(resources.getString(R.string.went_wrong))
                bytes.size > MOST -> Toasts.show(resources.getString(R.string.dialog_lyrics_import_too_large, "2"))
                text == null -> Toasts.show(resources.getString(R.string.dialog_lyrics_import_not_utf8))
                else -> act { Lyric.read(text)?.let(::take) ?: Toasts.show(resources.getString(R.string.dialog_lyrics_import_empty)) }
            }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        Field(song, stringResource(R.string.dialog_lyrics_field_title), onDone = ::search) { song = it }
        Field(artist, stringResource(R.string.dialog_lyrics_field_artist), onDone = ::search) { artist = it }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(10.dp)) {
            Pill(stringResource(R.string.dialog_lyrics_import), Modifier.weight(1f)) { runCatching { file.launch(arrayOf("*/*")) } }
            Pill(stringResource(if (busy) R.string.dialog_lyrics_searching else R.string.dialog_lyrics_search), Modifier.weight(1f), bright = true) { search() }
        }
    }
    val sync = mapOf("Word" to R.string.player_sync_word, "Line" to R.string.player_sync_line)
    found?.forEach { l ->
        MenuRow(Glyph.MicVocal, l.lines.firstOrNull { it.text.isNotBlank() }?.text ?: l.provider, detail = "${l.provider} • ${stringResource(sync[l.sync] ?: R.string.player_sync_none)}") { take(l) }
    }
    if (found?.isEmpty() == true) T(stringResource(R.string.dialog_lyrics_no_results), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = Ink.dim, lines = 4, height = 19.sp)
}

@Composable
fun PickBar(modifier: Modifier, lines: List<String>) = Row(modifier.padding(bottom = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    val context = LocalContext.current
    val copied = stringResource(R.string.player_lyrics_copied)
    if (lines.isEmpty()) {
        Pill(stringResource(R.string.pick_lines, "${Picking.MOST}"), bright = true, small = true) { }
    } else {
        Pill("${lines.size} / ${Picking.MOST}", small = true) { }
        Pill(stringResource(R.string.settings_copy), glyph = Glyph.Copy, bright = true, small = true) {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, lines.joinToString("\n")))
            Picking.stop()
            Toasts.show(copied)
        }
        Pill(stringResource(R.string.ui_share), glyph = Glyph.Share2, bright = true, small = true) { Playback.track?.let { t -> Sheets.show { SharedLines(t, lines) } } }
    }
    Pill(stringResource(R.string.ui_cancel), small = true) { Picking.stop() }
}

// What is seen here is the picture that's sent.
@Composable
private fun SharedLines(t: Track, lines: List<String>) = Sheet(stringResource(R.string.share_picture)) {
    val (context, layer, scope) = Triple(LocalContext.current, rememberGraphicsLayer(), rememberCoroutineScope())
    val failed = stringResource(R.string.went_wrong)
    val look = Themes.now
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.padding(vertical = 6.dp).width(320.dp).clip(PanelShape).drawWithContent {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }.background(Ink.bg),
        ) {
            Box(Modifier.matchParentSize()) { PlayerBackground(t, false) }
            Column(Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Cover(t.thumbs, 46.dp, Modifier.size(46.dp), ThumbShape, t.id)
                    Column(Modifier.padding(start = 12.dp)) {
                        T(t.title, size = 15.sp, weight = FontWeight.SemiBold)
                        T(t.artists.joinToString(", ") { it.name }, Modifier.padding(top = 3.dp), size = 12.5.sp, color = Ink.dim)
                    }
                }
                val style = lyricStyle(look, side(false)).let { it.copy(color = look.sung(null), fontSize = 23.sp, lineHeight = 29.sp) }
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), Arrangement.spacedBy(10.dp), side(false).column) { lines.forEach { BasicText(it, style = style) } }
                T(stringResource(R.string.app_name), size = 13.sp, weight = FontWeight.ExtraBold, color = Ink.dim)
            }
        }
        Pill(stringResource(R.string.ui_share), Modifier.padding(16.dp).fillMaxWidth(), Glyph.Share2, bright = true) {
            scope.launch {
                val sent = runCatching { send(context, layer.toImageBitmap().asAndroidBitmap()) }
                if (sent.isFailure) return@launch Toasts.show(failed)
                Sheets.close()
                Picking.stop()
            }
        }
    }
}

private suspend fun send(context: Context, picture: Bitmap) {
    val file = context.cacheDir.resolve("shared/lyrics.png")
    withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        val plain = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) else picture
        file.outputStream().use { check(plain.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.shared", file)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}
