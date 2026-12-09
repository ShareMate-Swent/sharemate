// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick

/** Whether the detail of a saved receipt is shown. */
private fun ComposeTestRule.detailShown(): Boolean {
  waitForIdle()
  return onAllNodesWithTag(ReceiptDetailTestTags.SCREEN).fetchSemanticsNodes().isNotEmpty()
}

/**
 * After a tap on a receipt of the list: a saved receipt opens its detail first, so this opens its
 * review through "Review items" of the ⋮ menu. A draft already shows its review; nothing is done.
 */
internal fun ComposeTestRule.reviewFromDetailIfShown() {
  if (!detailShown()) return
  onNodeWithTag(ReceiptDetailTestTags.MORE).performClick()
  onNodeWithTag(ReceiptDetailTestTags.REVIEW).performClick()
}

/**
 * Back from a review opened through a receipt's detail leads to that detail: this goes on to the
 * list. Nothing is done when no detail is shown.
 */
internal fun ComposeTestRule.leaveDetailIfShown() {
  if (detailShown()) onNodeWithTag(ReceiptDetailTestTags.BACK).performClick()
}
