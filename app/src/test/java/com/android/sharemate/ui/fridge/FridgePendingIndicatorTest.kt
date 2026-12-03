// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import com.android.sharemate.model.item.ExpiryStatus
import com.android.sharemate.model.item.Item
import com.android.sharemate.resources.C
import com.android.sharemate.ui.PendingIndicators
import com.android.sharemate.ui.SYNC_INDICATOR_DELAY_MS
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks the visible pending badge and its accessibility description. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@OptIn(ExperimentalCoroutinesApi::class)
class FridgePendingIndicatorTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun pendingBadgeAndDescriptionAppearThenDisappearOnConfirmation() {
    val scope = TestScope(StandardTestDispatcher())
    val indicators = PendingIndicators(scope) { scope.testScheduler.currentTime }
    val item = Item(id = "milk", name = "Milk", householdId = "household-1")
    compose.setContent {
      FridgeItem(
          item = item,
          expiryStatus = ExpiryStatus.NORMAL,
          ownership = ItemOwnership(item.sharing),
          pendingItemIndicators = indicators)
    }

    val badge = compose.onNodeWithTag(C.Tag.fridge_pending_prefix + item.id)
    badge.assertDoesNotExist()
    compose.runOnIdle {
      indicators.update(setOf(item.id))
      scope.testScheduler.runCurrent()
      scope.testScheduler.advanceTimeBy(SYNC_INDICATOR_DELAY_MS)
      scope.testScheduler.runCurrent()
    }
    compose.waitForIdle()
    compose.waitUntil(5_000) {
      compose
          .onAllNodesWithTag(C.Tag.fridge_pending_prefix + item.id)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    badge.assertIsDisplayed()
    compose
        .onNodeWithTag(C.Tag.fridge_item_prefix + item.id)
        .assertContentDescriptionEquals("Milk, Personal, Owner: Unknown owner, Sync pending")

    compose.runOnIdle { indicators.update(emptySet()) }
    badge.assertDoesNotExist()
    compose.runOnIdle { scope.cancel() }
  }
}
