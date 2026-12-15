// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.android.sharemate.R
import com.android.sharemate.model.finance.BalanceCalculator
import com.android.sharemate.model.finance.Debt
import com.android.sharemate.model.finance.HouseholdFinanceSnapshot
import com.android.sharemate.model.finance.SharedExpense
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class BalancesScreenTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private var state by mutableStateOf<BalancesUiState>(BalancesUiState.Loading)
  private var retries = 0

  private val settled = mutableListOf<Debt>()

  private fun show() {
    compose.setContent { MaterialTheme { BalancesScreen(state, { retries++ }) } }
  }

  private fun showWithSlots() {
    compose.setContent {
      MaterialTheme {
        BalancesScreen(
            state,
            { retries++ },
            onSettle = { settled += it },
            actions = { Text("Add-debt slot") },
            footer = { Text("Manual-debts slot") })
      }
    }
  }

  private fun string(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

  /** Alice paid 30.00, split between Bob and Carol: both owe Alice 15.00. */
  private val aliceIsOwedByBobAndCarol =
      BalanceCalculator.calculate(
          HouseholdFinanceSnapshot(
              "home",
              listOf(
                  SharedExpense(
                      "e", "home", "alice", 3000, mapOf("bob" to 1500L, "carol" to 1500L))),
              emptyList()),
          listOf("alice", "bob", "carol"))

  private val names = mapOf("alice" to "Alice", "bob" to "Bob", "carol" to "Carol")

  @Test
  fun loadingErrorRetryAndUnavailableNeverShowAnOldSummary() {
    show()
    compose.onNodeWithTag(BalancesTestTags.LOADING).assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertDoesNotExist()
    compose.runOnIdle { state = BalancesUiState.Error }
    compose.onNodeWithTag(BalancesTestTags.LOADING).assertDoesNotExist()
    compose.onNodeWithText(compose.activity.getString(R.string.balances_error)).assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.RETRY).performClick()
    assertEquals(1, retries)
    compose.runOnIdle { state = BalancesUiState.Unavailable }
    compose
        .onNodeWithText(compose.activity.getString(R.string.balances_unavailable))
        .assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.RETRY).assertDoesNotExist()
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertDoesNotExist()
  }

  @Test
  fun showsOwnSignedBalanceAndBothDebtDirectionsWithUnambiguousMemberLabels() {
    val summary =
        BalanceCalculator.calculate(
            HouseholdFinanceSnapshot(
                "home",
                listOf(SharedExpense("one", "home", "alice", 1500, mapOf("bob" to 1500L))),
                emptyList()),
            listOf("alice", "bob"))
    state = BalancesUiState.Ready("bob", summary, mapOf("alice" to "Alice"))
    show()
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("15.00", substring = true)
    compose.onNodeWithText("You owe Alice", substring = true).assertIsDisplayed()
    // The hero amount and the debt tag.
    compose.onAllNodesWithText("-15.00 CHF", useUnmergedTree = true).assertCountEquals(2)
    compose.runOnIdle { state = BalancesUiState.Ready("alice", summary, mapOf("bob" to "Bob")) }
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextEquals("+15.00 CHF")
    // The hero amount and the debt tag.
    compose.onAllNodesWithText("+15.00 CHF", useUnmergedTree = true).assertCountEquals(2)
    compose.onNodeWithText("Bob").assertIsDisplayed()
    compose.onNodeWithText(string(R.string.balances_row_owes_you)).assertIsDisplayed()
    compose.runOnIdle { state = BalancesUiState.Error }
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertDoesNotExist()
    compose.onNodeWithText("Bob").assertDoesNotExist()
  }

  @Test
  fun emptyHouseholdShowsZeroAndNoOutstandingDebtsAndHidesCopyRepayments() {
    state =
        BalancesUiState.Ready(
            "alice",
            BalanceCalculator.calculate(
                HouseholdFinanceSnapshot("home", emptyList(), emptyList()), listOf("alice")))
    show()
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("0.00", substring = true)
    compose.onNodeWithText(compose.activity.getString(R.string.balances_empty)).assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.COPY_REPAYMENTS).assertDoesNotExist()
  }

  @Test
  fun hidesCopyRepaymentsWhenClipboardServiceIsUnavailable() {
    val contextWithoutClipboard =
        object : ContextWrapper(compose.activity) {
          override fun getSystemService(name: String): Any? =
              if (name == Context.CLIPBOARD_SERVICE) null else super.getSystemService(name)
        }
    state = BalancesUiState.Ready("bob", aliceIsOwedByBobAndCarol, names)
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(LocalContext provides contextWithoutClipboard) {
          BalancesScreen(state, {})
        }
      }
    }

    compose.onNodeWithText(string(R.string.balances_row_you_owe, "Alice")).assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.COPY_REPAYMENTS).assertDoesNotExist()
  }

  @Test
  fun copyRepaymentsIncludesEveryDebtAndUsesDisplayNamesOrTheUnknownMemberLabel() {
    state = BalancesUiState.Ready("bob", aliceIsOwedByBobAndCarol, names - "carol")
    show()
    compose
        .onNodeWithTag(BalancesTestTags.LIST)
        .performScrollToNode(hasTestTag(BalancesTestTags.COPY_REPAYMENTS))
    compose.onNodeWithTag(BalancesTestTags.COPY_REPAYMENTS).performClick()

    compose.runOnIdle {
      val clipboard =
          requireNotNull(compose.activity.getSystemService(ClipboardManager::class.java))
      assertEquals(
          "Bob owes 15.00 CHF to Alice\nHousehold member owes 15.00 CHF to Alice",
          clipboard.primaryClip?.getItemAt(0)?.text?.toString())
      assertEquals(string(R.string.balances_repayments_copied), ShadowToast.getTextOfLatestToast())
    }
  }

  @Test
  @Config(sdk = [34])
  fun copyRepaymentsMarksClipboardAsSensitiveAndSkipsLegacyToastOnAndroid14() {
    state = BalancesUiState.Ready("bob", aliceIsOwedByBobAndCarol, names)
    show()
    val initialToasts = compose.runOnIdle { ShadowToast.shownToastCount() }
    compose
        .onNodeWithTag(BalancesTestTags.LIST)
        .performScrollToNode(hasTestTag(BalancesTestTags.COPY_REPAYMENTS))
    compose.onNodeWithTag(BalancesTestTags.COPY_REPAYMENTS).performClick()

    compose.runOnIdle {
      val clipboard =
          requireNotNull(compose.activity.getSystemService(ClipboardManager::class.java))
      val clip = requireNotNull(clipboard.primaryClip)
      assertEquals(
          "Bob owes 15.00 CHF to Alice\nCarol owes 15.00 CHF to Alice",
          clip.getItemAt(0).text.toString())
      assertTrue(
          requireNotNull(clip.description.extras).getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
      assertEquals(initialToasts, ShadowToast.shownToastCount())
    }
  }

  @Test
  fun repaymentTextUsesTheFallbackForBlankAndMissingNamesAndLocalizesAmounts() {
    val debts = listOf(Debt("blank", "missing", 125), Debt("missing", "blank", 250))
    val summary =
        formatRepaymentSummary(debts, mapOf("blank" to " "), "Household member", Locale.FRANCE) {
            debtor,
            amount,
            creditor ->
          "$debtor owes $amount to $creditor"
        }

    assertEquals(
        "Household member owes 1,25 CHF to Household member\n" +
            "Household member owes 2,50 CHF to Household member",
        summary)
  }

  @Test
  fun missingMemberNameUsesAGenericLabelWithoutExposingTheId() {
    state =
        BalancesUiState.Ready(
            "alice",
            BalanceCalculator.calculate(
                HouseholdFinanceSnapshot(
                    "home",
                    listOf(
                        SharedExpense(
                            "e", "home", "opaque-user-id", 1500, mapOf("alice" to 1500L))),
                    emptyList()),
                listOf("alice", "opaque-user-id")))
    show()
    compose.onNodeWithText("You owe Household member", substring = true).assertIsDisplayed()
    compose.onNodeWithText("opaque-user-id", substring = true).assertDoesNotExist()
    compose.runOnIdle { state = BalancesUiState.Offline }
    compose.onNodeWithTag(BalancesTestTags.RETRY).assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertDoesNotExist()
    compose.runOnIdle { state = BalancesUiState.InvalidData }
    compose.onNodeWithTag(BalancesTestTags.RETRY).assertDoesNotExist()
  }

  @Test
  fun heroShowsOnlyTheSignedOwnBalanceWithoutADirectionLabel() {
    state = BalancesUiState.Ready("bob", aliceIsOwedByBobAndCarol, names)
    show()
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextEquals("-15.00 CHF")
    compose.onNodeWithText("You owe").assertDoesNotExist()
    compose.runOnIdle { state = BalancesUiState.Ready("alice", aliceIsOwedByBobAndCarol, names) }
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextEquals("+30.00 CHF")
    compose.onNodeWithText("You are owed").assertDoesNotExist()
    compose.runOnIdle {
      state =
          BalancesUiState.Ready(
              "alice",
              BalanceCalculator.calculate(
                  HouseholdFinanceSnapshot("home", emptyList(), emptyList()), listOf("alice")))
    }
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextEquals("0.00 CHF")
    compose.onNodeWithText("All settled up").assertDoesNotExist()
  }

  @Test
  fun debtBetweenOtherMembersNamesBothAndShowsTheDebtorsPhotoOrPlaceholder() {
    state =
        BalancesUiState.Ready(
            "bob", aliceIsOwedByBobAndCarol, names, mapOf("alice" to "https://photos/alice.jpg"))
    show()
    // Bob's own debt shows Alice, the creditor, with her photo.
    compose.onNodeWithText(string(R.string.balances_row_you_owe, "Alice")).assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.photo("alice")).assertExists()
    // Carol's debt to Alice is between two other members: Carol has no photo.
    compose.onNodeWithText(string(R.string.balances_row_between, "Carol", "Alice")).assertExists()
    compose.onNodeWithText(string(R.string.balances_row_between_subtitle)).assertExists()
    compose.onNodeWithTag(BalancesTestTags.placeholder("carol")).assertExists()
    compose.onNodeWithTag(BalancesTestTags.photo("carol")).assertDoesNotExist()
    // Neither side is Bob, so Carol's debt shows its size with no sign, in the same CHF-after
    // format.
    compose.onNodeWithText("15.00 CHF", useUnmergedTree = true).assertExists()
    compose.onNodeWithText("CHF15.00", useUnmergedTree = true).assertDoesNotExist()
  }

  @Test
  fun settleUpIsOfferedOnlyOnTheDebtTheUserOwes() {
    state = BalancesUiState.Ready("bob", aliceIsOwedByBobAndCarol, names)
    showWithSlots()
    assertEquals(1, compose.onAllNodesWithTag(BalancesTestTags.SETTLE).fetchSemanticsNodes().size)
    compose.onNodeWithTag(BalancesTestTags.SETTLE).performClick()
    assertEquals(listOf(Debt("bob", "alice", 1500)), settled)
    compose.runOnIdle { state = BalancesUiState.Ready("alice", aliceIsOwedByBobAndCarol, names) }
    compose.onNodeWithTag(BalancesTestTags.SETTLE).assertDoesNotExist()
  }

  @Test
  fun settleUpIsHiddenOnADebtThatCannotBeSettled() {
    state = BalancesUiState.Ready("bob", aliceIsOwedByBobAndCarol, names)
    compose.setContent {
      MaterialTheme {
        BalancesScreen(state, {}, onSettle = { settled += it }, canSettleDebt = { false })
      }
    }

    compose.onNodeWithText("Alice").assertExists()
    compose.onNodeWithTag(BalancesTestTags.SETTLE).assertDoesNotExist()
  }

  @Test
  fun settlementHistoryFollowsTheFooter() {
    state = BalancesUiState.Ready("bob", aliceIsOwedByBobAndCarol, names)
    compose.setContent {
      MaterialTheme {
        BalancesScreen(
            state,
            {},
            footer = { Text("Manual-debts slot") },
            settlementHistory = { item { Text("History slot") } })
      }
    }

    compose.onNodeWithTag(BalancesTestTags.LIST).performScrollToNode(hasText("History slot"))
    val footer = compose.onNodeWithText("Manual-debts slot").fetchSemanticsNode().boundsInRoot
    val history = compose.onNodeWithText("History slot").fetchSemanticsNode().boundsInRoot
    assertTrue(history.top >= footer.bottom)
  }

  @Test
  fun actionsAndFooterStayAvailableWhenOffline() {
    state = BalancesUiState.Ready("bob", aliceIsOwedByBobAndCarol, names)
    showWithSlots()
    compose.onNodeWithText("Add-debt slot").assertExists()
    compose.onNodeWithTag(BalancesTestTags.LIST).performScrollToNode(hasText("Manual-debts slot"))
    compose.onNodeWithText("Manual-debts slot").assertIsDisplayed()
    compose.runOnIdle { state = BalancesUiState.Offline }
    compose.onNodeWithText("Add-debt slot").assertExists()
    compose.onNodeWithText("Manual-debts slot").assertExists()
    compose.onNodeWithText(string(R.string.balances_offline)).assertExists()
  }

  @Test
  fun integerCentFormattingPreservesLongLimitsAndUsesLocale() {
    val minimum = formatFinanceAmount(Long.MIN_VALUE, Locale.US)
    assertTrue(minimum.contains("-"))
    assertTrue(minimum.endsWith("92,233,720,368,547,758.08"))
    assertTrue(formatFinanceAmount(Long.MAX_VALUE, Locale.US).endsWith("92,233,720,368,547,758.07"))
    assertTrue(formatFinanceAmount(1, Locale.US).endsWith("0.01"))
    assertTrue(formatFinanceAmount(1500, Locale.FRANCE).contains("15,00"))
  }

  @Test
  fun signedFormattingPutsTheSignBeforeAndTheCurrencyAfterTheNumber() {
    assertEquals("+555.00 CHF", formatSignedFinanceAmount(55_500, Locale.US))
    assertEquals("-5,555.00 CHF", formatSignedFinanceAmount(-555_500, Locale.US))
    assertEquals("0.00 CHF", formatSignedFinanceAmount(0, Locale.US))
    assertEquals("-0.01 CHF", formatSignedFinanceAmount(-1, Locale.US))
    assertEquals(
        "-92,233,720,368,547,758.08 CHF", formatSignedFinanceAmount(Long.MIN_VALUE, Locale.US))
    assertEquals(
        "+92,233,720,368,547,758.07 CHF", formatSignedFinanceAmount(Long.MAX_VALUE, Locale.US))
    assertEquals("-15,00 CHF", formatSignedFinanceAmount(-1500, Locale.FRANCE))
  }

  @Test
  fun unsignedFormattingDropsTheSignAndPutsTheCurrencyAfterTheNumber() {
    assertEquals("15.00 CHF", formatUnsignedFinanceAmount(1500, Locale.US))
    assertEquals("15.00 CHF", formatUnsignedFinanceAmount(-1500, Locale.US))
    assertEquals("0.00 CHF", formatUnsignedFinanceAmount(0, Locale.US))
    assertEquals(
        "92,233,720,368,547,758.08 CHF", formatUnsignedFinanceAmount(Long.MIN_VALUE, Locale.US))
    assertEquals("15,00 CHF", formatUnsignedFinanceAmount(-1500, Locale.FRANCE))
  }
}
