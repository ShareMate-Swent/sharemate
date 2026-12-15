// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.android.sharemate.R
import com.android.sharemate.model.finance.BalanceCalculator
import com.android.sharemate.model.finance.Debt
import com.android.sharemate.model.finance.HouseholdFinanceSnapshot
import com.android.sharemate.model.finance.Settlement
import com.android.sharemate.model.finance.SharedExpense
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The banners that [SettlementBalances] shows above the balances. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class SettlementFeedbackTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val summary =
      BalanceCalculator.calculate(
          HouseholdFinanceSnapshot(
              "home",
              listOf(SharedExpense("e", "home", "alice", 1500, mapOf("bob" to 1500L))),
              emptyList()),
          listOf("alice", "bob"))
  private val payment = Settlement("op", "home", "bob", "alice", 500)
  private var retries = 0

  private fun ready(phase: SettlementPhase, synced: Boolean = true) =
      SettlementUiState.Ready(
          "bob", summary, SettlementSubmission(phase, payment), mapOf("alice" to "Alice"), synced)

  private fun string(id: Int) = compose.activity.getString(id)

  @Test
  fun cachedBalancesAndEachPaymentPhaseShowTheirBanner() {
    var state by mutableStateOf<SettlementUiState>(ready(SettlementPhase.IDLE))
    compose.setContent {
      MaterialTheme {
        SettlementBalances(state, {}, { _, _ -> true }, { retries++ }, onSetVoided = { _, _ -> })
      }
    }
    compose.onNodeWithTag(BalancesTestTags.CACHED).assertDoesNotExist()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_STATUS).assertDoesNotExist()

    compose.runOnIdle { state = ready(SettlementPhase.AWAITING_CONFIRMATION, synced = false) }
    compose
        .onNodeWithTag(BalancesTestTags.CACHED)
        .assertTextEquals(string(R.string.settlement_cached_balances))
    compose
        .onNodeWithTag(BalancesTestTags.SETTLEMENT_STATUS)
        .assertTextEquals(string(R.string.settlement_pending))
    compose.onNodeWithText(string(R.string.household_retry)).assertDoesNotExist()

    compose.runOnIdle { state = ready(SettlementPhase.FAILED) }
    compose
        .onNodeWithTag(BalancesTestTags.SETTLEMENT_STATUS)
        .assertTextEquals(string(R.string.settlement_uncertain))
    compose.onNodeWithText(string(R.string.household_retry)).performClick()
    assertEquals(1, retries)

    compose.runOnIdle { state = ready(SettlementPhase.REJECTED) }
    compose
        .onNodeWithTag(BalancesTestTags.SETTLEMENT_STATUS)
        .assertTextEquals(string(R.string.settlement_rejected))
    compose.onNodeWithText(string(R.string.household_retry)).assertDoesNotExist()
  }

  @Test
  fun pendingWritesAndAReimbursementFailureShowTheirBanners() {
    var state by
        mutableStateOf<SettlementUiState>(ready(SettlementPhase.IDLE).copy(hasPendingWrites = true))
    compose.setContent {
      MaterialTheme {
        SettlementBalances(state, {}, { _, _ -> true }, { retries++ }, onSetVoided = { _, _ -> })
      }
    }
    compose
        .onNodeWithTag(BalancesTestTags.CACHED)
        .assertTextEquals(string(R.string.settlement_provisional))

    compose.runOnIdle {
      state = ready(SettlementPhase.IDLE).copy(failure = SettlementWriteFailure.ONLY_PAYER)
    }
    compose.onNodeWithTag(BalancesTestTags.CACHED).assertDoesNotExist()
    compose
        .onNodeWithTag(BalancesTestTags.SETTLEMENT_STATUS)
        .assertTextEquals(string(R.string.settlement_only_payer))
    compose.onNodeWithText(string(R.string.household_retry)).assertDoesNotExist()
  }

  @Test
  fun copyRepaymentsAppearsOnlyAfterBalancesSyncWithoutPendingWrites() {
    val synced = ready(SettlementPhase.IDLE)
    var state by mutableStateOf(synced.copy(isSynced = false))
    compose.setContent {
      MaterialTheme {
        SettlementBalances(state, {}, { _, _ -> true }, {}, onSetVoided = { _, _ -> })
      }
    }
    val list = compose.onNodeWithTag(BalancesTestTags.LIST)
    val copy = compose.onNodeWithTag(BalancesTestTags.COPY_REPAYMENTS)
    val aliceDebt = compose.activity.getString(R.string.balances_row_you_owe, "Alice")

    list.performScrollToNode(hasText(aliceDebt))
    compose.onNodeWithText(aliceDebt).assertIsDisplayed()
    copy.assertDoesNotExist()

    compose.runOnIdle { state = synced.copy(hasPendingWrites = true) }
    list.performScrollToNode(hasText(aliceDebt))
    compose.onNodeWithText(aliceDebt).assertIsDisplayed()
    copy.assertDoesNotExist()

    compose.runOnIdle { state = synced }
    list.performScrollToNode(hasTestTag(BalancesTestTags.COPY_REPAYMENTS))
    copy.assertIsDisplayed()
  }

  @Test
  fun settleUpWarnsAboutAnOverpaymentButStillAcceptsIt() {
    var paid: Long? = null
    compose.setContent {
      MaterialTheme {
        SettleUpDialog(Debt("bob", "alice", 500), "Alice", {}) {
          paid = it
          false
        }
      }
    }
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_OVERPAY).assertDoesNotExist()

    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_AMOUNT).performTextReplacement("7.50")

    compose
        .onNodeWithTag(BalancesTestTags.SETTLEMENT_OVERPAY)
        .assertTextEquals(
            compose.activity.getString(
                R.string.settlement_overpay, formatFinanceAmount(250, Locale.US)))
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).performClick()
    assertEquals(750L, paid)
  }
}
