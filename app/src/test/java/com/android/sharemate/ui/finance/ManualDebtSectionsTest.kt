// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.android.sharemate.R
import com.android.sharemate.model.finance.DirectExpenseRepository
import com.android.sharemate.model.finance.ManualDebtChange
import com.android.sharemate.model.finance.ManualDebtQueue
import com.android.sharemate.model.finance.PendingManualDebts
import com.android.sharemate.model.finance.SharedExpense
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The add button, the list and the dialogs of manual debts, placed apart on the Balances screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class ManualDebtSectionsTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val pending = MutableStateFlow(PendingManualDebts())
  private val changes = mutableListOf<ManualDebtChange>()
  private lateinit var model: ManualDebtViewModel
  private val recipients = mapOf("bob" to "Bob", "carol" to "Carol")

  /** Bob owes Alice, the signed-in user, 5.00: a debt Alice entered as the creditor. */
  private val bobOwesAlice =
      SharedExpense("manual-debt-entry", "home", "alice", 500, mapOf("bob" to 500L))
  private var failWrites = false

  @Before
  fun setup() {
    val queue =
        object : ManualDebtQueue {
          override fun observePending(householdId: String, submitterId: String) = pending

          override suspend fun enqueue(
              expense: SharedExpense,
              submitterId: String,
              counterpartyName: String
          ) = Unit

          override suspend fun enqueueChange(
              change: ManualDebtChange,
              submitterId: String,
              counterpartyName: String
          ) {
            if (failWrites) error("Local storage unavailable")
            changes += change
          }
        }
    val directExpenses = mock(DirectExpenseRepository::class.java)
    model = ManualDebtViewModel(queue, directExpenses, "home", "alice") { "operation" }
  }

  private fun string(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

  private fun pending(count: Int) =
      compose.activity.resources.getQuantityString(R.plurals.manual_debt_pending, count, count)

  private fun show(
      dialogs: ManualDebtDialogState,
      ownDebts: List<SharedExpense>,
      recipients: Map<String, String> = this.recipients,
      photos: Map<String, String> = mapOf("bob" to "https://photos/bob.jpg"),
  ) {
    compose.setContent {
      MaterialTheme {
        Column {
          ManualDebtAction(model, recipients, dialogs)
          ManualDebtList(model, recipients, ownDebts, photos, dialogs)
          ManualDebtDialogs(model, recipients, ownDebts, emptyMap(), dialogs)
        }
      }
    }
  }

  @Test
  fun queueStatusIsABannerAndPendingDebtsNeverBlockANewOne() {
    show(ManualDebtDialogState(), emptyList())
    compose.onNodeWithTag(ManualDebtTestTags.STATUS).assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.OPEN).assertIsEnabled()
    compose.runOnIdle { pending.value = PendingManualDebts(setOf("manual-debt-one")) }
    compose.onNodeWithText(pending(1)).assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.OPEN).assertIsEnabled()
    compose.runOnIdle {
      pending.value = PendingManualDebts(setOf("manual-debt-one", "manual-debt-two"))
    }
    compose.onNodeWithText(pending(2)).assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.OPEN).assertIsEnabled()
    // A request the device could not store is an error, and the user may try again.
    compose.runOnIdle {
      pending.value = PendingManualDebts()
      failWrites = true
      model.delete(bobOwesAlice, "Bob")
    }
    compose.onNodeWithText(string(R.string.manual_debt_queue_failed)).assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.OPEN).assertIsEnabled()
  }

  @Test
  fun aRefusalIsShownTogetherWithTheDebtsStillWaiting() {
    show(ManualDebtDialogState(), emptyList())
    compose.runOnIdle {
      pending.value = PendingManualDebts(setOf("manual-debt-one"))
      failWrites = true
      model.delete(bobOwesAlice, "Bob")
    }
    compose.onNodeWithTag(ManualDebtTestTags.STATUS).assertExists()
    compose.onNodeWithText(string(R.string.manual_debt_queue_failed)).assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.PENDING).assertExists()
    compose.onNodeWithText(pending(1)).assertExists()
  }

  @Test
  fun workOfAnOlderAppHoldsEveryChangeBackButNotNewDebts() {
    val other = SharedExpense("manual-debt-other", "home", "alice", 900, mapOf("carol" to 900L))
    show(ManualDebtDialogState(), listOf(bobOwesAlice, other))
    compose.runOnIdle { pending.value = PendingManualDebts(legacyCount = 1) }
    compose.onNodeWithText(pending(1)).assertExists()
    compose.onAllNodesWithTag(ManualDebtTestTags.EDIT).assertCountEquals(2)
    for (index in 0..1) {
      compose.onAllNodesWithTag(ManualDebtTestTags.EDIT)[index].assertIsNotEnabled()
      compose.onAllNodesWithTag(ManualDebtTestTags.DELETE)[index].assertIsNotEnabled()
    }
    compose.onNodeWithTag(ManualDebtTestTags.OPEN).assertIsEnabled()
    compose.runOnIdle { pending.value = PendingManualDebts() }
    compose.onAllNodesWithTag(ManualDebtTestTags.EDIT)[0].assertIsEnabled()
  }

  @Test
  fun aDebtWhoseChangeIsPendingCannotBeEditedOrDeletedAgainYet() {
    val other = SharedExpense("manual-debt-other", "home", "alice", 900, mapOf("carol" to 900L))
    show(ManualDebtDialogState(), listOf(bobOwesAlice, other))
    compose.onAllNodesWithTag(ManualDebtTestTags.EDIT).assertCountEquals(2)
    compose.runOnIdle { pending.value = PendingManualDebts(setOf(bobOwesAlice.id)) }
    compose.onAllNodesWithTag(ManualDebtTestTags.EDIT)[0].assertIsNotEnabled()
    compose.onAllNodesWithTag(ManualDebtTestTags.DELETE)[0].assertIsNotEnabled()
    compose.onAllNodesWithTag(ManualDebtTestTags.EDIT)[1].assertIsEnabled()
    compose.onAllNodesWithTag(ManualDebtTestTags.DELETE)[1].assertIsEnabled()
  }

  @Test
  fun addButtonOpensTheFormThroughTheSharedDialogState() {
    val dialogs = ManualDebtDialogState()
    show(dialogs, emptyList())
    compose.onNodeWithTag(ManualDebtTestTags.OPEN).performClick()
    compose.runOnIdle { assertEquals(true, dialogs.opened) }
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).assertExists()
  }

  @Test
  fun listShowsOwnDebtsWithThePhotoOfTheOtherMemberAndConfirmsADeletion() {
    val dialogs = ManualDebtDialogState()
    show(dialogs, listOf(bobOwesAlice))
    compose.onNodeWithText(string(R.string.manual_debt_own)).assertExists()
    compose.onNodeWithText("Bob").assertExists()
    compose.onNodeWithTag(BalancesTestTags.photo("bob")).assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.DELETE).performClick()
    compose.onNodeWithText(string(R.string.manual_debt_delete_title)).assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
    compose.runOnIdle {
      assertNull(dialogs.deleting)
      assertEquals(bobOwesAlice, changes.single().original)
      assertNull(changes.single().replacement)
    }
  }

  @Test
  fun listIsHiddenWithoutOwnDebts() {
    show(ManualDebtDialogState(), emptyList())
    compose.onNodeWithText(string(R.string.manual_debt_own)).assertDoesNotExist()
  }

  @Test
  fun dialogStateSurvivesSavingAndRestoring() {
    val saved =
        with(ManualDebtDialogState.Saver) {
          SaverScope { true }.save(ManualDebtDialogState(true, "edited", "deleted"))
        }
    val restored = ManualDebtDialogState.Saver.restore(requireNotNull(saved))!!
    assertEquals(true, restored.opened)
    assertEquals("edited", restored.editing)
    assertEquals("deleted", restored.deleting)
  }

  @Test
  fun aDebtWithSeveralDebtorsShowsThePhotoOfTheFirstNameInItsTitle() {
    // The user IDs sort the other way round from the names: "a-zoe" before "z-ann".
    val debt =
        SharedExpense("split", "home", "alice", 1000, mapOf("z-ann" to 500L, "a-zoe" to 500L))
    show(
        ManualDebtDialogState(),
        listOf(debt),
        recipients = mapOf("z-ann" to "Ann", "a-zoe" to "Zoe"),
        photos = mapOf("z-ann" to "https://photos/ann.jpg", "a-zoe" to "https://photos/zoe.jpg"))

    compose.onNodeWithText("Ann, Zoe").assertExists()
    compose.onNodeWithTag(BalancesTestTags.photo("z-ann")).assertExists()
    compose.onNodeWithTag(BalancesTestTags.photo("a-zoe")).assertDoesNotExist()
  }

  @Test
  fun closeAllClosesEveryDialog() {
    val dialogs = ManualDebtDialogState(opened = true, editing = "one", deleting = "two")

    dialogs.closeAll()

    assertEquals(false, dialogs.opened)
    assertNull(dialogs.editing)
    assertNull(dialogs.deleting)
  }
}
