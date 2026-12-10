// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.android.sharemate.R
import com.android.sharemate.resources.C
import java.time.ZoneId

/**
 * The "Edited by <member>" line of the edit dialog: one readable sentence, also read as is by
 * TalkBack. The attribution is per item, not per field. Shows nothing when the item being edited
 * has no attribution (see [ItemEditedByFormatter]).
 *
 * @param state The fridge state; the item being edited is `editingItemId`.
 * @param formatter Builds the attribution of the item being edited.
 */
@Composable
internal fun EditedByLine(
    state: FridgeUiState,
    formatter: ItemEditedByFormatter,
    modifier: Modifier = Modifier
) {
  val editedBy = formatter.describe(state) ?: return
  val author =
      when (val who = editedBy.author) {
        is EditedByAuthor.Named -> who.name
        EditedByAuthor.CurrentUser -> stringResource(R.string.fridge_edited_by_you)
        EditedByAuthor.Unknown -> stringResource(R.string.fridge_edited_by_unknown)
      }
  Text(
      text =
          editedBy.time?.let { stringResource(R.string.fridge_edited_by_at, author, it) }
              ?: stringResource(R.string.fridge_edited_by, author),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = modifier.testTag(C.Tag.fridge_edited_by))
}

/** Remembers a formatter for the device's current locale and time zone. */
@Composable
internal fun rememberItemEditedByFormatter(): ItemEditedByFormatter {
  val locale = LocalConfiguration.current.locales[0]
  return remember(locale) { ItemEditedByFormatter(ZoneId.systemDefault(), locale) }
}
