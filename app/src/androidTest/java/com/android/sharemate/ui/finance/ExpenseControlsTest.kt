// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.finance

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.R
import com.android.sharemate.model.finance.ExpenseChange
import com.android.sharemate.model.finance.SharedExpense
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExpenseControlsTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val active = expense()
  private val members = mapOf("alice" to "Alice", "bob" to "Bob")

  @Test
  fun editSavesOnlyAValidChangedAmountAndParticipantSelection() {
    val requests = mutableListOf<ExpenseChange>()
    compose.setContent {
      MaterialTheme {
        ExpenseControls(listOf(ManagedExpense(active, members, null))) { _, change ->
          requests += change
          true
        }
      }
    }
    label(R.string.expenses_manage).performClick()
    label(R.string.expense_edit).performClick()
    label(R.string.expense_save).assertIsNotEnabled()
    val amount = compose.onNode(hasSetTextAction())
    amount.performTextReplacement("0")
    label(R.string.expense_save).assertIsNotEnabled()
    amount.performTextReplacement("2,25")
    compose.onNodeWithText("Bob").performClick()
    label(R.string.expense_save).assertIsEnabled().performClick()
    assertEquals(listOf(ExpenseChange.Edit(225, setOf("alice"))), requests)
    label(R.string.expense_void).assertIsDisplayed()
  }

  @Test
  fun amountOnlyEditOmitsParticipantsChangedOnAnotherDevice() {
    var record by mutableStateOf(active)
    val requests = mutableListOf<ExpenseChange>()
    compose.setContent {
      MaterialTheme {
        ExpenseControls(listOf(ManagedExpense(record, members, null))) { _, change ->
          requests += change
          true
        }
      }
    }
    label(R.string.expenses_manage).performClick()
    label(R.string.expense_edit).performClick()
    compose.onNode(hasSetTextAction()).performTextReplacement("2.25")
    compose.runOnIdle { record = expense(participants = listOf("bob")) }
    label(R.string.expense_save).assertIsEnabled().performClick()
    assertEquals(listOf(ExpenseChange.Edit(totalCents = 225)), requests)
  }

  @Test
  fun revertingAmountKeepsLaterRemoteAmountWhenOnlyParticipantsChange() {
    var record by mutableStateOf(active)
    val requests = mutableListOf<ExpenseChange>()
    compose.setContent {
      MaterialTheme {
        ExpenseControls(listOf(ManagedExpense(record, members, null))) { _, change ->
          requests += change
          true
        }
      }
    }
    label(R.string.expenses_manage).performClick()
    compose
        .onNodeWithText(
            compose.activity.getString(R.string.expense_participants_label, "Alice, Bob"))
        .assertIsDisplayed()
    label(R.string.expense_edit).performClick()
    val amount = compose.onNode(hasSetTextAction())
    amount.performTextReplacement("1")
    amount.assertTextContains("1")
    amount.performTextReplacement("1.20")
    compose.runOnIdle { record = expense(total = 150) }
    amount.performTextReplacement("1,0")
    compose.runOnIdle { record = expense(total = 175) }
    amount.assertTextContains("1.75")
    compose.onNodeWithText("Bob").performClick()
    label(R.string.expense_save).assertIsEnabled().performClick()
    assertEquals(listOf(ExpenseChange.Edit(participants = setOf("alice"))), requests)
  }

  @Test
  fun voidAndRestoreFollowTheLedgerAndAnnouncePendingAndRejectedChanges() {
    var entry by mutableStateOf(ManagedExpense(active, members, null))
    val requests = mutableListOf<Pair<SharedExpense, ExpenseChange>>()
    compose.setContent {
      MaterialTheme {
        ExpenseControls(listOf(entry)) { record, change ->
          requests += record to change
          true
        }
      }
    }
    label(R.string.expenses_manage).performClick()
    label(R.string.expense_void).performClick()
    assertEquals(listOf(active to ExpenseChange.SetVoided(true)), requests)
    compose.runOnIdle { entry = entry.copy(feedback = ExpenseFeedback.PENDING) }
    label(R.string.expense_change_pending).assertIsDisplayed()
    label(R.string.expense_edit).assertIsNotEnabled()
    label(R.string.expense_void).assertIsNotEnabled()
    compose.runOnIdle { entry = entry.copy(feedback = ExpenseFeedback.REJECTED) }
    label(R.string.expense_change_rejected).assertIsDisplayed()
    label(R.string.expense_void).assertIsEnabled()

    val voided = expense(voidedAt = Instant.ofEpochSecond(1))
    compose.runOnIdle { entry = ManagedExpense(voided, members, null) }
    label(R.string.expense_edit).assertDoesNotExist()
    label(R.string.expense_restore).performClick()
    assertEquals(voided to ExpenseChange.SetVoided(false), requests.last())
  }

  private fun label(resource: Int) = compose.onNodeWithText(compose.activity.getString(resource))

  private fun expense(
      total: Long = 100,
      voidedAt: Instant? = null,
      participants: List<String> = listOf("alice", "bob"),
  ) =
      SharedExpense.fromParticipants(
          "receipt",
          "home",
          "alice",
          total,
          participants,
          createdAt = Instant.EPOCH,
          voidedAt = voidedAt)
}
