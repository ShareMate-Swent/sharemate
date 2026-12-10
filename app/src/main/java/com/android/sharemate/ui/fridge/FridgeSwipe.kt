// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import com.android.sharemate.R
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.resources.C
import com.android.sharemate.ui.theme.Dimens
import com.android.sharemate.ui.theme.ShareMateTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The status a row released at [offset] pixels gives its item, or null when the row was not dragged
 * far enough. [offset] is physical, whatever the layout direction: negative to the left, which
 * marks the item as eaten, positive to the right, which marks it as thrown away. Only the distance
 * counts, from [threshold] pixels on: a fast but short swipe does nothing.
 */
internal fun swipeStatus(offset: Float, threshold: Float): ItemStatus? =
    when {
      offset <= -threshold -> ItemStatus.EATEN
      offset >= threshold -> ItemStatus.DISCARDED
      else -> null
    }

/**
 * A fridge row that the user marks as eaten by swiping it to the left, or as thrown away by swiping
 * it to the right. The action shows behind the row while it moves, and is taken only when the row
 * is released at least [FridgeLayout.swipeThreshold] away from its place: a short fling or a
 * cancelled drag does nothing. Directions are physical, so they stay the same in right-to-left
 * layouts, as the info dialog describes them. The row always springs back: the item leaves the list
 * once its status is written, or stays when the write is refused. The row's menu keeps the same
 * actions for TalkBack users. Swiping is off while [enabled] is false.
 *
 * @param itemId Identifies the row in tests.
 * @param enabled Whether the item's status can be changed now.
 * @param onStatusChange Marks the item with the status the swipe chose.
 * @param content The row itself, drawn on the surface colour so the background stays hidden.
 */
@Composable
internal fun SwipeableFridgeItem(
    itemId: String,
    enabled: Boolean,
    onStatusChange: (ItemStatus) -> Unit,
    content: @Composable () -> Unit,
) {
  val currentOnStatusChange by rememberUpdatedState(onStatusChange)
  val currentEnabled by rememberUpdatedState(enabled)
  val threshold = with(LocalDensity.current) { FridgeLayout.swipeThreshold.toPx() }
  val scope = rememberCoroutineScope()
  // What the current gesture moved the row, measured from where it started: the only distance
  // that decides the status. What earlier gestures left keeps sliding back in [settlingOffset].
  var gestureOffset by remember(itemId) { mutableFloatStateOf(0f) }
  var settlingOffset by remember(itemId) { mutableFloatStateOf(0f) }
  var settling by remember(itemId) { mutableStateOf<Job?>(null) }
  fun springBack() {
    settling?.cancel()
    val from = settlingOffset + gestureOffset
    gestureOffset = 0f
    settlingOffset = from
    settling = scope.launch { animate(from, 0f) { value, _ -> settlingOffset = value } }
  }
  // A drag interrupted by the row being disabled gets no end event: put the row back.
  LaunchedEffect(enabled) { if (!enabled && gestureOffset != 0f) springBack() }
  val gesture =
      if (enabled) {
        Modifier.pointerInput(itemId) {
          detectHorizontalDragGestures(
              onDragStart = { gestureOffset = 0f },
              onDragEnd = {
                if (currentEnabled) {
                  swipeStatus(gestureOffset, threshold)?.let(currentOnStatusChange)
                }
                springBack()
              },
              onDragCancel = { springBack() },
          ) { change, dragAmount ->
            change.consume()
            val width = size.width.toFloat()
            gestureOffset = (gestureOffset + dragAmount).coerceIn(-width, width)
          }
        }
      } else {
        Modifier
      }
  Box(Modifier.testTag(C.Tag.fridgeSwipe(itemId)).then(gesture)) {
    val offset = settlingOffset + gestureOffset
    // While dragging, show what this gesture would do; while sliding back, what the row uncovers.
    val previewOffset = if (gestureOffset != 0f) gestureOffset else settlingOffset
    val preview =
        when {
          previewOffset < 0f -> ItemStatus.EATEN
          previewOffset > 0f -> ItemStatus.DISCARDED
          else -> null
        }
    preview?.let { SwipeBackground(it, Modifier.matchParentSize()) }
    Box(
        Modifier.absoluteOffset { IntOffset(offset.roundToInt(), 0) }
            .background(MaterialTheme.colorScheme.surface)) {
          content()
        }
  }
}

/** Shown behind a row while it is swiped: what releasing it far enough will do. */
@Composable
private fun SwipeBackground(status: ItemStatus, modifier: Modifier) {
  val eaten = status == ItemStatus.EATEN
  val colors = if (eaten) ShareMateTheme.statusColors.fresh else ShareMateTheme.statusColors.expired
  Box(
      modifier =
          modifier
              .background(colors.container)
              .padding(horizontal = Dimens.spacingM)
              .testTag(
                  if (eaten) C.Tag.fridge_swipe_eaten_background
                  else C.Tag.fridge_swipe_discard_background),
      // The action shows on the physical side the row leaves: eaten on the right, thrown on the
      // left, in every layout direction.
      contentAlignment = if (eaten) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft,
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
