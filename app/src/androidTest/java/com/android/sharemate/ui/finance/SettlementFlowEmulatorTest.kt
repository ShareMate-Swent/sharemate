// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.os.ConfigurationCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.sharemate.R
import com.android.sharemate.model.auth.FirebaseAuthRepository
import com.android.sharemate.model.auth.FirestorePseudoRepository
import com.android.sharemate.model.finance.FirestoreDirectExpenseRepository
import com.android.sharemate.model.finance.FirestoreHouseholdFinanceRepository
import com.android.sharemate.model.finance.FirestoreSettlementRepository
import com.android.sharemate.model.finance.ManualDebtDirection
import com.android.sharemate.model.finance.WorkManagerManualDebtQueue
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.profile.UserProfile
import com.android.sharemate.model.profile.UserProfileRepository
import com.android.sharemate.ui.theme.ShareMateTheme
import com.android.sharemate.utils.FirebaseEmulator
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.Source
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the production dialog, ViewModel, ledger observer and direct Firestore writes. */
@RunWith(AndroidJUnit4::class)
class SettlementFlowEmulatorTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val firestore = FirebaseEmulator.firestore

  @Before fun clearBefore() = FirebaseEmulator.clear()

  @After
  fun clearAfter() {
    compose.runOnIdle { compose.activity.viewModelStore.clear() }
    FirebaseEmulator.clear()
  }

  @Test
  fun partialThenFullPaymentReducesDisplayedDebtWithoutDoubleCounting() {
    val payer = FirebaseEmulator.signInAs("settlement-payer")
    val home = Household(id = "settlement-ui", memberIds = listOf(payer, "bob"))
    seed(
        "households/${home.id}",
        """{"id":{"stringValue":"${home.id}"},"name":{"stringValue":"Test home"},"type":{"stringValue":"SHARED"},"createdBy":{"stringValue":"$payer"},"memberIds":{"arrayValue":{"values":[{"stringValue":"$payer"},{"stringValue":"bob"}]}}}""")
    seed(
        "households/${home.id}/expenses/e",
        """{"id":{"stringValue":"e"},"householdId":{"stringValue":"${home.id}"},"paidBy":{"stringValue":"bob"},"totalAmountCents":{"integerValue":"1500"},"shares":{"mapValue":{"fields":{"$payer":{"integerValue":"1500"}}}}}""",
    )
    val finances =
        FirestoreHouseholdFinanceRepository(firestore, FirestoreSettlementRepository(firestore))
    val profiles =
        object : UserProfileRepository {
          override suspend fun savePublicProfile(profile: UserProfile) = error("unused")

          override fun observeMembers(householdId: String) =
              flowOf(listOf(UserProfile("bob", "Bob")))
        }
    compose.setContent {
      ShareMateTheme {
        BalancesRoute(
            finances,
            HouseholdRepositoryFirestore(firestore),
            FirebaseAuthRepository(FirebaseEmulator.auth, FirestorePseudoRepository(firestore)),
            home,
            payer,
            profiles,
            {})
      }
    }
    awaitText("You owe Bob", substring = true)
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("15.00", substring = true)
    compose.onNodeWithText(compose.activity.getString(R.string.settlement_action)).performClick()
    compose
        .onNodeWithTag(BalancesTestTags.SETTLEMENT_AMOUNT)
        .assertTextContains("15.00", substring = true)
    compose
        .onNode(hasText("You owe Bob", substring = true) and hasAnyAncestor(sheetOrDialog))
        .assertExists()
    screenshot("settlement-dialog", dialog = true)
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_AMOUNT).performTextReplacement("6.00")
    Tasks.await(firestore.disableNetwork(), SERVER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    try {
      compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).performClick()
      awaitText(compose.activity.getString(R.string.settlement_provisional))
      compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("9.00", substring = true)
    } finally {
      Tasks.await(firestore.enableNetwork(), SERVER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }
    // Settle up only once the partial payment is synced: while the balances still sync, the
    // dialog can close again before the test reads it (#685).
    val syncing =
        listOf(
                R.string.settlement_provisional,
                R.string.settlement_cached_balances,
                R.string.settlement_pending)
            .map { compose.activity.getString(it) }
    try {
      compose.waitUntil(SERVER_TIMEOUT_MS) {
        compose
            .onAllNodesWithText(compose.activity.getString(R.string.settlement_action))
            .fetchSemanticsNodes()
            .isNotEmpty() &&
            compose
                .onAllNodes(
                    hasTestTag(BalancesTestTags.SUMMARY) and hasText("9.00", substring = true))
                .fetchSemanticsNodes()
                .isNotEmpty() &&
            syncing.none { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
      }
    } catch (failure: ComposeTimeoutException) {
      throw AssertionError(compose.onRoot().printToString(), failure)
    }
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("9.00", substring = true)
    screenshot("settlement-partial")
    compose.onNodeWithText(compose.activity.getString(R.string.settlement_action)).performClick()
    compose.waitUntil(SERVER_TIMEOUT_MS) {
      compose
          .onAllNodesWithTag(BalancesTestTags.SETTLEMENT_AMOUNT)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    compose
        .onNodeWithTag(BalancesTestTags.SETTLEMENT_AMOUNT)
        .assertTextContains("9.00", substring = true)
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).performClick()
    awaitText(compose.activity.getString(R.string.balances_empty))
    compose.waitUntil(SERVER_TIMEOUT_MS) {
      compose
          .onAllNodesWithText(compose.activity.getString(R.string.settlement_pending))
          .fetchSemanticsNodes()
          .isEmpty()
    }
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("0.00", substring = true)
    compose
        .onNodeWithText(compose.activity.getString(R.string.settlement_action))
        .assertDoesNotExist()
    screenshot("settlement-complete")
    val list = compose.onNode(hasScrollToNodeAction())
    val locale =
        checkNotNull(ConfigurationCompat.getLocales(compose.activity.resources.configuration)[0])
    val amount = formatFinanceAmount(900L, locale)
    val void = compose.activity.getString(R.string.settlement_void_description, amount, "Bob")
    val restore = compose.activity.getString(R.string.settlement_restore_description, amount, "Bob")
    val voidAction = hasTestTag(BalancesTestTags.SETTLEMENT_VOID) and hasContentDescription(void)
    val restoreAction =
        hasTestTag(BalancesTestTags.SETTLEMENT_RESTORE) and hasContentDescription(restore)
    list.performScrollToNode(voidAction)
    compose
        .onNode(voidAction and hasAnyAncestor(hasTestTag(BalancesTestTags.SETTLEMENT_ROW)))
        .performClick()
    compose
        .onNode(hasText(compose.activity.getString(R.string.cancel)) and hasAnyAncestor(isDialog()))
        .performClick()
    list.performScrollToIndex(0)
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("0.00", substring = true)
    list.performScrollToNode(voidAction)
    compose.onNode(voidAction).performClick()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_VOID_CONFIRM).performClick()
    compose.waitUntil(SERVER_TIMEOUT_MS) {
      compose.onAllNodes(restoreAction).fetchSemanticsNodes().isNotEmpty()
    }
    list.performScrollToIndex(0)
    awaitText("You owe Bob", substring = true)
    list.performScrollToNode(restoreAction)
    compose.onNode(restoreAction).performClick()
    list.performScrollToIndex(0)
    awaitText(compose.activity.getString(R.string.balances_empty))
  }

  @Test
  fun manualDebtAppearsInBalancesAndUsesTheExistingSettlementAction() {
    val debtor = FirebaseEmulator.signInAs("manual-debt-debtor")
    val home = Household(id = "manual-debt-ui", memberIds = listOf(debtor, "inge"))
    seed(
        "households/${home.id}",
        """{"id":{"stringValue":"${home.id}"},"name":{"stringValue":"Test home"},"type":{"stringValue":"SHARED"},"createdBy":{"stringValue":"$debtor"},"memberIds":{"arrayValue":{"values":[{"stringValue":"$debtor"},{"stringValue":"inge"}]}}}""",
    )
    val finances =
        FirestoreHouseholdFinanceRepository(firestore, FirestoreSettlementRepository(firestore))
    val profiles =
        object : UserProfileRepository {
          override suspend fun savePublicProfile(profile: UserProfile) = error("unused")

          override fun observeMembers(householdId: String) =
              flowOf(listOf(UserProfile("inge", "Inge")))
        }
    val debtQueue = WorkManagerManualDebtQueue(compose.activity)
    compose.setContent {
      ShareMateTheme {
        BalancesRoute(
            finances,
            HouseholdRepositoryFirestore(firestore),
            FirebaseAuthRepository(FirebaseEmulator.auth, FirestorePseudoRepository(firestore)),
            home,
            debtor,
            profiles,
            onBack = {},
            manualDebts = debtQueue,
            creditorExpenses = FirestoreDirectExpenseRepository(firestore))
      }
    }
    compose.waitUntil(SERVER_TIMEOUT_MS) {
      compose
          .onAllNodes(hasTestTag(ManualDebtTestTags.OPEN) and isEnabled())
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    compose.onNodeWithTag(ManualDebtTestTags.OPEN).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsNotEnabled()
    compose.onNodeWithTag(ManualDebtTestTags.RECIPIENT).performClick()
    compose.onNodeWithText("Inge").performClick()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("50,00")
    screenshot("manual-debt-dialog", dialog = true)
    val locale =
        checkNotNull(ConfigurationCompat.getLocales(compose.activity.resources.configuration)[0])
    val debtLabel =
        compose.activity.getString(
            R.string.balances_you_owe, "Inge", formatFinanceAmount(5000, locale))
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose.onNodeWithText(debtLabel).assertExists()
    compose.onNodeWithText(compose.activity.getString(R.string.back)).performClick()
    compose
        .onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.OWED_TO_ME))
        .performClick()
    compose.onNodeWithText(compose.activity.getString(R.string.manual_debt_debtor)).assertExists()
    // The hint is a child of the amount field, which merges its descendants.
    compose.onNodeWithTag(ManualDebtTestTags.SPLIT_HINT, useUnmergedTree = true).assertExists()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).assertIsNotEnabled()
    compose.onNodeWithTag(ManualDebtTestTags.debtor("inge")).performClick()
    screenshot("manual-debt-owed-to-me", dialog = true)
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose
        .onNodeWithText(
            compose.activity.getString(
                R.string.manual_debt_owes_you, "Inge", formatFinanceAmount(5000, locale)))
        .assertExists()
    compose.onNodeWithText(compose.activity.getString(R.string.back)).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.I_OWE)).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    screenshot("manual-debt-confirmation", dialog = true)
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
    awaitText(debtLabel)
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("50.00", substring = true)
    compose.waitUntil(SERVER_TIMEOUT_MS) {
      compose
          .onAllNodes(hasTestTag(ManualDebtTestTags.EDIT) and isEnabled())
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    compose
        .onNodeWithText(compose.activity.getString(R.string.manual_debt_recorded))
        .assertDoesNotExist()
    compose.onNodeWithTag(ManualDebtTestTags.EDIT).performClick()
    compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("9,00")
    compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
    compose
        .onNode(hasText(debtLabel, substring = true) and hasAnyAncestor(sheetOrDialog))
        .assertExists()
    screenshot("manual-debt-edit-confirmation", dialog = true)
    compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
    val updatedLabel =
        compose.activity.getString(
            R.string.balances_you_owe, "Inge", formatFinanceAmount(900, locale))
    awaitText(updatedLabel)
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("9.00", substring = true)
    compose.waitUntil(SERVER_TIMEOUT_MS) {
      compose
          .onAllNodes(hasTestTag(ManualDebtTestTags.DELETE) and isEnabled())
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    compose.onNodeWithTag(ManualDebtTestTags.DELETE).performClick()
    compose.onNode(hasText(updatedLabel) and hasAnyAncestor(sheetOrDialog)).assertExists()
    screenshot("manual-debt-delete-confirmation", dialog = true)
    compose.onNodeWithText(compose.activity.getString(R.string.cancel)).performClick()
    compose.onNodeWithText(compose.activity.getString(R.string.settlement_action)).performClick()
    compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).performClick()
    awaitText(compose.activity.getString(R.string.balances_empty))
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("0.00", substring = true)
  }

  @Test
  fun creditorDebtStaysPendingAcrossVisitsAndSyncsAsADirectExpense() {
    val creditor = FirebaseEmulator.signInAs("manual-debt-creditor")
    val home = Household(id = "creditor-debt-ui", memberIds = listOf(creditor, "inge"))
    FirebaseEmulator.seedDocument(
        "households",
        home.id,
        mapOf(
            "id" to home.id,
            "name" to "Test home",
            "type" to "SHARED",
            "createdBy" to creditor,
            "memberIds" to home.memberIds))
    val finances =
        FirestoreHouseholdFinanceRepository(firestore, FirestoreSettlementRepository(firestore))
    val profiles =
        object : UserProfileRepository {
          override suspend fun savePublicProfile(profile: UserProfile) = error("unused")

          override fun observeMembers(householdId: String) =
              flowOf(listOf(UserProfile("inge", "Inge")))
        }
    val debtQueue = WorkManagerManualDebtQueue(compose.activity)
    val expenseWriter = FirestoreDirectExpenseRepository(firestore)
    lateinit var navController: NavHostController
    compose.setContent {
      ShareMateTheme {
        navController = rememberNavController()
        NavHost(navController, startDestination = "balances") {
          composable("receipts") {}
          composable("balances") {
            BalancesRoute(
                finances,
                HouseholdRepositoryFirestore(firestore),
                FirebaseAuthRepository(FirebaseEmulator.auth, FirestorePseudoRepository(firestore)),
                home,
                creditor,
                profiles,
                onBack = {},
                manualDebts = debtQueue,
                creditorExpenses = expenseWriter,
                manualDebtOwner = compose.activity)
          }
        }
      }
    }
    try {
      compose.waitUntil(SERVER_TIMEOUT_MS) {
        compose
            .onAllNodes(hasTestTag(ManualDebtTestTags.OPEN) and isEnabled())
            .fetchSemanticsNodes()
            .isNotEmpty()
      }
      Tasks.await(firestore.disableNetwork(), 10, TimeUnit.SECONDS)
      // The cached-balances banner shifts the add button when the ledger goes offline.
      awaitText(compose.activity.getString(R.string.settlement_cached_balances))
      compose
          .onNodeWithTag(BalancesTestTags.LIST)
          .performScrollToNode(hasTestTag(ManualDebtTestTags.OPEN))
      compose.onNodeWithTag(ManualDebtTestTags.OPEN).performClick()
      val owedToMe =
          compose.onNodeWithTag(ManualDebtTestTags.direction(ManualDebtDirection.OWED_TO_ME))
      compose.waitUntil(SERVER_TIMEOUT_MS) { owedToMe.isDisplayed() }
      owedToMe.performClick()
      compose.onNodeWithTag(ManualDebtTestTags.debtor("inge")).performClick()
      compose.onNodeWithTag(ManualDebtTestTags.AMOUNT).performTextReplacement("25,00")
      compose.onNodeWithTag(ManualDebtTestTags.REVIEW).performClick()
      compose.onNodeWithTag(ManualDebtTestTags.CONFIRM).performClick()
      val pending =
          compose.activity.resources.getQuantityString(R.plurals.manual_debt_pending, 1, 1)
      awaitText(pending)
      compose.runOnIdle {
        navController.navigate("receipts") { popUpTo("balances") { inclusive = true } }
      }
      compose.onNodeWithTag(ManualDebtTestTags.OPEN).assertDoesNotExist()
      compose.runOnIdle { navController.navigate("balances") }
      awaitText(pending)
      // A debt waiting for the server never blocks the next one.
      compose.onNodeWithTag(ManualDebtTestTags.OPEN).assertIsEnabled()

      Tasks.await(firestore.enableNetwork(), 10, TimeUnit.SECONDS)
      awaitText(compose.activity.getString(R.string.manual_debt_recorded))
      awaitText(compose.activity.getString(R.string.balances_row_owes_you), substring = true)
      compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextContains("25.00", substring = true)
      val expenses =
          Tasks.await(
                  firestore
                      .collection("households")
                      .document(home.id)
                      .collection("expenses")
                      .get(Source.SERVER),
                  10,
                  TimeUnit.SECONDS)
              .documents
      val expense = expenses.single()
      assertEquals(creditor, expense.getString("paidBy"))
      assertEquals(creditor, expense.getString("authorId"))
      assertEquals(2500L, expense.getLong("totalAmountCents"))
      assertEquals(listOf("inge"), expense.get("participants"))
    } finally {
      Tasks.await(firestore.enableNetwork(), 10, TimeUnit.SECONDS)
    }
  }

  private fun awaitText(text: String, substring: Boolean = false) {
    compose.waitUntil(SERVER_TIMEOUT_MS) {
      compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun seed(path: String, fields: String) {
    val project = FirebaseApp.getInstance().options.projectId
    val connection =
        URL(
                "http://${FirebaseEmulator.HOST}:${FirebaseEmulator.FIRESTORE_PORT}/v1/projects/$project/databases/(default)/documents/$path")
            .openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = 10_000
      connection.readTimeout = 10_000
      connection.requestMethod = "PATCH"
      connection.setRequestProperty("Authorization", "Bearer owner")
      connection.setRequestProperty("Content-Type", "application/json")
      connection.doOutput = true
      connection.outputStream.use { it.write("""{"fields":$fields}""".toByteArray()) }
      assertEquals(200, connection.responseCode)
    } finally {
      connection.disconnect()
    }
  }

  private fun screenshot(name: String, dialog: Boolean = false) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val bitmap =
        (if (dialog) compose.onAllNodes(sheetOrDialog).onFirst() else compose.onRoot())
            .captureToImage()
            .asAndroidBitmap()
    File(context.getExternalFilesDir(null), "$name.png").outputStream().use {
      bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
    }
  }

  private companion object {
    // Balances forms are bottom sheets, whose pane title marks them; deletion is still a dialog.
    val sheetOrDialog = isDialog() or SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)

    const val SERVER_TIMEOUT_MS = 60_000L
  }
}
