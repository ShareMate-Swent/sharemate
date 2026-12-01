// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.fridge

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import com.android.sharemate.model.item.ExpiryStatus
import com.android.sharemate.model.item.Item
import com.android.sharemate.resources.C
import com.android.sharemate.ui.SYNC_INDICATOR_DELAY_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks the visible pending badge and its accessibility description. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FridgePendingIndicatorTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun pendingBadgeAndDescriptionAppearThenDisappearOnConfirmation() {
    val indicators = PendingItemIndicators(CoroutineScope(SupervisorJob() + Dispatchers.Default))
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
    compose.runOnIdle { indicators.update(setOf(item.id)) }
    compose.mainClock.advanceTimeBy(SYNC_INDICATOR_DELAY_MS + 100)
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
  }
}
