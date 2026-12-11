// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.android.sharemate.R
import com.android.sharemate.model.finance.FinanceAmounts
import com.android.sharemate.model.finance.ManualDebtDirection
import com.android.sharemate.model.finance.SharedExpense
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class ManualDebtDialogTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private var recipients by mutableStateOf(mapOf("ben" to "Ben", "ana" to "Ana"))
  private var confirmed: Triple<Set<String>, Long, ManualDebtDirection>? = null
  private var dismissed = 0

  private fun show(
      enabled: Boolean = true,
      original: SharedExpense? = null,
      originalDirection: ManualDebtDirection = ManualDebtDirection.I_OWE
  ) {
    compose.setContent {
      MaterialTheme {
        ManualDebtDialog(recipients, enabled, { dismissed++ }, original, originalDirection) {
            members,
            cents,
            direction ->
          confirmed = Triple(members, cents, direction)
          false
        }
      }
    }
  }

  private fun string(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

  private fun amount(cents: Long) = formatFinanceAmount(cents, Locale.US)

  private fun owedToMe(vararg ids: String) {
    compose
        .onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.OWED_TO_ME))
        .performClick()
    ids.forEach { compose.onNodeWithTag(ManualDebtTestTags.debtor(it)).performClick() }
  }

  @Test
  fun totalBelowOneCentPerDebtorIsRejected() {
    show()
    owedToMe("ana", "ben")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("0.01")

    compose
        .onNodeWithText(string(R.string.manual_debt_too_small, amount(2)), useUnmergedTree = true)
        .assertExists()
    compose
        .onNodeWithTag(ManualDebtTestTags.SPLIT_HINT, useUnmergedTree = true)
        .assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsNotEnabled()

    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("0.02")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsEnabled()
  }

  @Test
  fun amountTextIsCutToTheAmountLimit() {
    show()
    owedToMe("ana")
    compose
        .onNodeWithTag(ManualDebtTestTags.AMOUNT)
        .performTextReplacement("1".repeat(FinanceAmounts.MAX_INPUT_LENGTH + 5))

    compose
        .onNodeWithTag(ManualDebtTestTags.AMOUNT)
        .assert(hasText("1".repeat(FinanceAmounts.MAX_INPUT_LENGTH)))
  }

  @Test
  fun invalidAmountShowsTheLimitAndBlocksReview() {
    show()
    owedToMe("ana")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("1.234")

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsNotEnabled()
    compose
        .onNodeWithTag(ManualDebtTestTags.SPLIT_HINT, useUnmergedTree = true)
        .assertDoesNotExist()
  }

  @Test
  fun severalDebtorsAreReviewedAsAnEqualSplitAndConfirmedTogether() {
    show()
    owedToMe("ben", "ana")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()

    compose
        .onNodeWithText(string(R.string.manual_debt_owe_you_split, "Ana, Ben", amount(1000)))
        .assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()

    assertEquals(Triple(setOf("ben", "ana"), 1000L, ManualDebtDirection.OWED_TO_ME), confirmed)
  }

  @Test
  fun goingBackFromTheReviewKeepsTheFormAndUncheckingRemovesADebtor() {
    show()
    owedToMe("ana", "ben")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("5")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithText(string(R.string.back)).performClick()

    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.debtor("ben")).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithText(string(R.string.manual_debt_owes_you, "Ana", amount(500))).assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()

    assertEquals(Triple(setOf("ana"), 500L, ManualDebtDirection.OWED_TO_ME), confirmed)
    assertEquals(0, dismissed)
  }

  @Test
  fun disabledDialogNeverReviewsAndCancelDismisses() {
    show(enabled = false)
    owedToMe("ana")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("5")

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsNotEnabled()
    compose.onNodeWithText(string(R.string.cancel)).performClick()
    compose.waitForIdle()

    assertEquals(1, dismissed)
    assertNull(confirmed)
  }

  @Test
  fun memberLeavingDuringReviewReopensTheFormInsteadOfSavingADifferentSplit() {
    show()
    owedToMe("ana", "ben")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).assertExists()

    compose.runOnIdle { recipients = mapOf("ana" to "Ana") }

    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).assertExists()
    assertNull(confirmed)
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose
        .onNodeWithText(string(R.string.manual_debt_owes_you, "Ana", amount(1000)))
        .assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
    assertEquals(Triple(setOf("ana"), 1000L, ManualDebtDirection.OWED_TO_ME), confirmed)
  }

  @Test
  @Config(qualifiers = "en-rUS-w320dp-h400dp")
  fun largeHouseholdKeepsTheLastMemberAndTheAmountReachableOnAShortScreen() {
    recipients = (1..30).associate { "m%02d".format(it) to "Member %02d".format(it) }
    show()
    compose
        .onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.OWED_TO_ME))
        .performClick()

    compose.onNodeWithTag(ManualDebtTestTags.debtor("m30")).performScrollTo().performClick()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performScrollTo().assertIsDisplayed()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("3")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()

    assertEquals(Triple(setOf("m30"), 300L, ManualDebtDirection.OWED_TO_ME), confirmed)
  }

  @Test
  fun editingAnIOweDebtHidesTheDirectionAndNeedsAChangeBeforeReview() {
    val debt = SharedExpense("manual-debt-1", "home", "ben", 1000, mapOf("me" to 1000L))
    show(original = debt)

    compose
        .onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.OWED_TO_ME))
        .assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsNotEnabled()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("12.50")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()

    assertEquals(Triple(setOf("ben"), 1250L, ManualDebtDirection.I_OWE), confirmed)
  }

  @Test
  fun editingAnOwedToMeDebtStartsFromItsDebtorsAndKeepsTheDirection() {
    val debt =
        SharedExpense("manual-debt-2", "home", "me", 1000, mapOf("ana" to 500L, "ben" to 500L))
    show(original = debt, originalDirection = ManualDebtDirection.OWED_TO_ME)

    compose
        .onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.I_OWE))
        .assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsNotEnabled()
    compose.onNodeWithTag(ManualDebtTestTags.debtor("ben")).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose
        .onNodeWithText(
            string(
                R.string.manual_debt_change_summary,
                string(R.string.manual_debt_owe_you_split, "Ana, Ben", amount(1000)),
                string(R.string.manual_debt_owes_you, "Ana", amount(1000))))
        .assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()

    assertEquals(Triple(setOf("ana"), 1000L, ManualDebtDirection.OWED_TO_ME), confirmed)
  }

  @Test
  fun everyDebtorRowHasTheMinimumTouchTargetHeight() {
    show()
    owedToMe()

    listOf("ana", "ben").forEach {
      compose.onNodeWithTag(ManualDebtTestTags.debtor(it)).assertHeightIsAtLeast(48.dp)
    }
  }

  @Test
  fun theReviewedMembersSurviveRecreation() {
    val restoration = StateRestorationTester(compose)
    restoration.setContent {
      MaterialTheme {
        ManualDebtDialog(recipients, true, { dismissed++ }) { members, cents, direction ->
          confirmed = Triple(members, cents, direction)
          false
        }
      }
    }
    owedToMe("ana", "ben")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()

    restoration.emulateSavedInstanceStateRestore()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()

    assertEquals(Triple(setOf("ana", "ben"), 1000L, ManualDebtDirection.OWED_TO_ME), confirmed)
  }
}
