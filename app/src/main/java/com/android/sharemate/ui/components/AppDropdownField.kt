// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

/**
 * A read-only field that shows the current choice and opens a menu of [options] to pick another.
 *
 * Each option reports in its semantics whether it equals [selected], and the menu closes once an
 * option is picked. A disabled field does not open.
 *
 * @param options The choices, in the order the menu lists them.
 * @param selected The current choice, compared with each option to mark it as selected.
 * @param value The text the field shows for the current choice.
 * @param optionLabel The text of an option in the menu.
 * @param onSelect Called with the option the user picked.
 * @param fieldTag The test tag of the field.
 * @param modifier Applied to the field and its menu.
 * @param enabled Whether the field can be opened.
 * @param label The label of the field, or null for none.
 * @param optionTag The test tag of an option, or null to leave the options untagged.
 * @param optionLeadingIcon Drawn before the text of an option, or null for no icon.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> AppDropdownField(
    options: List<T>,
    selected: T?,
    value: String,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    fieldTag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String? = null,
    optionTag: ((T) -> String)? = null,
    optionLeadingIcon: (@Composable (T) -> Unit)? = null,
) {
  var expanded by remember { mutableStateOf(false) }
  val open = expanded && enabled
  ExposedDropdownMenuBox(
      expanded = open, onExpandedChange = { expanded = it && enabled }, modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            singleLine = true,
            label = label?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.fillMaxWidth().menuAnchor().testTag(fieldTag))
        ExposedDropdownMenu(expanded = open, onDismissRequest = { expanded = false }) {
          options.forEach { option ->
            val tagged = optionTag?.let { Modifier.testTag(it(option)) } ?: Modifier
            DropdownMenuItem(
                text = { Text(optionLabel(option)) },
                leadingIcon = optionLeadingIcon?.let { icon -> { icon(option) } },
                onClick = {
                  onSelect(option)
                  expanded = false
                },
                modifier = tagged.semantics { this.selected = option == selected })
          }
        }
      }
}
