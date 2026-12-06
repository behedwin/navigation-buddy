package io.github.behedwin.navigationbuddy.ui.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.settings.Profile
import io.github.behedwin.navigationbuddy.ui.components.NoteText
import io.github.behedwin.navigationbuddy.ui.components.SettingRow
import io.github.behedwin.navigationbuddy.ui.components.SettingsScaffold
import io.github.behedwin.navigationbuddy.ui.components.fieldColors
import io.github.behedwin.navigationbuddy.ui.components.section
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface NameDialog {
  data object New : NameDialog
  data class Rename(val profile: Profile) : NameDialog
  data class Duplicate(val profile: Profile) : NameDialog
}

/** Profiles (PLAN 4.8): switch, create, rename, duplicate, delete, and export/import as a file without keys. */
@Composable
fun ProfilesScreen(onBack: () -> Unit) {
  val ctx = LocalContext.current
  val res = LocalResources.current
  val c = remember { ctx.app.container }
  val st by c.settings.profiles.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  var dialog by remember { mutableStateOf<NameDialog?>(null) }
  var confirmDelete by remember { mutableStateOf<Profile?>(null) }
  val defaultName = stringResource(R.string.profile_default_name)
  fun name(p: Profile) = p.name.ifBlank { defaultName }

  val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
    if (uri != null) scope.launch {
      val ok = withContext(Dispatchers.IO) {
        runCatching {
          ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(c.settings.exportJson().toByteArray(Charsets.UTF_8)) } ?: error("no stream")
        }.onFailure { Log.w("Profiles", "Export failed", it) }.isSuccess
      }
      Toast.makeText(ctx, if (ok) R.string.profiles_exported else R.string.profiles_export_failed, Toast.LENGTH_LONG).show()
    }
  }
  val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
    if (uri != null) scope.launch {
      val n = withContext(Dispatchers.IO) {
        runCatching {
          val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("no stream")
          c.settings.importJson(text)
        }.onFailure { Log.w("Profiles", "Import failed", it) }.getOrNull()
      }
      Toast.makeText(ctx, if (n != null) res.getString(R.string.profiles_imported, n) else res.getString(R.string.profiles_import_failed), Toast.LENGTH_LONG).show()
    }
  }

  SettingsScaffold(stringResource(R.string.profiles_title), onBack) {
    section(null) {
      st.profiles.forEachIndexed { i, p ->
        if (i > 0) HorizontalDivider(color = Palette.Outline)
        val active = p.id == st.activeId
        Row(Modifier.padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          RadioButton(
            selected = active, onClick = { scope.launch { c.settings.selectProfile(p.id) } },
            colors = RadioButtonDefaults.colors(selectedColor = Palette.Accent),
          )
          Box(Modifier.weight(1f)) {
            SettingRow(name(p), if (active) stringResource(R.string.profile_active) else null, onClick = { scope.launch { c.settings.selectProfile(p.id) } })
          }
          var menu by remember { mutableStateOf(false) }
          Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.profile_menu, name(p)), tint = Palette.TextSecondary) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
              DropdownMenuItem(text = { Text(stringResource(R.string.profile_rename)) }, onClick = { menu = false; dialog = NameDialog.Rename(p) })
              DropdownMenuItem(text = { Text(stringResource(R.string.profile_duplicate)) }, onClick = { menu = false; dialog = NameDialog.Duplicate(p) })
              if (st.profiles.size > 1) {
                DropdownMenuItem(text = { Text(stringResource(R.string.profile_delete), color = Palette.Error) }, onClick = { menu = false; confirmDelete = p })
              }
            }
          }
        }
      }
      Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedButton(onClick = { dialog = NameDialog.New }) { Text(stringResource(R.string.profile_new)) }
      }
    }
    section(R.string.profiles_file) {
      NoteText(stringResource(R.string.profiles_file_info))
      Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedButton(onClick = { exportLauncher.launch("navigation-buddy-profiles.json") }) { Text(stringResource(R.string.profiles_export)) }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text(stringResource(R.string.profiles_import)) }
      }
    }
    section(null) {
      SettingRow(stringResource(R.string.profile_reset), stringResource(R.string.profile_reset_summary), onClick = { confirmDelete = RESET })
    }
  }

  dialog?.let { d ->
    val initial = when (d) {
      NameDialog.New -> ""
      is NameDialog.Rename -> d.profile.name
      is NameDialog.Duplicate -> res.getString(R.string.profile_copy_of, name(d.profile))
    }
    var text by remember(d) { mutableStateOf(initial) }
    AlertDialog(
      onDismissRequest = { dialog = null },
      title = {
        Text(stringResource(when (d) { NameDialog.New -> R.string.profile_new; is NameDialog.Rename -> R.string.profile_rename; is NameDialog.Duplicate -> R.string.profile_duplicate }))
      },
      text = {
        OutlinedTextField(
          value = text, onValueChange = { text = it.take(40) }, singleLine = true,
          label = { Text(stringResource(R.string.profile_name)) }, colors = fieldColors(),
        )
      },
      confirmButton = {
        TextButton(enabled = text.isNotBlank(), onClick = {
          scope.launch {
            when (d) {
              NameDialog.New -> c.settings.createProfile(text)
              is NameDialog.Rename -> c.settings.renameProfile(d.profile.id, text)
              is NameDialog.Duplicate -> c.settings.createProfile(text, copyFrom = d.profile.id)
            }
          }
          dialog = null
        }) { Text(stringResource(R.string.save)) }
      },
      dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
      containerColor = Palette.SurfaceRaised,
    )
  }

  confirmDelete?.let { p ->
    val reset = p === RESET
    AlertDialog(
      onDismissRequest = { confirmDelete = null },
      title = { Text(if (reset) stringResource(R.string.profile_reset) else stringResource(R.string.profile_delete_title, name(p))) },
      text = { Text(stringResource(if (reset) R.string.profile_reset_text else R.string.profile_delete_text)) },
      confirmButton = {
        TextButton(onClick = {
          scope.launch { if (reset) c.settings.resetActiveToDefaults() else c.settings.deleteProfile(p.id) }
          confirmDelete = null
        }) { Text(stringResource(if (reset) R.string.profile_reset_confirm else R.string.profile_delete), color = Palette.Error) }
      },
      dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
      containerColor = Palette.SurfaceRaised,
    )
  }
}

/** Marker for "reset the active profile" in the confirm dialog. */
private val RESET = Profile(id = "\u0000reset", name = "")
