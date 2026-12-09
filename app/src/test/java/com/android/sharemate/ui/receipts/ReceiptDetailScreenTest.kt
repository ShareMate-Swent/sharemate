// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.staging.ReceiptDetails
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.staging.StagingTestTags
import com.android.sharemate.ui.theme.ShareMateTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The read-only detail of a saved receipt and its ⋮ menu. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w411dp-h2000dp")
class ReceiptDetailScreenTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val items =
      listOf(
          StagedItem("milk", "Milk", 2, 400),
          StagedItem("bread", "Bread", 1, 300),
          StagedItem("soap", "Soap", 1, 250, includedInExpense = false))

  private fun sharedReceipt(paidBy: String = BOB) =
      RetainedReceipt(
          InventorySubmission(
              ID,
              ALICE,
              HOME,
              items,
              expense = SharedExpense.fromParticipants(ID, HOME, paidBy, 700, listOf(ALICE, BOB))),
          ReceiptDetails(ID, ALICE, HOME, photoUri = "", scannedAtMillis = 0L, title = "Migros"),
          InventorySavePhase.CONFIRMED)

  private val privateReceipt =
      RetainedReceipt(
          InventorySubmission(ID, ALICE, HOME, items, sharing = ItemSharing.PERSONAL),
          ReceiptDetails(ID, ALICE, HOME, photoUri = "", scannedAtMillis = 0L),
          InventorySavePhase.CONFIRMED)

  private fun show(
      receipt: RetainedReceipt,
      members: Map<String, String> = mapOf(ALICE to "Alice", BOB to "Bob"),
      onReview: () -> Unit = {},
      onDelete: (() -> Unit)? = null,
      actionsEnabled: Boolean = true,
      error: Boolean = false,
  ) {
    compose.setContent {
      ShareMateTheme {
        ReceiptDetailScreen(
            receipt = receipt,
            userId = ALICE,
            members = members,
            online = true,
            onBack = {},
            onReview = onReview,
            onDelete = onDelete,
            onExpandPhoto = {},
            actionsEnabled = actionsEnabled,
            error = error)
      }
    }
  }

  private fun scrollTo(tag: String) {
    compose.onNodeWithTag(ReceiptDetailTestTags.SCREEN).performScrollToNode(hasTestTag(tag))
  }

  @Test
  fun sharedReceiptShowsItsSummaryItemsWithTagsAndTotals() {
    show(sharedReceipt())

    compose.onNodeWithTag(ReceiptDetailTestTags.STATUS).assertTextEquals("Saved")
    compose
        .onNodeWithTag(ReceiptDetailTestTags.SUMMARY_LINE)
        .assertTextContains("Paid by Bob · ", substring = true)
        .assertTextContains(" · shared with 2", substring = true)
    compose
        .onNodeWithTag(ReceiptDetailTestTags.item("milk"))
        .assert(hasAnyDescendant(hasText("Milk")))
    compose
        .onNodeWithTag(ReceiptDetailTestTags.item("milk"))
        .assert(hasAnyDescendant(hasText("Qty 2 · 4.00 CHF")))
    compose.onNodeWithTag(ReceiptDetailTestTags.itemTag("milk"), true).assertTextEquals("Shared")
    compose.onNodeWithTag(ReceiptDetailTestTags.itemTag("soap"), true).assertTextEquals("Personal")
    scrollTo(ReceiptDetailTestTags.YOUR_SHARE)
    compose
        .onNodeWithTag(ReceiptDetailTestTags.RECEIPT_TOTAL)
        .assertTextEquals("Receipt total", "9.50 CHF")
    compose
        .onNodeWithTag(ReceiptDetailTestTags.YOUR_SHARE)
        .assertTextEquals("Your share", "3.50 CHF")
    // Read-only: no switch, no add button, no confirm button of the review.
    compose.onNodeWithTag(StagingTestTags.costSharing("milk")).assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.ADD).assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).assertDoesNotExist()
  }

  @Test
  fun theCurrentUserIsCalledYouAsPayer() {
    show(sharedReceipt(paidBy = ALICE))

    compose
        .onNodeWithTag(ReceiptDetailTestTags.SUMMARY_LINE)
        .assertTextContains("Paid by You · ", substring = true)
  }

  @Test
  fun payerMissingFromTheLoadedMembersIsCalledHouseholdMember() {
    // Profiles not loaded yet, or the payer has left the household.
    show(sharedReceipt(), members = emptyMap())

    assertPayerIsAnonymous()
  }

  @Test
  fun payerWhoseNameIsOnlyTheirIdIsCalledHouseholdMember() {
    show(sharedReceipt(), members = mapOf(BOB to BOB))

    assertPayerIsAnonymous()
  }

  private fun assertPayerIsAnonymous() {
    compose
        .onNodeWithTag(ReceiptDetailTestTags.SUMMARY_LINE)
        .assertTextContains("Paid by Household member · ", substring = true)
        .assert(!hasText(BOB, substring = true))
  }

  @Test
  fun privateReceiptHasNoSharingTagsPayerOrShare() {
    show(privateReceipt)

    // In the header and in the summary card.
    compose.onAllNodesWithText("Untitled receipt").assertCountEquals(2)
    // Only the date: a private receipt has no payer and is shared with nobody.
    compose
        .onNodeWithTag(ReceiptDetailTestTags.SUMMARY_LINE)
        .assert(!hasText("Paid by", substring = true))
        .assert(!hasText("shared with", substring = true))
    compose.onNodeWithTag(ReceiptDetailTestTags.itemTag("milk"), true).assertDoesNotExist()
    compose
        .onNodeWithTag(ReceiptDetailTestTags.item("bread"))
        .assert(hasAnyDescendant(hasText("Qty 1 · 3.00 CHF")))
    scrollTo(ReceiptDetailTestTags.RECEIPT_TOTAL)
    compose
        .onNodeWithTag(ReceiptDetailTestTags.RECEIPT_TOTAL)
        .assertTextEquals("Receipt total", "9.50 CHF")
    compose.onNodeWithTag(ReceiptDetailTestTags.YOUR_SHARE).assertDoesNotExist()
  }

  @Test
  fun menuOpensTheReviewAndDeletesOnlyAfterConfirmation() {
    var reviews = 0
    var deletions = 0
    show(sharedReceipt(), onReview = { reviews++ }, onDelete = { deletions++ })

    compose.onNodeWithTag(ReceiptDetailTestTags.MORE).performClick()
    compose
        .onNodeWithTag(ReceiptDetailTestTags.REVIEW)
        .assertTextEquals("Review items")
        .performClick()
    assertEquals(1, reviews)
    compose.onNodeWithTag(ReceiptDetailTestTags.MENU).assertDoesNotExist()

    compose.onNodeWithTag(ReceiptDetailTestTags.MORE).performClick()
    compose.onNodeWithTag(ReceiptDetailTestTags.DELETE).performClick()
    assertEquals(0, deletions)
    compose.onNodeWithTag(StagingTestTags.RECEIPT_DELETE_DIALOG).assertExists()
    compose.onNodeWithText("Cancel").performClick()
    compose.onNodeWithTag(StagingTestTags.RECEIPT_DELETE_DIALOG).assertDoesNotExist()
    assertEquals(0, deletions)

    compose.onNodeWithTag(ReceiptDetailTestTags.MORE).performClick()
    compose.onNodeWithTag(ReceiptDetailTestTags.DELETE).performClick()
    compose.onNodeWithText("Delete").performClick()
    assertEquals(1, deletions)
    assertEquals(1, reviews)
  }

  @Test
  fun deleteIsHiddenFromMembersWhoDoNotOwnTheReceipt() {
    show(sharedReceipt(), onDelete = null)

    compose.onNodeWithTag(ReceiptDetailTestTags.MORE).performClick()
    compose.onNodeWithTag(ReceiptDetailTestTags.REVIEW).assertExists()
    compose.onNodeWithTag(ReceiptDetailTestTags.DELETE).assertDoesNotExist()
  }

  @Test
  fun busyReceiptCannotOpenItsMenuAndShowsAFailedChange() {
    show(sharedReceipt(), onDelete = {}, actionsEnabled = false, error = true)

    compose.onNodeWithTag(ReceiptDetailTestTags.MORE).assertIsNotEnabled()
    compose
        .onNodeWithTag(ReceiptDetailTestTags.ERROR)
        .assertTextEquals("Could not save receipt changes. Try again.")
  }

  @Test
  fun itemWithoutPriceShowsOnlyItsQuantity() {
    show(
        RetainedReceipt(
            InventorySubmission(
                ID,
                ALICE,
                HOME,
                listOf(StagedItem("eggs", "Eggs", 6, null)),
                sharing = ItemSharing.PERSONAL),
            ReceiptDetails(ID, ALICE, HOME, photoUri = "", scannedAtMillis = 0L),
            InventorySavePhase.CONFIRMED))

    compose
        .onNodeWithTag(ReceiptDetailTestTags.item("eggs"))
        .assert(hasAnyDescendant(hasText("Qty 6")))
    compose
        .onNodeWithTag(ReceiptDetailTestTags.item("eggs"))
        .assert(!hasAnyDescendant(hasText("Qty 6 · ", substring = true)))
  }

  private companion object {
    const val ID = "00000000-0000-0000-0000-000000000001"
    const val ALICE = "alice"
    const val BOB = "bob"
    const val HOME = "home"
  }
}
