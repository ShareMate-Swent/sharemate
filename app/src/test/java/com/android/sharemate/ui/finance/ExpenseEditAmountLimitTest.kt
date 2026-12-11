// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.android.sharemate.R
import com.android.sharemate.model.finance.FinanceAmounts
import com.android.sharemate.model.finance.SharedExpense
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The amount field of the expense edit dialog keeps at most [FinanceAmounts.MAX_INPUT_LENGTH]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class ExpenseEditAmountLimitTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val members = mapOf("alice" to "Alice", "bob" to "Bob")
  private val expense =
      SharedExpense.fromParticipants(
          "receipt", "home", "alice", 100, listOf("alice", "bob"), createdAt = Instant.EPOCH)

  private fun openEditDialog() {
    compose.setContent {
      MaterialTheme {
        ExpenseControls(listOf(ManagedExpense(expense, members, null))) { _, _ -> true }
      }
    }
    label(R.string.expenses_manage).performClick()
    label(R.string.expense_edit).performClick()
  }

  private fun label(resource: Int) = compose.onNodeWithText(compose.activity.getString(resource))

  @Test
  fun amountTextIsCutToTheAmountLimit() {
    openEditDialog()

    compose
        .onNode(hasSetTextAction())
        .performTextReplacement("1".repeat(FinanceAmounts.MAX_INPUT_LENGTH + 5))

    compose.onNode(hasSetTextAction()).assert(hasText("1".repeat(FinanceAmounts.MAX_INPUT_LENGTH)))
  }

  @Test
  fun amountWithinTheLimitIsKeptAsTyped() {
    openEditDialog()

    compose.onNode(hasSetTextAction()).performTextReplacement("2,25")

    compose.onNode(hasSetTextAction()).assert(hasText("2,25"))
  }
}
