package io.github.xnick417x.tunr.ui

import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.MainActivity
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.BackupError
import io.github.xnick417x.tunr.data.Backups
import io.github.xnick417x.tunr.data.FoundBackup
import io.github.xnick417x.tunr.play.Playback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import kotlin.system.exitProcess

@Composable
fun BackupRows() {
    val context = LocalContext.current.applicationContext
    val backups = remember { Backups(context) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { to ->
        if (to != null) tried {
            Playback.save()
            withContext(Dispatchers.IO) { (App.files().openOutputStream(to, "wt") ?: throw IOException("no place")).use(backups::save) }
            Toasts.show(App.text(R.string.backup_saved))
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { from ->
        if (from != null) tried {
            val found = withContext(Dispatchers.IO) { (App.files().openInputStream(from) ?: throw IOException("nothing there")).use(backups::open) }
            Sheets.show { RestoreSheet(found, backups) }
        }
    }
    Action(Glyph.Download, stringResource(R.string.backup_save), stringResource(R.string.backup_save_desc)) { runCatching { save.launch("Tunr ${LocalDate.now()}.zip") } }
    Action(Glyph.FolderOpen, stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_desc)) { runCatching { open.launch(arrayOf("*/*")) } }
    if (backups.undoable) {
        val ask = stringResource(R.string.backup_undo_ask)
        val yes = stringResource(R.string.undo)
        Action(Glyph.RotateCcw, stringResource(R.string.backup_undo)) { Sheets.show { Confirm(ask, yes) { goOn(context) { backups.undo() } } } }
    }
}

@Composable
fun RestoreSheet(found: FoundBackup, backups: Backups) = Sheet(stringResource(R.string.backup_restore)) {
    val context = LocalContext.current.applicationContext
    val made = DateUtils.formatDateTime(context, found.info.made, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME)
    T(stringResource(R.string.backup_made, made, found.info.version), Modifier.padding(horizontal = 20.dp), size = 14.sp, lines = 2, height = 19.sp)
    T(stringResource(R.string.backup_restore_ask), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), size = 14.sp, color = Ink.dim, lines = 8, height = 19.sp)
    Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(10.dp)) {
        Pill(stringResource(R.string.ui_cancel), Modifier.weight(1f)) {
            backups.drop()
            Sheets.close()
        }
        Pill(stringResource(R.string.backup_restore_yes), Modifier.weight(1f), bright = true) { goOn(context) { backups.restore() } }
    }
}

private fun tried(run: suspend () -> Unit) {
    ui.launch {
        try {
            run()
        } catch (e: IOException) {
            Toasts.show(App.text(if (e !is BackupError) R.string.went_wrong else if (e.newer) R.string.backup_newer else R.string.backup_not_one))
        }
    }
}

// Tunr starts again, and puts the backup in place before it reads anything.
private fun goOn(context: Context, ready: () -> Unit) = tried {
    withContext(Dispatchers.IO) { ready() }
    context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    exitProcess(0)
}
