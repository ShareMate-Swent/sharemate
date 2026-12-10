// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.receipts

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.android.sharemate.R
import com.android.sharemate.model.catalog.CategorySuggester
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.image.TemporaryPhotoStore
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.receipt.AndroidReceiptPhotoStore
import com.android.sharemate.model.receipt.ReceiptReader
import com.android.sharemate.model.staging.AndroidInventorySubmissionStore
import com.android.sharemate.model.staging.ReceiptDetails
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.staging.StagingTestTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Saved receipts open their detail before the review; drafts open the review straight away. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ReceiptDetailNavigationTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private fun showHistory(
      vararg submissions: InventorySubmission,
      details: List<ReceiptDetails> = emptyList(),
  ) {
    val context = compose.activity.applicationContext
    val store = AndroidInventorySubmissionStore(context, Dispatchers.Main.immediate)
    runBlocking {
      submissions.forEach { store.save(it) }
      details.forEach { store.saveDetails(it) }
    }
    compose.setContent {
      MaterialTheme {
        val photo: PhotoPickerViewModel =
            viewModel(
                factory =
                    viewModelFactory {
                      initializer {
                        PhotoPickerViewModel(
                            mock(TemporaryPhotoStore::class.java), SavedStateHandle())
                      }
                    })
        val history: ReceiptHistoryViewModel =
            viewModel(
                factory =
                    viewModelFactory {
                      initializer {
                        ReceiptHistoryViewModel(
                            mock(ItemRepository::class.java),
                            store,
                            AndroidReceiptPhotoStore(context, Dispatchers.Main.immediate),
                            OWNER,
                            HOME,
                            expenses = mock(ExpenseSubmissionRepository::class.java),
                            synchronization =
                                ReceiptHistorySync(store, EmptyReceiptCloud, OWNER, HOME),
                            now = { 0L })
                      }
                    })
        ReceiptHistoryFlow(
            photo,
            ReceiptReader { emptyList() },
            history,
            sharedHousehold = false,
            showBalances = false,
            onOpenBalances = {},
            onPurchase = null,
            itemRepository = mock(ItemRepository::class.java),
            expenseRepository = null,
            userId = OWNER,
            householdId = HOME,
            purchaseReview = null,
            categorySuggester =
                CategorySuggester { if (it == chips.name) ItemCategory.PANTRY else null })
      }
    }
    compose.waitForIdle()
  }

  private fun assertShown(tag: String) {
    compose.waitUntil(5_000) {
      compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }
  }

  @Test
  fun savedReceiptReviewSkipsSuggestionsAndBackReturnsToItsDetailThenTheList() {
    showHistory(InventorySubmission(SAVED, OWNER, HOME, listOf(chips)))

    compose.onNodeWithTag(ReceiptDashboardTestTags.card(SAVED)).performClick()
    assertShown(ReceiptDetailTestTags.SCREEN)
    compose.onNodeWithTag(StagingTestTags.CONFIRM).assertDoesNotExist()

    compose.onNodeWithTag(ReceiptDetailTestTags.MORE).performClick()
    compose.onNodeWithTag(ReceiptDetailTestTags.REVIEW).performClick()
    assertShown(StagingTestTags.CONFIRM)
    compose.onNodeWithTag(ReceiptDetailTestTags.SCREEN).assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.item(chips.id)).assertExists()
    compose
        .onNodeWithText(compose.activity.getString(R.string.fridge_category_pantry))
        .assertDoesNotExist()

    // Back from the unchanged review returns to the detail it was opened from.
    compose.onNodeWithTag(StagingTestTags.BACK).performClick()
    assertShown(ReceiptDetailTestTags.SCREEN)
    compose.onNodeWithTag(StagingTestTags.CONFIRM).assertDoesNotExist()

    compose.onNodeWithTag(ReceiptDetailTestTags.BACK).performClick()
    assertShown(ReceiptDashboardTestTags.card(SAVED))
    compose.onNodeWithTag(ReceiptDetailTestTags.SCREEN).assertDoesNotExist()
  }

  @Test
  fun draftWithOnlyAutomaticSuggestionsReturnsToTheListWithoutAskingToSave() {
    showHistory(InventorySubmission(DRAFT, OWNER, HOME, listOf(chips), draft = true))

    compose.onNodeWithTag(ReceiptDashboardTestTags.card(DRAFT)).performClick()
    assertShown(StagingTestTags.CONFIRM)
    compose.onNodeWithTag(ReceiptDetailTestTags.SCREEN).assertDoesNotExist()
    compose
        .onNodeWithText(compose.activity.getString(R.string.fridge_category_pantry))
        .assertExists()

    compose.onNodeWithTag(StagingTestTags.BACK).performClick()
    assertShown(ReceiptDashboardTestTags.card(DRAFT))
    compose.onNodeWithTag(ReceiptDashboardTestTags.SAVE_DRAFT).assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).assertDoesNotExist()
  }

  @Test
  fun ownerDeletesASavedReceiptFromItsDetailAndReturnsToTheList() {
    // Saved details mark the receipt as confirmed, which deletion requires.
    showHistory(
        InventorySubmission(SAVED, OWNER, HOME, listOf(StagedItem("milk", "Milk", 1, 100))),
        details = listOf(ReceiptDetails(SAVED, OWNER, HOME, "", 1, savedAtMillis = 2)))

    compose.onNodeWithTag(ReceiptDashboardTestTags.card(SAVED)).performClick()
    assertShown(ReceiptDetailTestTags.SCREEN)
    compose.onNodeWithTag(ReceiptDetailTestTags.MORE).performClick()
    compose.onNodeWithTag(ReceiptDetailTestTags.DELETE).performClick()
    compose.onNodeWithText("Delete").performClick()

    compose.waitUntil(5_000) {
      compose.onAllNodes(hasTestTag(ReceiptDetailTestTags.SCREEN)).fetchSemanticsNodes().isEmpty()
    }
    compose.onNodeWithTag(ReceiptDashboardTestTags.card(SAVED)).assertDoesNotExist()
  }

  private companion object {
    val chips = StagedItem("chips", "chips salee", priceCents = 100)
    const val OWNER = "owner"
    const val HOME = "home"
    const val SAVED = "00000000-0000-0000-0000-000000000001"
    const val DRAFT = "00000000-0000-0000-0000-000000000002"
  }
}
