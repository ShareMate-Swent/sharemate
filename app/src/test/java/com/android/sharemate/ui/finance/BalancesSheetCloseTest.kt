// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import com.android.sharemate.R
import com.android.sharemate.model.finance.BalanceCalculator
import com.android.sharemate.model.finance.Debt
import com.android.sharemate.model.finance.HouseholdFinanceSnapshot
import com.android.sharemate.model.finance.ManualDebtChange
import com.android.sharemate.model.finance.ManualDebtQueue
import com.android.sharemate.model.finance.PendingManualDebts
import com.android.sharemate.model.finance.Settlement
import com.android.sharemate.model.finance.SharedExpense
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * How the Balances bottom sheets close: every way slides the sheet down before its dismiss callback
 * runs, once, and a save that fails keeps the sheet open.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class BalancesSheetCloseTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val debt = Debt("me", "ana", 1200)
  private val recipients = mapOf("ana" to "Ana", "ben" to "Ben")
  private var dismissed = 0
  private val paid = mutableListOf<Long>()

  private fun string(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

  private val settleTitle
    get() = compose.onNodeWithText(string(R.string.settlement_with, "Ana"))

  /** Shows the settle-up sheet until its dismiss callback runs; [accepted] answers each payment. */
  private fun showSettleUp(accepted: Boolean) {
    compose.setContent {
      var open by remember { mutableStateOf(true) }
      MaterialTheme {
        if (open) {
          SettleUpDialog(
              debt,
              "Ana",
              {
                dismissed++
                open = false
              }) {
                paid += it
                accepted
              }
        }
      }
    }
  }

  /** Lets a few frames pass: the sheet is sliding down, not gone yet. */
  private fun startSlidingDown() {
    compose.mainClock.autoAdvance = false
    compose.mainClock.advanceTimeByFrame()
    compose.mainClock.advanceTimeByFrame()
  }

  /** Lets the slide down finish. */
  private fun finishSlidingDown() {
    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
  }

  @Test
  fun anAcceptedPaymentSlidesTheSheetDownThenDismissesItOnce() {
    showSettleUp(accepted = true)
    compose.mainClock.autoAdvance = false
    val confirm = compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM)

    // A double tap records one payment.
    confirm.performClick()
    confirm.performClick()
    startSlidingDown()

    settleTitle.assertExists()
    assertEquals(0, dismissed)
    finishSlidingDown()
    settleTitle.assertDoesNotExist()
    assertEquals(listOf(1200L), paid)
    assertEquals(1, dismissed)
  }

  @Test
  fun aRefusedPaymentKeepsTheSheetOpen() {
    showSettleUp(accepted = false)

    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).performClick()
    compose.waitForIdle()

    settleTitle.assertIsDisplayed()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).assertIsEnabled()
    assertEquals(listOf(1200L), paid)
    assertEquals(0, dismissed)
  }

  @Test
  fun cancelSlidesTheSheetDownBeforeDismissingIt() {
    showSettleUp(accepted = true)
    compose.mainClock.autoAdvance = false

    compose.onNodeWithText(string(R.string.cancel)).performClick()
    startSlidingDown()

    settleTitle.assertExists()
    assertEquals(0, dismissed)
    finishSlidingDown()
    settleTitle.assertDoesNotExist()
    assertEquals(1, dismissed)
    assertEquals(emptyList<Long>(), paid)
  }

  /** Shows the manual-debt form; [saved] answers each save. Returns the saved splits. */
  private fun showManualDebt(saved: Boolean): MutableList<Pair<Set<String>, Long>> {
    val saves = mutableListOf<Pair<Set<String>, Long>>()
    compose.setContent {
      var open by remember { mutableStateOf(true) }
      MaterialTheme {
        if (open) {
          ManualDebtDialog(
              recipients,
              true,
              {
                dismissed++
                open = false
              }) { members, cents, _ ->
                saves += members to cents
                saved
              }
        }
      }
    }
    compose.onNodeWithTag(ManualDebtTestTags.RECIPIENT).performClick()
    compose.onNodeWithText("Ben").performClick()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).assertExists()
    return saves
  }

  @Test
  fun aSavedDebtSlidesTheFormDownThenDismissesItOnce() {
    val saves = showManualDebt(saved = true)
    compose.mainClock.autoAdvance = false
    val confirm = compose.onNodeWithTag(ManualDebtTestTags.CONFIRM)

    confirm.performClick()
    confirm.performClick()
    startSlidingDown()

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertExists()
    assertEquals(0, dismissed)
    finishSlidingDown()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertDoesNotExist()
    assertEquals(listOf(setOf("ben") to 1000L), saves)
    assertEquals(1, dismissed)
  }

  @Test
  fun aFailedSaveKeepsTheReviewOpen() {
    val saves = showManualDebt(saved = false)

    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
    compose.waitForIdle()

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertIsDisplayed()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).assertIsEnabled()
    assertEquals(1, saves.size)
    assertEquals(0, dismissed)
  }

  @Test
  fun recordingAPaymentKeepsTheSheetWhileItSlidesDownThoughTheDebtCannotBeSettledAnyMore() {
    val summary =
        BalanceCalculator.calculate(
            HouseholdFinanceSnapshot(
                "home",
                listOf(SharedExpense("e", "home", "alice", 1500, mapOf("bob" to 1500L))),
                emptyList()),
            listOf("alice", "bob"))
    val payment = Settlement("op", "home", "bob", "alice", 1500)
    fun ready(phase: SettlementPhase) =
        SettlementUiState.Ready(
            "bob", summary, SettlementSubmission(phase, payment), mapOf("alice" to "Alice"))
    var state by mutableStateOf<SettlementUiState>(ready(SettlementPhase.IDLE))
    var settled = 0
    compose.setContent {
      MaterialTheme {
        SettlementBalances(
            state,
            {},
            { _, _ ->
              // Recording the payment blocks the next one at once.
              settled++
              state = ready(SettlementPhase.SUBMITTING)
              true
            },
            {},
            onSetVoided = { _, _ -> })
      }
    }
    val title = compose.onNodeWithText(string(R.string.settlement_with, "Alice"))
    compose.onNodeWithTag(BalancesTestTags.SETTLE).performClick()
    title.assertIsDisplayed()
    compose.mainClock.autoAdvance = false

    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).performClick()
    startSlidingDown()

    title.assertExists()
    finishSlidingDown()
    title.assertDoesNotExist()
    assertEquals(1, settled)
    // Once the payment is confirmed, the sheet does not open again by itself.
    compose.runOnIdle { state = ready(SettlementPhase.IDLE) }
    title.assertDoesNotExist()
  }

  @Test
  fun aSavedCorrectionKeepsTheEditedDebtWhileTheFormSlidesDown() {
    val original = SharedExpense("manual-debt-entry", "home", "alice", 500, mapOf("bob" to 500L))
    val changes = mutableListOf<ManualDebtChange>()
    val queue =
        object : ManualDebtQueue {
          override fun observePending(householdId: String, submitterId: String) =
              MutableStateFlow(PendingManualDebts())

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
            changes += change
          }
        }
    val model = ManualDebtViewModel(queue, null, "home", "alice") { "operation" }
    val dialogs = ManualDebtDialogState(editing = original.id)
    var ownDebts by mutableStateOf(listOf(original))
    compose.setContent {
      MaterialTheme {
        ManualDebtDialogs(model, mapOf("bob" to "Bob"), ownDebts, emptyMap(), dialogs)
      }
    }
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("8")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).assertExists()
    compose.mainClock.autoAdvance = false

    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
    // The local cache shows the correction at once, under the same ID.
    ownDebts = listOf(SharedExpense(original.id, "home", "alice", 800, mapOf("bob" to 800L)))
    startSlidingDown()

    // The review still shows, instead of a new form for the corrected debt.
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertExists()
    finishSlidingDown()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).assertDoesNotExist()
    assertNull(dialogs.editing)
    assertEquals(800L, changes.single().replacement?.totalAmountCents)
  }

  /** A queue that stores what it is given; with [known] false it never reports its state. */
  private class FakeQueue(private val known: Boolean = true) : ManualDebtQueue {
    val added = mutableListOf<SharedExpense>()
    val changes = mutableListOf<ManualDebtChange>()

    override fun observePending(householdId: String, submitterId: String) =
        if (known) MutableStateFlow(PendingManualDebts())
        else MutableSharedFlow<PendingManualDebts>()

    override suspend fun enqueue(
        expense: SharedExpense,
        submitterId: String,
        counterpartyName: String
    ) {
      added += expense
    }

    override suspend fun enqueueChange(
        change: ManualDebtChange,
        submitterId: String,
        counterpartyName: String
    ) {
      changes += change
    }
  }

  @Test
  fun backWhileCancelSlidesTheSheetDownLetsItFinishThenDismissesOnce() {
    showSettleUp(accepted = true)
    compose.mainClock.autoAdvance = false

    compose.onNodeWithText(string(R.string.cancel)).performClick()
    startSlidingDown()
    Espresso.pressBackUnconditionally()
    compose.mainClock.advanceTimeByFrame()
    compose.mainClock.advanceTimeByFrame()

    settleTitle.assertExists()
    assertEquals(0, dismissed)
    finishSlidingDown()
    settleTitle.assertDoesNotExist()
    assertEquals(1, dismissed)
  }

  @Test
  fun backWhileASavedDebtSlidesTheReviewDownLetsItFinishThenDismissesOnce() {
    val saves = showManualDebt(saved = true)
    compose.mainClock.autoAdvance = false

    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
    startSlidingDown()
    Espresso.pressBackUnconditionally()
    compose.mainClock.advanceTimeByFrame()
    compose.mainClock.advanceTimeByFrame()

    // Back does not return to the form: the saved review keeps sliding down.
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).assertDoesNotExist()
    assertEquals(0, dismissed)
    finishSlidingDown()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertDoesNotExist()
    assertEquals(1, saves.size)
    assertEquals(1, dismissed)
  }

  @Test
  fun aPaymentSheetRemovedWhileItSlidesDownDoesNotReopenWithTheOldDebt() {
    val summary =
        BalanceCalculator.calculate(
            HouseholdFinanceSnapshot(
                "home",
                listOf(SharedExpense("e", "home", "alice", 1500, mapOf("bob" to 1500L))),
                emptyList()),
            listOf("alice", "bob"))
    val payment = Settlement("op", "home", "bob", "alice", 1500)
    val ready =
        SettlementUiState.Ready(
            "bob",
            summary,
            SettlementSubmission(SettlementPhase.IDLE, payment),
            mapOf("alice" to "Alice"))
    var state by mutableStateOf<SettlementUiState>(ready)
    compose.setContent {
      MaterialTheme {
        SettlementBalances(state, {}, { _, _ -> true }, {}, onSetVoided = { _, _ -> })
      }
    }
    val title = compose.onNodeWithText(string(R.string.settlement_with, "Alice"))
    compose.onNodeWithTag(BalancesTestTags.SETTLE).performClick()
    title.assertIsDisplayed()
    compose.mainClock.autoAdvance = false

    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).performClick()
    startSlidingDown()
    // The balances reload: the sheet leaves the screen before it is down.
    state = SettlementUiState.Loading
    finishSlidingDown()
    title.assertDoesNotExist()

    compose.runOnIdle { state = ready }
    title.assertDoesNotExist()
  }

  @Test
  fun aCorrectionRemovedWhileItSlidesDownDoesNotReopenTheForm() {
    val original = SharedExpense("manual-debt-entry", "home", "alice", 500, mapOf("bob" to 500L))
    val model = ManualDebtViewModel(FakeQueue(), null, "home", "alice") { "operation" }
    val dialogs = ManualDebtDialogState(editing = original.id)
    var shown by mutableStateOf(true)
    compose.setContent {
      MaterialTheme {
        if (shown)
            ManualDebtDialogs(model, mapOf("bob" to "Bob"), listOf(original), emptyMap(), dialogs)
      }
    }
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("8")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).assertExists()
    compose.mainClock.autoAdvance = false

    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
    startSlidingDown()
    shown = false
    finishSlidingDown()

    assertNull(dialogs.editing)
    compose.runOnIdle { shown = true }
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertDoesNotExist()
  }

  /** Shows [ManualDebtDialogs] with its add form open, filled and reviewed. */
  private fun reviewNewDebt(queue: FakeQueue): ManualDebtDialogState {
    val model = ManualDebtViewModel(queue, null, "home", "me") { "operation" }
    val dialogs = ManualDebtDialogState(opened = true)
    compose.setContent {
      MaterialTheme { ManualDebtDialogs(model, recipients, emptyList(), emptyMap(), dialogs) }
    }
    compose.onNodeWithTag(ManualDebtTestTags.RECIPIENT).performClick()
    compose.onNodeWithText("Ben").performClick()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).assertExists()
    return dialogs
  }

  @Test
  fun aSavedNewDebtSlidesTheFormDownThenClosesIt() {
    val queue = FakeQueue()
    val dialogs = reviewNewDebt(queue)
    compose.mainClock.autoAdvance = false

    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
    startSlidingDown()

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertExists()
    assertTrue(dialogs.opened)
    finishSlidingDown()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW_POLICY).assertDoesNotExist()
    assertFalse(dialogs.opened)
    assertEquals(1000L, queue.added.single().totalAmountCents)
  }

  @Test
  fun aNewDebtCannotBeReviewedWhileTheQueueIsUnknown() {
    val model = ManualDebtViewModel(FakeQueue(known = false), null, "home", "me") { "operation" }
    val dialogs = ManualDebtDialogState(opened = true)
    compose.setContent {
      MaterialTheme { ManualDebtDialogs(model, recipients, emptyList(), emptyMap(), dialogs) }
    }
    compose.onNodeWithTag(ManualDebtTestTags.RECIPIENT).performClick()
    compose.onNodeWithText("Ben").performClick()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("10")

    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsNotEnabled()
    assertTrue(dialogs.opened)
  }
}
