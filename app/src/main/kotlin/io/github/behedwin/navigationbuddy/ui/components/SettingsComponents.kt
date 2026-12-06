package io.github.behedwin.navigationbuddy.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import kotlin.math.roundToInt

/** A screen with a back arrow, a title and a scrolling list. */
@Composable
fun SettingsScaffold(title: String, onBack: () -> Unit, content: LazyListScope.() -> Unit) {
  LazyColumn(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
        Text(title, style = MaterialTheme.typography.titleLarge)
      }
    }
    content()
    item { Spacer(Modifier.height(24.dp)) }
  }
}

/** A titled card in a settings list; [title] is a string resource id or null. */
fun LazyListScope.section(@StringRes title: Int?, content: @Composable ColumnScope.() -> Unit) {
  item {
    Column {
      if (title != null) {
        Text(stringResource(title), style = MaterialTheme.typography.labelLarge, color = Palette.Accent, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
      }
      SettingsCard(content = content)
    }
  }
}

@Composable
fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
  Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.Surface)
      .border(1.dp, Palette.Outline, RoundedCornerShape(16.dp)).padding(vertical = 4.dp),
    content = content,
  )
}

/** ⓘ that opens a bottom sheet with a longer, plain explanation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoButton(title: String, text: String) {
  var open by remember { mutableStateOf(false) }
  IconButton(onClick = { open = true }) {
    Icon(Icons.Outlined.Info, contentDescription = stringResource(R.string.more_info_about, title), tint = Palette.TextSecondary)
  }
  if (open) {
    ModalBottomSheet(onDismissRequest = { open = false }, containerColor = Palette.SurfaceRaised) {
      Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp).navigationBarsPadding()) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Palette.TextPrimary)
      }
    }
  }
}

/** Title, one-line summary and optional ⓘ, with something on the right or below. */
@Composable
fun SettingRow(
  title: String,
  summary: String? = null,
  info: String? = null,
  onClick: (() -> Unit)? = null,
  enabled: Boolean = true,
  trailing: (@Composable () -> Unit)? = null,
  below: (@Composable ColumnScope.() -> Unit)? = null,
) {
  Column(
    Modifier.fillMaxWidth()
      .then(if (onClick != null && enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
      .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) Palette.TextPrimary else Palette.TextSecondary)
        if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = Palette.TextSecondary)
      }
      if (info != null) InfoButton(title, info)
      if (trailing != null) trailing()
    }
    if (below != null) Column(Modifier.padding(end = 8.dp, top = 6.dp), content = below)
  }
}

@Composable
fun NavRow(title: String, summary: String? = null, onClick: () -> Unit) =
  SettingRow(title, summary, onClick = onClick, trailing = {
    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.TextSecondary, modifier = Modifier.padding(end = 8.dp))
  })

@Composable
fun SwitchRow(
  title: String,
  summary: String? = null,
  info: String? = null,
  checked: Boolean,
  onChange: (Boolean) -> Unit,
  enabled: Boolean = true,
  below: (@Composable ColumnScope.() -> Unit)? = null,
) =
  SettingRow(
    title, summary, info, onClick = { onChange(!checked) }, enabled = enabled,
    trailing = {
      Switch(
        checked = checked, onCheckedChange = onChange, enabled = enabled, modifier = Modifier.padding(end = 8.dp),
        colors = SwitchDefaults.colors(checkedTrackColor = Palette.Accent, checkedThumbColor = Palette.OnAccent),
      )
    },
    below = if (checked) below else null,
  )

/** Up to four options as a segmented row; more as a list of choices. */
@Composable
fun <T> ChoiceRow(
  title: String,
  summary: String? = null,
  info: String? = null,
  options: List<Pair<T, String>>,
  selected: T,
  enabled: Boolean = true,
  onSelect: (T) -> Unit,
) =
  SettingRow(title, summary, info, enabled = enabled) {
    if (options.size <= 4) {
      SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(end = 8.dp, top = 6.dp)) {
        options.forEachIndexed { i, (value, label) ->
          SegmentedButton(
            selected = value == selected, onClick = { onSelect(value) }, enabled = enabled,
            shape = SegmentedButtonDefaults.itemShape(i, options.size),
            colors = SegmentedButtonDefaults.colors(activeContainerColor = Palette.AccentDim, activeContentColor = Palette.TextPrimary),
            label = { Text(label, maxLines = 1) },
          )
        }
      }
    } else {
      Column(Modifier.padding(top = 4.dp)) {
        options.forEach { (value, label) ->
          Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).selectable(value == selected, enabled = enabled, role = Role.RadioButton) { onSelect(value) }
              .padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            if (value == selected) Icon(Icons.Outlined.Check, null, tint = Palette.Accent)
          }
        }
      }
    }
  }

/** A drop-down list: the chosen option is shown in a field, the others open below it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> DropdownRow(title: String, summary: String? = null, info: String? = null, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) =
  SettingRow(title, summary, info) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = Modifier.padding(end = 8.dp, top = 6.dp)) {
      OutlinedTextField(
        value = options.firstOrNull { it.first == selected }?.second.orEmpty(), onValueChange = {}, readOnly = true, singleLine = true,
        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
        modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        colors = fieldColors(),
      )
      DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Palette.SurfaceRaised) {
        options.forEach { (value, label) ->
          DropdownMenuItem(
            text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
            onClick = { open = false; onSelect(value) },
            trailingIcon = if (value == selected) ({ Icon(Icons.Outlined.Check, null, tint = Palette.Accent) }) else null,
          )
        }
      }
    }
  }

/** Several choices at once, as chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> MultiChoiceRow(title: String, summary: String? = null, info: String? = null, options: List<Pair<T, String>>, selected: Set<T>, onChange: (Set<T>) -> Unit) =
  SettingRow(title, summary, info) {
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      options.forEach { (value, label) ->
        val on = value in selected
        FilterChip(
          selected = on, onClick = { onChange(if (on) selected - value else selected + value) }, label = { Text(label) },
          colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Palette.AccentDim, selectedLabelColor = Palette.TextPrimary),
        )
      }
    }
  }

/**
 * A slider over [steps] discrete values. Saves when the finger is lifted, so dragging does not
 * write settings on every move.
 */
@Composable
fun <T> StepSliderRow(title: String, info: String? = null, steps: List<T>, value: T, label: (T) -> String, onChange: (T) -> Unit) {
  val start = steps.indexOf(value).takeIf { it >= 0 } ?: steps.indices.minBy { i -> distance(steps[i], value) }
  var pos by remember(value) { mutableFloatStateOf(start.toFloat()) }
  val current = steps[pos.roundToInt().coerceIn(steps.indices)]
  SettingRow(title, label(current), info) {
    Slider(
      value = pos, onValueChange = { pos = it }, valueRange = 0f..(steps.size - 1).toFloat(), steps = (steps.size - 2).coerceAtLeast(0),
      onValueChangeFinished = { onChange(steps[pos.roundToInt().coerceIn(steps.indices)]) },
      colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
      modifier = Modifier.padding(end = 8.dp),
    )
  }
}

private fun <T> distance(a: T, b: T): Double = if (a is Number && b is Number) kotlin.math.abs(a.toDouble() - b.toDouble()) else 0.0

/** A text or number field that is saved when done (keyboard action or leaving the field). */
@Composable
fun TextFieldRow(
  title: String,
  info: String? = null,
  value: String,
  placeholder: String? = null,
  number: Boolean = false,
  onSave: (String) -> Unit,
) {
  var text by remember(value) { mutableStateOf(value) }
  var hadFocus by remember { mutableStateOf(false) }
  SettingRow(title, null, info) {
    OutlinedTextField(
      value = text, onValueChange = { text = it }, singleLine = true,
      placeholder = placeholder?.let { { Text(it, color = Palette.TextSecondary) } },
      keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Uri, imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { onSave(text.trim()) }),
      modifier = Modifier.fillMaxWidth().padding(end = 8.dp).onFocusChanged { f ->
        if (f.isFocused) hadFocus = true
        else if (hadFocus) { hadFocus = false; if (text.trim() != value) onSave(text.trim()) }
      },
      colors = fieldColors(),
    )
  }
}

/**
 * An API key: never shown once saved, only "Saved" with a button to remove it. The key is kept
 * encrypted on the phone and is never part of exports.
 */
@Composable
fun SecretRow(title: String, info: String? = null, present: Boolean, onSave: (String) -> Unit, onClear: () -> Unit) {
  var editing by remember(present) { mutableStateOf(!present) }
  var text by remember { mutableStateOf("") }
  SettingRow(title, if (present) stringResource(R.string.key_saved) else stringResource(R.string.key_missing), info) {
    if (editing) {
      OutlinedTextField(
        value = text, onValueChange = { text = it.trim() }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        placeholder = { Text(stringResource(R.string.key_paste), color = Palette.TextSecondary) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) { onSave(text); text = "" } }),
        modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
        colors = fieldColors(),
      )
      Row {
        TextButton(enabled = text.isNotBlank(), onClick = { onSave(text); text = "" }) { Text(stringResource(R.string.save)) }
        if (present) TextButton(onClick = { editing = false; text = "" }) { Text(stringResource(R.string.cancel)) }
      }
    } else {
      Row {
        OutlinedButton(onClick = { editing = true }) { Text(stringResource(R.string.key_replace)) }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = onClear) { Text(stringResource(R.string.key_remove), color = Palette.Error) }
      }
    }
  }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
  focusedBorderColor = Palette.Accent, unfocusedBorderColor = Palette.Outline, cursorColor = Palette.Accent,
)

/** A short paragraph inside a card. */
@Composable
fun NoteText(text: String, color: androidx.compose.ui.graphics.Color = Palette.TextSecondary) =
  Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
