// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.android.sharemate.R
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.resources.C
import com.android.sharemate.ui.theme.ShareMateTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Marking fridge items as eaten or thrown away by swiping them, and the info that explains it. */
@Config(sdk = [28], qualifiers = "w360dp-h800dp")
@RunWith(RobolectricTestRunner::class)
class FridgeSwipeTest {
  @get:Rule val composeRule = createComposeRule()

  private val milk = Item(id = "milk", name = "Milk", householdId = "household-1")
  private val eggs = Item(id = "eggs", name = "Eggs", householdId = "household-1")
  private val changes = mutableListOf<Pair<String, ItemStatus>>()
  private var uiState by
      mutableStateOf(FridgeUiState(items = listOf(milk, eggs), fridgeType = FridgeType.SHARED))

  private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

  private fun showFridge(
      layoutDirection: LayoutDirection = LayoutDirection.Ltr,
      onStatusChange: ((String, ItemStatus) -> Unit)? = { id, status -> changes += id to status },
  ) {
    composeRule.setContent {
      CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        ShareMateTheme {
          FridgeScreen(
              modifier = Modifier.width(360.dp),
              uiState = uiState,
              expiryStatuses = emptyMap(),
              onStatusChange = onStatusChange,
              onBarcodeDetected = {})
        }
      }
    }
  }

  private fun row(id: String) = composeRule.onNodeWithTag(C.Tag.fridge_item_prefix + id)

  private fun swipe(id: String, left: Boolean) =
      composeRule.onNodeWithTag(C.Tag.fridgeSwipe(id)).performTouchInput {
        if (left) swipeLeft() else swipeRight()
      }

  /** Drags the row slowly by [distance] pixels, below the velocity that would fling it away. */
  private fun slowDrag(id: String, distance: Float) =
      composeRule.onNodeWithTag(C.Tag.fridgeSwipe(id)).performTouchInput {
        swipeLeft(startX = centerX, endX = centerX - distance, durationMillis = SLOW_DRAG_MILLIS)
      }

  /** The button ends where the item list ends, but for the inset of its touch target. */
  private fun assertAlignedWithTheList(right: Dp) {
    val listRight = row("milk").getUnclippedBoundsInRoot().right
    assertTrue("$right is not at the list's end $listRight", right <= listRight)
    assertTrue("$right is not at the list's end $listRight", listRight - right <= ICON_BUTTON_INSET)
  }

  @Test
  fun onlyAReleasePastTheThresholdGivesAStatus() {
    val threshold = 56f

    assertEquals(ItemStatus.EATEN, swipeStatus(-threshold - 1f, threshold))
    assertEquals(ItemStatus.EATEN, swipeStatus(-threshold, threshold))
    assertNull(swipeStatus(-threshold + 1f, threshold))
    assertNull(swipeStatus(0f, threshold))
    assertNull(swipeStatus(threshold - 1f, threshold))
    assertEquals(ItemStatus.DISCARDED, swipeStatus(threshold, threshold))
    assertEquals(ItemStatus.DISCARDED, swipeStatus(threshold + 1f, threshold))
  }

  @Test
  fun aFastButShortFlingChangesNothing() {
    showFridge()
    val left = row("milk").getUnclippedBoundsInRoot().left
    val short = with(composeRule.density) { SHORT_DRAG.toPx() }

    composeRule.onNodeWithTag(C.Tag.fridgeSwipe("milk")).performTouchInput {
      swipeLeft(startX = centerX, endX = centerX - short, durationMillis = FAST_FLING_MILLIS)
    }
    composeRule.onNodeWithTag(C.Tag.fridgeSwipe("eggs")).performTouchInput {
      swipeRight(startX = centerX, endX = centerX + short, durationMillis = FAST_FLING_MILLIS)
    }

    composeRule.runOnIdle { assertTrue(changes.isEmpty()) }
    assertEquals(left, row("milk").getUnclippedBoundsInRoot().left)
  }

  @Test
  fun aCancelledDragPastTheThresholdChangesNothingAndTheRowComesBack() {
    showFridge()
    val left = row("milk").getUnclippedBoundsInRoot().left
    val distance = with(composeRule.density) { LONG_DRAG.toPx() }

    composeRule.onNodeWithTag(C.Tag.fridgeSwipe("milk")).performTouchInput {
      down(center)
      moveBy(Offset(-distance, 0f))
      cancel()
    }

    composeRule.runOnIdle { assertTrue(changes.isEmpty()) }
    assertEquals(left, row("milk").getUnclippedBoundsInRoot().left)
    composeRule.onNodeWithTag(C.Tag.fridge_swipe_eaten_background).assertDoesNotExist()
  }

  /** Cancels a long left drag of the milk row while animations are paused, so it stays offset. */
  private fun cancelLongLeftDragWithPausedAnimations() {
    composeRule.mainClock.autoAdvance = false
    val distance = with(composeRule.density) { LONG_DRAG.toPx() }
    composeRule.onNodeWithTag(C.Tag.fridgeSwipe("milk")).performTouchInput {
      down(center)
      moveBy(Offset(-distance, 0f))
      cancel()
    }
  }

  /** Releases a new drag of the milk row, [distance] pixels to the right of where it starts. */
  private fun dragMilkRight(distance: Float) =
      composeRule.onNodeWithTag(C.Tag.fridgeSwipe("milk")).performTouchInput {
        down(center)
        moveBy(Offset(distance, 0f))
        up()
      }

  @Test
  fun aShortDragAfterACancelledOneChangesNothing() {
    showFridge()
    cancelLongLeftDragWithPausedAnimations()

    dragMilkRight(with(composeRule.density) { AFTER_CANCEL_DRAG.toPx() })
    composeRule.mainClock.autoAdvance = true

    composeRule.runOnIdle { assertTrue(changes.isEmpty()) }
  }

  @Test
  fun aLongDragAfterACancelledOneUsesOnlyItsOwnDirection() {
    showFridge()
    cancelLongLeftDragWithPausedAnimations()

    dragMilkRight(with(composeRule.density) { LONG_DRAG.toPx() })
    composeRule.mainClock.autoAdvance = true

    composeRule.runOnIdle { assertEquals(listOf("milk" to ItemStatus.DISCARDED), changes) }
  }

  @Test
  fun physicalDirectionsAreKeptInRightToLeftLayouts() {
    showFridge(layoutDirection = LayoutDirection.Rtl)

    swipe("milk", left = true)
    swipe("eggs", left = false)

    composeRule.runOnIdle {
      assertEquals(listOf("milk" to ItemStatus.EATEN, "eggs" to ItemStatus.DISCARDED), changes)
    }
  }

  @Test
  fun theActionShowsOnThePhysicalSideTheRowLeavesInRightToLeftLayouts() {
    showFridge(layoutDirection = LayoutDirection.Rtl)
    val distance = with(composeRule.density) { LONG_DRAG.toPx() }
    val swipeable = composeRule.onNodeWithTag(C.Tag.fridgeSwipe("milk"))
    val rowBounds = swipeable.getUnclippedBoundsInRoot()

    swipeable.performTouchInput {
      down(center)
      moveBy(Offset(-distance, 0f))
    }
    val label =
        composeRule
            .onNodeWithText(string(R.string.fridge_eaten), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
    swipeable.performTouchInput { up() }

    // Dragged left, the row uncovers its right side, where "Eaten" must be written.
    assertTrue(label.left > (rowBounds.left + rowBounds.right) / 2)
  }

  @Test
  fun aRowDisabledDuringADragSpringsBackWithoutChangingTheItem() {
    showFridge()
    val left = row("milk").getUnclippedBoundsInRoot().left
    val distance = with(composeRule.density) { LONG_DRAG.toPx() }
    val swipeable = composeRule.onNodeWithTag(C.Tag.fridgeSwipe("milk"))

    swipeable.performTouchInput {
      down(center)
      moveBy(Offset(-distance, 0f))
    }
    composeRule.runOnIdle { uiState = uiState.copy(isSaving = true) }
    swipeable.performTouchInput { up() }

    composeRule.runOnIdle { assertTrue(changes.isEmpty()) }
    assertEquals(left, row("milk").getUnclippedBoundsInRoot().left)
  }

  @Test
  fun swipingLeftMarksOnlyThatItemAsEaten() {
    showFridge()

    swipe("milk", left = true)

    composeRule.runOnIdle { assertEquals(listOf("milk" to ItemStatus.EATEN), changes) }
  }

  @Test
  fun swipingRightMarksOnlyThatItemAsThrownAway() {
    showFridge()

    swipe("eggs", left = false)

    composeRule.runOnIdle { assertEquals(listOf("eggs" to ItemStatus.DISCARDED), changes) }
  }

  @Test
  fun aSwipedItemLeavesTheListOnceItsStatusIsWritten() {
    showFridge { id, status ->
      uiState =
          uiState.copy(
              items = uiState.items.map { if (it.id == id) it.copy(status = status) else it })
    }

    swipe("milk", left = true)

    row("milk").assertDoesNotExist()
    row("eggs").assertIsDisplayed()
  }

  @Test
  fun aRowWhoseStatusWasNotWrittenSpringsBackInPlace() {
    // The callback does nothing, as when the write is refused: the item stays active.
    showFridge()
    val left = row("milk").getUnclippedBoundsInRoot().left

    swipe("milk", left = true)
    swipe("milk", left = false)

    composeRule.runOnIdle { assertEquals(2, changes.size) }
    assertEquals(left, row("milk").assertIsDisplayed().getUnclippedBoundsInRoot().left)
  }

  @Test
  fun aShortSlowDragChangesNothingAndTheRowComesBack() {
    showFridge()
    val left = row("milk").getUnclippedBoundsInRoot().left
    val belowThreshold = with(composeRule.density) { SHORT_DRAG.toPx() }

    slowDrag("milk", belowThreshold)

    composeRule.runOnIdle { assertTrue(changes.isEmpty()) }
    assertEquals(left, row("milk").getUnclippedBoundsInRoot().left)
  }

  @Test
  fun aLongSlowDragPastTheThresholdMarksTheItem() {
    showFridge()
    val pastThreshold = with(composeRule.density) { LONG_DRAG.toPx() }

    slowDrag("milk", pastThreshold)

    composeRule.runOnIdle { assertEquals(listOf("milk" to ItemStatus.EATEN), changes) }
  }

  @Test
  fun theActionShowsBehindTheRowWhileItIsDragged() {
    showFridge()
    val distance = with(composeRule.density) { LONG_DRAG.toPx() }
    val swipeable = composeRule.onNodeWithTag(C.Tag.fridgeSwipe("milk"))

    composeRule.onNodeWithTag(C.Tag.fridge_swipe_eaten_background).assertDoesNotExist()
    swipeable.performTouchInput {
      down(center)
      moveBy(Offset(-distance, 0f))
    }
    composeRule
        .onNodeWithTag(C.Tag.fridge_swipe_eaten_background, useUnmergedTree = true)
        .assertExists()
    composeRule.onNodeWithTag(C.Tag.fridge_swipe_discard_background).assertDoesNotExist()
    swipeable.performTouchInput { moveBy(Offset(2 * distance, 0f)) }
    composeRule
        .onNodeWithTag(C.Tag.fridge_swipe_discard_background, useUnmergedTree = true)
        .assertExists()
    composeRule.onNodeWithTag(C.Tag.fridge_swipe_eaten_background).assertDoesNotExist()
    swipeable.performTouchInput { up() }
  }

  @Test
  fun anItemWhoseStatusIsBeingWrittenCannotBeSwiped() {
    uiState = uiState.copy(pendingStatusIds = setOf("milk"))
    showFridge()
    val left = row("milk").getUnclippedBoundsInRoot().left

    swipe("milk", left = true)
    swipe("eggs", left = true)

    composeRule.runOnIdle { assertEquals(listOf("eggs" to ItemStatus.EATEN), changes) }
    assertEquals(left, row("milk").getUnclippedBoundsInRoot().left)
  }

  @Test
  fun noItemCanBeSwipedWhileTheFridgeIsSaving() {
    uiState = uiState.copy(isSaving = true)
    showFridge()

    swipe("milk", left = true)
    swipe("eggs", left = false)

    composeRule.runOnIdle { assertTrue(changes.isEmpty()) }
  }

  @Test
  fun swipingDoesNothingWithoutAStatusAction() {
    showFridge(onStatusChange = null)
    val left = row("milk").getUnclippedBoundsInRoot().left

    swipe("milk", left = true)

    assertEquals(left, row("milk").assertIsDisplayed().getUnclippedBoundsInRoot().left)
  }

  @Test
  fun infoButtonSitsAtTheRightOfTheSortAndOwnerFilters() {
    showFridge()
    val sort = composeRule.onNodeWithText(string(R.string.fridge_sort)).getUnclippedBoundsInRoot()
    val owners =
        composeRule
            .onNodeWithContentDescription(string(R.string.fridge_owner_filter_all))
            .getUnclippedBoundsInRoot()
    val info =
        composeRule
            .onNodeWithTag(C.Tag.fridge_swipe_info_button)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

    assertTrue(info.left >= owners.right)
    assertAlignedWithTheList(info.right)
    // On the same line: the button's vertical span covers the filters' centre.
    val sortCenter = (sort.top + sort.bottom) / 2
    assertTrue(info.top <= sortCenter && sortCenter <= info.bottom)
  }

  @Test
  fun infoButtonStaysAtTheRightWithoutTheOwnerFilter() {
    uiState = uiState.copy(fridgeType = FridgeType.PRIVATE)
    showFridge()

    composeRule
        .onNodeWithContentDescription(string(R.string.fridge_owner_filter_all))
        .assertDoesNotExist()
    val info =
        composeRule
            .onNodeWithTag(C.Tag.fridge_swipe_info_button)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
    assertAlignedWithTheList(info.right)
  }

  @Test
  fun infoButtonExplainsTheSwipesUntilClosed() {
    showFridge()
    composeRule.onNodeWithTag(C.Tag.fridge_swipe_info_dialog).assertDoesNotExist()

    composeRule.onNodeWithContentDescription(string(R.string.fridge_swipe_info)).performClick()

    composeRule.onNodeWithTag(C.Tag.fridge_swipe_info_dialog).assertIsDisplayed()
    composeRule.onNodeWithText(string(R.string.fridge_swipe_info_message)).assertIsDisplayed()
    composeRule.onNodeWithTag(C.Tag.fridge_swipe_info_close).performClick()
    composeRule.onNodeWithTag(C.Tag.fridge_swipe_info_dialog).assertDoesNotExist()
    composeRule.runOnIdle { assertTrue(changes.isEmpty()) }
  }

  private companion object {
    /** Below the 56dp swipe threshold. */
    val SHORT_DRAG = 20.dp

    /** The short drag of the review's case, below the threshold. */
    val AFTER_CANCEL_DRAG = 22.dp

    /** Well past that threshold. */
    val LONG_DRAG = 150.dp

    /** Slow enough to stay under the velocity that dismisses a row whatever the distance. */
    const val SLOW_DRAG_MILLIS = 2_000L

    /** Fast enough that Material's swipe-to-dismiss would have taken it as a fling. */
    const val FAST_FLING_MILLIS = 50L

    /** How far a Material icon button's bounds may end inside its 48dp touch target. */
    val ICON_BUTTON_INSET = 4.dp
  }
}
