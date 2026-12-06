// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.android.sharemate.R
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.image.TemporaryPhotoStore
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.receipt.AndroidReceiptPhotoStore
import com.android.sharemate.model.receipt.ReceiptReader
import com.android.sharemate.model.staging.AndroidInventorySubmissionStore
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.model.sync.SyncStatus
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.sync.LocalSyncStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The receipts screen reads the shared sync status; it no longer reads the network itself. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ReceiptSyncStatusTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun aPendingReceiptShowsWaitingToSyncOnlyWhileTheSharedStatusIsOffline() {
    val context = compose.activity.applicationContext
    val store = AndroidInventorySubmissionStore(context, Dispatchers.Main.immediate)
    runBlocking {
      store.save(
          InventorySubmission(
              "00000000-0000-0000-0000-000000000001",
              OWNER,
              HOME,
              listOf(StagedItem("milk", "Milk", 1, 100))))
    }
    var status by mutableStateOf<SyncStatus>(SyncStatus.Offline)
    compose.setContent {
      CompositionLocalProvider(LocalSyncStatus provides status) {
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
              purchaseReview = null)
        }
      }
    }
    compose.waitForIdle()
    compose.onNodeWithText(context.getString(R.string.receipt_badge_offline)).assertIsDisplayed()

    status = SyncStatus.Syncing
    compose.waitForIdle()
    compose.onNodeWithText(context.getString(R.string.receipt_badge_pending)).assertIsDisplayed()
  }

  private companion object {
    const val OWNER = "owner"
    const val HOME = "home"
  }
}
