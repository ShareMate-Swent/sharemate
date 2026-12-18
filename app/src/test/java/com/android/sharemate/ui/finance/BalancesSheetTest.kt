// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.espresso.Espresso
import com.android.sharemate.R
import com.android.sharemate.model.finance.Debt
import com.android.sharemate.model.finance.EqualSplit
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

/** The Balances bottom sheets: settling up, and the manual-debt form and its review. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class BalancesSheetTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val recipients = mapOf("ana" to "Ana", "ben" to "Ben", "cleo" to "Cleo")
  private var dismissed = 0
  private var paid: Long? = null

  private fun string(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

  private fun amount(cents: Long) = formatFinanceAmount(cents, Locale.US)

  private fun showManualDebt(
      original: SharedExpense? = null,
      originalDirection: ManualDebtDirection = ManualDebtDirection.I_OWE,
  ) {
    compose.setContent {
      MaterialTheme {
        ManualDebtDialog(recipients, true, { dismissed++ }, original, originalDirection) { _, _, _
          ->
          false
        }
      }
    }
  }

  /** Checks that the review row of [memberId] shows [name] and [cents], inside that row only. */
  private fun assertShare(memberId: String, name: String, cents: Long) {
    val row = hasAnyAncestor(hasTestTag(ManualDebtTestTags.share(memberId)))
    compose.onNode(row and hasText(name), useUnmergedTree = true).assertExists()
    compose.onNode(row and hasText(amount(cents)), useUnmergedTree = true).assertExists()
  }

  private fun owedToMe(vararg ids: String) {
    compose
        .onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.OWED_TO_ME))
        .performClick()
    ids.forEach { compose.onNodeWithTag(ManualDebtTestTags.debtor(it)).performClick() }
  }

  @Test
  fun settleUpSheetRejectsAnInvalidAmountWarnsAboutAnOverpaymentAndCancelDismisses() {
    compose.setContent {
      MaterialTheme {
        SettleUpDialog(Debt("me", "ana", 1200), "Ana", { dismissed++ }) {
          paid = it
          false
        }
      }
    }

    compose.onNodeWithText(string(R.string.settlement_with, "Ana")).assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_RECORD_ONLY).assertExists()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_AMOUNT).performTextReplacement("0")
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).assertIsNotEnabled()
    // Paying more than the debt is allowed, with a warning in the sheet.
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_AMOUNT).performTextReplacement("12.01")
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_OVERPAY).assertExists()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).assertIsEnabled()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_AMOUNT).performTextReplacement("5,50")
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_OVERPAY).assertDoesNotExist()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).assertIsEnabled().performClick()
    compose.onNodeWithText(string(R.string.cancel)).performClick()
    // The sheet slides down before it is dismissed.
    compose.waitForIdle()

    assertEquals(550L, paid)
    assertEquals(1, dismissed)
  }

  @Test
  fun pastingATooLongAmountOverAValidOneShowsTheErrorAndKeepsConfirmDisabled() {
    compose.setContent {
      MaterialTheme {
        SettleUpDialog(Debt("me", "ana", 5000), "Ana", { dismissed++ }) {
          paid = it
          false
        }
      }
    }
    val maximum = amount(FinanceAmounts.MAX_EXPENSE_CENTS)
    val field = compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_AMOUNT)
    field.assert(hasText("50.00"))
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).assertIsEnabled()

    // The 22 characters would read as CHF 123, and a cut of them as CHF 1: neither is accepted, and
    // the previous CHF 50.00 must not stay confirmable behind the pasted text.
    field.performTextReplacement("0".repeat(19) + "123")

    field.assert(hasText("0".repeat(19) + "123"))
    compose.onNodeWithText(string(R.string.settlement_invalid, maximum)).assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).assertIsNotEnabled()
    field.performTextReplacement("9".repeat(100_000))
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).assertIsNotEnabled()

    field.performTextReplacement("123")
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).assertIsEnabled().performClick()
    assertEquals(12300L, paid)
  }

  @Test
  fun pastingATooLongManualDebtAmountDisablesTheReview() {
    showManualDebt()
    owedToMe("ana", "ben")
    val field = compose.onNodeWithTag(ManualDebtTestTags.AMOUNT)
    field.performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsEnabled()

    field.performTextReplacement("0".repeat(19) + "123")

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsNotEnabled()
  }

  @Test
  fun directionPillMarksTheChosenSide() {
    showManualDebt()
    val iOwe = compose.onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.I_OWE))
    val owedToMe =
        compose.onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.OWED_TO_ME))

    iOwe.assertIsSelected()
    owedToMe.assertIsNotSelected()
    owedToMe.performClick()
    owedToMe.assertIsSelected()
    iOwe.assertIsNotSelected()
  }

  @Test
  fun eachOwesShowsTheEqualShareOrItsRange() {
    showManualDebt()
    owedToMe("ana", "ben")
    compose.onNodeWithTag(ManualDebtTestTags.EACH_OWES).assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.EACH_OWES).assertTextEquals(amount(500))

    compose.onNodeWithTag(ManualDebtTestTags.debtor("cleo")).performClick()

    compose
        .onNodeWithTag(ManualDebtTestTags.EACH_OWES)
        .assertTextEquals(string(R.string.manual_debt_share_range, amount(333), amount(334)))
  }

  @Test
  fun eachOwesIsHiddenWhenTheUserOwesOneMember() {
    showManualDebt()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")

    compose.onNodeWithTag(ManualDebtTestTags.EACH_OWES).assertDoesNotExist()
  }

  @Test
  fun reviewListsEachShareWithThePolicyAndBackKeepsTheForm() {
    showManualDebt()
    owedToMe("ana", "ben", "cleo")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()

    compose.onNodeWithText(string(R.string.manual_debt_review)).assertIsDisplayed()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertExists()
    // The extra cent goes to the member EqualSplit picks, shown in that member's own row.
    val shares = EqualSplit.shares(1000, recipients.keys)
    assertEquals(setOf(333L, 334L), shares.values.toSet())
    shares.forEach { (id, cents) -> assertShare(id, recipients.getValue(id), cents) }

    compose.onNodeWithText(string(R.string.back)).performClick()

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).assert(hasText("10"))
    assertEquals(0, dismissed)
  }

  @Test
  fun iOweReviewShowsOneRowWithTheFullAmount() {
    showManualDebt()
    compose.onNodeWithTag(ManualDebtTestTags.RECIPIENT).performClick()
    compose.onNodeWithText("Ben").performClick()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()

    compose.onNodeWithText(string(R.string.balances_you_owe, "Ben", amount(1000))).assertExists()
    assertShare("ben", "Ben", 1000)
    listOf("ana", "cleo").forEach {
      compose
          .onNodeWithTag(ManualDebtTestTags.share(it), useUnmergedTree = true)
          .assertDoesNotExist()
    }
  }

  @Test
  fun editFormHasItsTitleNoDirectionPickerAndReviewsTheNewSplit() {
    val debt =
        SharedExpense("manual-debt-2", "home", "me", 1000, mapOf("ana" to 500L, "ben" to 500L))
    showManualDebt(debt, ManualDebtDirection.OWED_TO_ME)

    compose.onNodeWithText(string(R.string.manual_debt_edit_title)).assertIsDisplayed()
    ManualDebtDirection.entries.forEach {
      compose.onNodeWithTag(ManualDebtTestTags.direction(it)).assertDoesNotExist()
    }
    compose.onNodeWithTag(ManualDebtTestTags.debtor("cleo")).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()

    compose.onNodeWithText(string(R.string.manual_debt_review)).assertIsDisplayed()
    EqualSplit.shares(1000, setOf("ana", "ben", "cleo")).forEach { (id, cents) ->
      assertShare(id, recipients.getValue(id), cents)
    }
  }

  @Test
  fun systemBackInTheReviewReturnsToTheFilledForm() {
    showManualDebt()
    owedToMe("ana", "ben")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertExists()

    Espresso.pressBackUnconditionally()
    compose.waitForIdle()

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).assertIsDisplayed().assert(hasText("10"))
    compose.onNodeWithTag(ManualDebtTestTags.debtor("ana")).assertIsOn()
    compose.onNodeWithTag(ManualDebtTestTags.debtor("ben")).assertIsOn()
    assertEquals(0, dismissed)
  }

  @Test
  fun swipingTheReviewDownKeepsItOpen() {
    showManualDebt()
    owedToMe("ana")
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).performTouchInput { swipeDown() }
    compose.waitForIdle()

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertIsDisplayed()
    assertEquals(0, dismissed)
  }

  @Test
  fun systemBackInTheFormStillClosesIt() {
    showManualDebt()

    Espresso.pressBackUnconditionally()
    compose.waitForIdle()

    assertEquals(1, dismissed)
  }

  @Test
  fun cancelDismissesWithoutReviewing() {
    showManualDebt()
    compose.onNodeWithText(string(R.string.cancel)).performClick()
    compose.waitForIdle()

    assertEquals(1, dismissed)
    assertNull(paid)
  }
}
