// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.android.sharemate.R
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.recipes.CookingItem
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.components.AppSecondaryButton
import com.android.sharemate.ui.theme.Dimens

/**
 * The user's actions on the "I cooked this" button and sheet.
 *
 * @property onStart Opens the sheet.
 * @property onToggle Selects an item (true) or unselects it (false).
 * @property onConfirm Marks the selected items as eaten.
 * @property onDismiss Closes the sheet without changes: Cancel, a tap outside or a swipe down.
 */
internal class RecipeCookingCallbacks(
    val onStart: () -> Unit,
    val onToggle: (itemId: String, checked: Boolean) -> Unit,
    val onConfirm: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * The "I cooked this" button, shown when the loaded recipe uses fridge food, and the messages of
 * the last confirmation: how many items were marked as eaten and which ones were not.
 */
@Composable
internal fun RecipeCookingAction(state: RecipeCookingUiState, onStart: () -> Unit) {
  if (state.canCook)
      AppSecondaryButton(
          text = stringResource(R.string.recipe_cooked_action),
          onClick = onStart,
          modifier = Modifier.testTag(RecipeCookingTags.START))
  state.eatenCount?.let { count ->
    Text(
        pluralStringResource(R.plurals.recipe_cooked_done, count, count),
        modifier =
            Modifier.testTag(RecipeCookingTags.DONE).semantics {
              liveRegion = LiveRegionMode.Polite
            })
  }
  if (state.notEaten.isNotEmpty())
      Column(
          Modifier.testTag(RecipeCookingTags.NOT_EATEN).semantics {
            liveRegion = LiveRegionMode.Polite
          }) {
            val separator = stringResource(R.string.recipes_missing_names_separator)
            state.notEaten.forEach { (recipe, names) ->
              Text(
                  stringResource(
                      R.string.recipe_cooked_not_eaten, recipe, names.joinToString(separator)),
                  color = MaterialTheme.colorScheme.error)
            }
          }
}

/** The sheet that lists the recipe's fridge food with checkboxes and marks the chosen as eaten. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CookedFoodSheet(sheet: RecipeCookingSheet, callbacks: RecipeCookingCallbacks) {
  ModalBottomSheet(
      onDismissRequest = callbacks.onDismiss,
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = MaterialTheme.colorScheme.background,
      modifier = Modifier.testTag(RecipeCookingTags.SHEET)) {
        Column(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = Dimens.screenHorizontalPadding,
                    end = Dimens.screenHorizontalPadding,
                    bottom = Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
              Text(
                  stringResource(R.string.recipe_cooked_title),
                  style = MaterialTheme.typography.headlineSmall)
              Text(
                  stringResource(R.string.recipe_cooked_description),
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant)
              if (sheet.items.isEmpty())
                  Text(
                      stringResource(R.string.recipe_cooked_none_left),
                      modifier = Modifier.testTag(RecipeCookingTags.NONE_LEFT))
              sheet.items.forEach { item ->
                CookedFoodRow(item, item.id in sheet.selectedIds, callbacks.onToggle)
              }
              AppPrimaryButton(
                  text = stringResource(R.string.recipe_cooked_confirm),
                  onClick = callbacks.onConfirm,
                  enabled = sheet.canConfirm,
                  modifier = Modifier.testTag(RecipeCookingTags.CONFIRM))
              AppSecondaryButton(
                  text = stringResource(R.string.fridge_cancel),
                  onClick = callbacks.onDismiss,
                  modifier = Modifier.testTag(RecipeCookingTags.CANCEL))
            }
      }
}

@Composable
private fun CookedFoodRow(
    item: CookingItem,
    checked: Boolean,
    onToggle: (String, Boolean) -> Unit,
) {
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
      modifier =
          Modifier.fillMaxWidth()
              .toggleable(
                  value = checked, role = Role.Checkbox, onValueChange = { onToggle(item.id, it) })
              .minimumInteractiveComponentSize()
              .testTag(RecipeCookingTags.item(item.id))) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column {
          Text(item.name, style = MaterialTheme.typography.bodyLarge)
          item.expirationDate?.let {
            Text(
                stringResource(R.string.recipe_cooked_expires, ExpirationDates.formatInput(it)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
}

/** Test tags of the "I cooked this" button, sheet and message. */
object RecipeCookingTags {
  /** Button that opens the sheet. */
  const val START = "recipe_cooked_start"
  /** The sheet listing the recipe's fridge food. */
  const val SHEET = "recipe_cooked_sheet"
  /** Message shown when the recipe's food is no longer in the fridge. */
  const val NONE_LEFT = "recipe_cooked_none_left"
  /** Button that marks the selected items as eaten. */
  const val CONFIRM = "recipe_cooked_confirm"
  /** Button that closes the sheet without changes. */
  const val CANCEL = "recipe_cooked_cancel"
  /** Message telling how many items were marked as eaten. */
  const val DONE = "recipe_cooked_done"
  /** Message naming the items that were not marked as eaten. */
  const val NOT_EATEN = "recipe_cooked_not_eaten"

  /** Checkbox row of the fridge item [itemId]. */
  fun item(itemId: String) = "recipe_cooked_item_$itemId"
}
