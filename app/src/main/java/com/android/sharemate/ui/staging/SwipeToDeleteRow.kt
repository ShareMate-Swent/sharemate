// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.android.sharemate.R
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.theme.Dimens
import kotlinx.coroutines.launch

/**
 * A row of the receipt review that the user deletes by swiping it to the right, past the threshold:
 * a red background with a trash icon shows behind it while it moves. TalkBack users get the same
 * deletion as a "Delete" action on the row. Both are off while [enabled] is false.
 *
 * @param itemName Names the item in the accessibility action.
 * @param enabled Whether the row can be deleted now.
 * @param onDelete Deletes the item.
 * @param content The row itself, drawn on the card's colour so the background stays hidden.
 */
@OptIn(ExperimentalMaterial3Api::class) // SwipeToDismissBox is still experimental in Material 3.
@Composable
internal fun SwipeToDeleteRow(
    itemName: String,
    enabled: Boolean,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
  val currentOnDelete by rememberUpdatedState(onDelete)
  val currentEnabled by rememberUpdatedState(enabled)
  val state =
      rememberSwipeToDismissBoxState(
          confirmValueChange = { value ->
            val deleted = currentEnabled && value == SwipeToDismissBoxValue.StartToEnd
            if (deleted) currentOnDelete()
            deleted
          })
  val label = stringResource(R.string.staging_delete_item, itemName)
  SwipeToDismissBox(
      state = state,
      modifier =
          Modifier.semantics {
            if (enabled) {
              customActions =
                  listOf(
                      CustomAccessibilityAction(label) {
                        currentOnDelete()
                        true
                      })
            }
          },
      enableDismissFromStartToEnd = enabled,
      enableDismissFromEndToStart = false,
      backgroundContent = {
        Box(
            Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.error)
                .padding(horizontal = Dimens.spacingM),
            contentAlignment = Alignment.CenterStart) {
              Icon(
                  Icons.Outlined.Delete,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onError)
            }
      },
  ) {
    Box(Modifier.background(MaterialTheme.colorScheme.surface)) { content() }
  }
}

/**
 * Deletes review rows with an "Item deleted" snackbar whose Undo puts the row back. Each deletion
 * replaces the snackbar of the previous one, whose row then stays deleted.
 *
 * @param snackbar Shows the snackbar.
 * @param onDelete Deletes the item with this ID.
 * @param onRestore Puts the item back at its former index; null when deletions cannot be undone.
 * @return Deletes an item, given with its index in the list.
 */
@Composable
internal fun rememberDeleteWithUndo(
    snackbar: SnackbarHostState,
    onDelete: (String) -> Unit,
    onRestore: ((StagedItem, Int) -> Unit)?,
): (StagedItem, Int) -> Unit {
  val scope = rememberCoroutineScope()
  val message = stringResource(R.string.staging_item_deleted)
  val undo = stringResource(R.string.staging_undo_delete)
  val currentOnDelete by rememberUpdatedState(onDelete)
  // Read when Undo is tapped, so it sees whether editing is still allowed then.
  val currentOnRestore by rememberUpdatedState(onRestore)
  return remember(snackbar, scope, message, undo) {
    { item, index ->
      currentOnDelete(item.id)
      if (currentOnRestore != null) {
        snackbar.currentSnackbarData?.dismiss()
        scope.launch {
          val result = snackbar.showSnackbar(message, undo, duration = SnackbarDuration.Long)
          if (result == SnackbarResult.ActionPerformed) currentOnRestore?.invoke(item, index)
        }
      }
    }
  }
}
