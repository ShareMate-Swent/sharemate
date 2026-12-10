// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.android.sharemate.R
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.resources.C
import com.android.sharemate.ui.theme.Dimens
import com.android.sharemate.ui.theme.ShareMateTheme

/**
 * The status a swipe in [direction] gives a fridge item: to the left (end to start) it is eaten, to
 * the right (start to end) it is thrown away; null when the row settles back in place.
 */
@OptIn(
    ExperimentalMaterial3Api::class) // SwipeToDismissBoxValue is still experimental in Material 3.
internal fun swipeStatus(direction: SwipeToDismissBoxValue): ItemStatus? =
    when (direction) {
      SwipeToDismissBoxValue.EndToStart -> ItemStatus.EATEN
      SwipeToDismissBoxValue.StartToEnd -> ItemStatus.DISCARDED
      SwipeToDismissBoxValue.Settled -> null
    }

/**
 * A fridge row that the user marks as eaten by swiping it to the left, or as thrown away by swiping
 * it to the right, past the threshold. The action shows behind the row while it moves. The row
 * always springs back: the status write goes through [onStatusChange], and the row leaves the list
 * once the item is no longer active, or stays when the write is refused. The row's menu keeps the
 * same actions for TalkBack users. Swiping is off while [enabled] is false.
 *
 * @param itemId Identifies the row in tests.
 * @param enabled Whether the item's status can be changed now.
 * @param onStatusChange Marks the item with the status the swipe chose.
 * @param content The row itself, drawn on the surface colour so the background stays hidden.
 */
@OptIn(ExperimentalMaterial3Api::class) // SwipeToDismissBox is still experimental in Material 3.
@Composable
internal fun SwipeableFridgeItem(
    itemId: String,
    enabled: Boolean,
    onStatusChange: (ItemStatus) -> Unit,
    content: @Composable () -> Unit,
) {
  val currentOnStatusChange by rememberUpdatedState(onStatusChange)
  val currentEnabled by rememberUpdatedState(enabled)
  val state =
      rememberSwipeToDismissBoxState(
          confirmValueChange = { value ->
            if (currentEnabled) swipeStatus(value)?.let(currentOnStatusChange)
            // Never stay swiped away: the list removes the row once the status is written.
            false
          })
  SwipeToDismissBox(
      state = state,
      modifier = Modifier.testTag(C.Tag.fridgeSwipe(itemId)),
      enableDismissFromStartToEnd = enabled,
      enableDismissFromEndToStart = enabled,
      backgroundContent = { swipeStatus(state.dismissDirection)?.let { SwipeBackground(it) } },
  ) {
    Box(Modifier.background(MaterialTheme.colorScheme.surface)) { content() }
  }
}

/** Shown behind a row while it is swiped: what releasing it will do. */
@Composable
private fun SwipeBackground(status: ItemStatus) {
  val eaten = status == ItemStatus.EATEN
  val colors = if (eaten) ShareMateTheme.statusColors.fresh else ShareMateTheme.statusColors.expired
  Box(
      modifier =
          Modifier.fillMaxSize()
              .background(colors.container)
              .padding(horizontal = Dimens.spacingM)
              .testTag(
                  if (eaten) C.Tag.fridge_swipe_eaten_background
                  else C.Tag.fridge_swipe_discard_background),
      // The action is revealed on the side the row leaves: eaten on the right, thrown on the left.
      contentAlignment = if (eaten) Alignment.CenterEnd else Alignment.CenterStart,
  ) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
          if (eaten) Icons.Outlined.Restaurant else Icons.Outlined.Delete,
          contentDescription = null,
          tint = colors.content,
      )
      Text(
          stringResource(if (eaten) R.string.fridge_eaten else R.string.fridge_discarded),
          style = MaterialTheme.typography.labelLarge,
          color = colors.content,
      )
    }
  }
}
