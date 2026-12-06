// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.android.sharemate.R
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ExpirationInput
import com.android.sharemate.resources.C
import java.util.Locale

/**
 * Text the expiration field shows for the form value [input]: the localized day when it holds a
 * valid date, nothing when it is blank, and the raw text otherwise, so an invalid value stays
 * visible next to its error.
 */
internal fun expirationFieldText(input: String, locale: Locale = Locale.getDefault()): String =
    when (val parsed = ExpirationDates.parse(input)) {
      ExpirationInput.Empty -> ""
      is ExpirationInput.Valid -> ExpirationDates.formatDisplay(parsed.date, locale)
      ExpirationInput.Invalid -> input.trim()
    }

/**
 * The day the calendar opens on for the form value [input], as [ExpirationDates.toPickerMillis]
 * gives it, or null when there is none or its year is outside [years]: the calendar cannot show
 * such a day and throws if asked to. The old text field accepted any four-digit year.
 */
internal fun calendarSelection(input: String, years: IntRange): Long? {
  val parsed = ExpirationDates.parse(input) as? ExpirationInput.Valid ?: return null
  return parsed.date.time.takeIf { ExpirationDates.toLocalDate(parsed.date).year in years }
}

/**
 * The optional expiration date field of the item form. It cannot be typed into: tapping it opens a
 * calendar, so the user never has to know a date format. The calendar can also remove the date.
 *
 * The field is one button for assistive technologies, announcing its label and current value.
 *
 * @param input The form value, `YYYY-MM-DD` or blank (see [ExpirationDates.parse]).
 * @param onDateChange Called with the picked day as `YYYY-MM-DD`, or "" when the date is removed.
 * @param enabled Whether the calendar can be opened.
 * @param isError Whether the field shows the form's invalid date error.
 * @param modifier Applied to the field.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpirationDatePicker(
    input: String,
    onDateChange: (String) -> Unit,
    enabled: Boolean,
    isError: Boolean,
    modifier: Modifier = Modifier,
) {
  var open by rememberSaveable { mutableStateOf(false) }
  val label = stringResource(R.string.fridge_item_expiration_optional)
  val text = expirationFieldText(input)
  val description = "$label, ${text.ifEmpty { stringResource(R.string.fridge_expiration_not_set) }}"
  Box(modifier) {
    OutlinedTextField(
        value = text,
        onValueChange = {},
        readOnly = true,
        enabled = enabled,
        isError = isError,
        singleLine = true,
        label = { Text(label) },
        trailingIcon = { Icon(Icons.Filled.DateRange, contentDescription = null) },
        // The overlay below is the accessible node; this one would only repeat it.
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {})
    // A read-only text field keeps its taps for text selection, so an overlay takes them instead.
    Box(
        Modifier.matchParentSize()
            .testTag(C.Tag.fridge_expiration_input)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = stringResource(R.string.fridge_expiration_choose)) {
                  open = true
                }
            .semantics { contentDescription = description })
  }
  if (open && enabled) {
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = calendarSelection(input, DatePickerDefaults.YearRange))
    val close = { open = false }
    DatePickerDialog(
        onDismissRequest = close,
        confirmButton = {
          TextButton(
              onClick = {
                state.selectedDateMillis?.let { onDateChange(ExpirationDates.fromPickerMillis(it)) }
                close()
              },
              enabled = state.selectedDateMillis != null,
              modifier = Modifier.testTag(C.Tag.fridge_expiration_confirm)) {
                Text(stringResource(R.string.fridge_expiration_confirm))
              }
        },
        dismissButton = {
          Row {
            if (input.isNotBlank()) {
              TextButton(
                  onClick = {
                    onDateChange("")
                    close()
                  },
                  modifier = Modifier.testTag(C.Tag.fridge_expiration_remove)) {
                    Text(stringResource(R.string.fridge_expiration_remove))
                  }
            }
            TextButton(
                onClick = close, modifier = Modifier.testTag(C.Tag.fridge_expiration_cancel)) {
                  Text(stringResource(R.string.fridge_cancel))
                }
          }
        }) {
          DatePicker(state = state, modifier = Modifier.testTag(C.Tag.fridge_expiration_calendar))
        }
  }
}
