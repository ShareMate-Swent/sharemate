// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.staging.ReceiptDetails
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.finance.BalancesTestTags
import com.android.sharemate.ui.theme.DarkColorScheme
import com.android.sharemate.ui.theme.DarkStatusColors
import com.android.sharemate.ui.theme.LightColorScheme
import com.android.sharemate.ui.theme.LightStatusColors
import com.android.sharemate.ui.theme.ShareMateTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ReceiptDashboardTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  @Test
  @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
  fun statusBadgesStayCompactAcrossConnectionChanges() {
    val online = mutableStateOf<Boolean?>(false)
    val phase = mutableStateOf(InventorySavePhase.PENDING)
    compose.setContent {
      ShareMateTheme(darkTheme = true) {
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.then(
                androidx.compose.ui.Modifier.width(androidx.compose.ui.unit.Dp(320f)))) {
              ReceiptDashboard(
                  listOf(receipt(0, false).copy(phase = phase.value)),
                  false,
                  false,
                  {},
                  {},
                  {},
                  {},
                  null,
                  online = online.value)
            }
      }
    }
    fun assertCompact(text: String) {
      val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
      compose
          .onNodeWithText(text, useUnmergedTree = true)
          .assertIsDisplayed()
          .performSemanticsAction(
              androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {
                it(layouts)
              }
      org.junit.Assert.assertTrue(layouts.isNotEmpty())
      org.junit.Assert.assertTrue(
          "$text: ${layouts.map { "${it.lineCount} lines, ${it.size}" }}",
          // A single-line tag reports a width overflow even when it fits, so check the ellipsis.
          layouts.all {
            it.lineCount <= 2 && !it.isLineEllipsized(it.lineCount - 1) && !it.didOverflowHeight
          })
    }
    assertCompact("Waiting to sync")
    compose.runOnIdle { online.value = true }
    assertCompact("Awaiting confirmation")
    compose.runOnIdle { phase.value = InventorySavePhase.FAILED }
    assertCompact("Save failed")
    compose.onNodeWithText("%1\$d", substring = true).assertDoesNotExist()
  }

  @Test
  @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
  fun dashboardUsesLightAndDarkThemeSurfacesAndStatusBadges() {
    val dark = mutableStateOf(false)
    val receipts = listOf(receipt(0), receipt(1, false))
    compose.setContent {
      ShareMateTheme(darkTheme = dark.value) {
        ReceiptDashboard(receipts, false, false, {}, {}, {}, {}, null)
      }
    }
    for (isDark in listOf(false, true)) {
      compose.runOnIdle { dark.value = isDark }
      val colors = if (isDark) DarkColorScheme else LightColorScheme
      val status = if (isDark) DarkStatusColors else LightStatusColors
      for ((receipt, badge) in
          listOf(receipts[0] to status.expiringSoon, receipts[1] to status.fresh)) {
        compose
            .onNodeWithTag(ReceiptDashboardTestTags.HISTORY_LIST)
            .performScrollToNode(hasTestTag(ReceiptDashboardTestTags.card(receipt.submission.id)))
        compose
            .onNodeWithTag(ReceiptDashboardTestTags.card(receipt.submission.id))
            .assertIsDisplayed()
        compose.runOnIdle {
          val view = compose.activity.window.decorView
          val bitmap =
              android.graphics.Bitmap.createBitmap(
                  view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
          try {
            view.draw(android.graphics.Canvas(bitmap))
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            for (color in
                listOf(
                    colors.surfaceContainerLow, colors.surface, colors.primary, badge.container)) {
              org.junit.Assert.assertTrue(
                  "Missing theme color $color in dark=$isDark", pixels.any { it == color.toArgb() })
            }
          } finally {
            bitmap.recycle()
          }
        }
      }
    }
  }

  @Test
  fun emptyMessageMatchesSelectedFilter() {
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(emptyList(), false, false, {}, {}, {}, {}, null)
      }
    }
    compose.onNodeWithText("No receipts yet").assertIsDisplayed()
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(1)).performClick()
    compose.onNodeWithText("No saved receipts yet").assertIsDisplayed()
    compose.onNodeWithText("No receipts yet").assertDoesNotExist()
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(2)).performClick()
    compose.onNodeWithText("No drafts yet").assertIsDisplayed()
    compose.onNodeWithText("No saved receipts yet").assertDoesNotExist()
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(0)).performClick()
    compose.onNodeWithText("No receipts yet").assertIsDisplayed()
  }

  @Test
  fun balanceShowsDebtCreditAndZero() {
    val balance = mutableStateOf(0L)
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(emptyList(), true, false, {}, {}, {}, {}, null, balance.value)
      }
    }
    compose.onNodeWithText("All settled up").assertIsDisplayed()
    compose.onNodeWithText("Shared balances").assertDoesNotExist()
    compose.onNodeWithText("You owe 0.00 CHF").assertDoesNotExist()
    compose.runOnIdle { balance.value = -300L }
    compose.onNodeWithText("You owe 3.00 CHF").assertIsDisplayed()
    compose.runOnIdle { balance.value = 400L }
    compose.onNodeWithText("You’re owed 4.00 CHF").assertIsDisplayed()
    compose.onNodeWithText("You owe 0.00 CHF").assertDoesNotExist()
    compose.runOnIdle { balance.value = 0L }
    compose.onNodeWithText("All settled up").assertIsDisplayed()
  }

  /**
   * The Balances entry follows the household: hidden for a private fridge, shown for a shared one.
   */
  @Test
  fun balancesEntryFollowsWhetherTheHouseholdSharesExpenses() {
    val shared = mutableStateOf(false)
    var opened = 0
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(emptyList(), shared.value, false, {}, { opened++ }, {}, {}, null, 0L)
      }
    }
    compose.onNodeWithTag(BalancesTestTags.ENTRY).assertDoesNotExist()
    compose.runOnIdle { shared.value = true }
    compose.onNodeWithTag(BalancesTestTags.ENTRY).performScrollTo().performClick()
    compose.runOnIdle { assertEquals(1, opened) }
    compose.runOnIdle { shared.value = false }
    compose.onNodeWithTag(BalancesTestTags.ENTRY).assertDoesNotExist()
  }

  @Test
  fun pendingSyncShowsOneMessageAndRetryAndClearsOnConfirmation() {
    val phase = mutableStateOf(InventorySavePhase.PENDING)
    var retries = 0
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptSyncFeedback(null, phase.value, false) { retries++ }
      }
    }
    compose.onNodeWithText("Sync pending").assertIsDisplayed()
    compose.onAllNodesWithTag(InventorySaveTestTags.STATUS).assertCountEquals(1)
    compose.onNodeWithText("Retry").performClick()
    assertEquals(1, retries)
    compose.runOnIdle { phase.value = InventorySavePhase.SUBMITTING }
    compose.onNodeWithText("Saving…").assertIsDisplayed()
    compose.onNodeWithText("Retry").assertDoesNotExist()
    compose.runOnIdle { phase.value = InventorySavePhase.FAILED }
    compose.onNodeWithText("Could not save changes").assertIsDisplayed()
    compose.runOnIdle { phase.value = InventorySavePhase.CONFIRMED }
    compose.onNodeWithTag(InventorySaveTestTags.STATUS).assertDoesNotExist()
  }

  private fun receipt(index: Int, draft: Boolean = true): RetainedReceipt {
    val id = UUID.randomUUID().toString()
    return RetainedReceipt(
        InventorySubmission(
            id, "owner", "home", listOf(StagedItem("row", "Item $index", 1, 100)), draft),
        ReceiptDetails(id, "owner", "home", "", 1700000000000L - index, title = "Item $index"),
        if (draft) InventorySavePhase.READY else InventorySavePhase.CONFIRMED)
  }

  @Test
  fun cardsUseReceiptTitlesAndDoNotExposeRedundantActions() {
    val receipt = receipt(0).let { it.copy(details = it.details?.copy(title = "Courses Migros")) }
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(listOf(receipt), false, false, {}, {}, {}, {}, {})
      }
    }
    compose.onNodeWithText("Courses Migros").assertIsDisplayed()
    compose.onNodeWithText("Item 0").assertDoesNotExist()
    compose.onNodeWithText("View receipt").assertDoesNotExist()
    compose.onNodeWithText("Review items").assertDoesNotExist()
    compose.onNodeWithText("Scan purchase receipt").assertDoesNotExist()
    compose.onNodeWithContentDescription("More receipt actions").assertDoesNotExist()
  }

  @Test
  fun viewMoreAddsTenUntilAllReceiptsAreVisible() {
    val receipts = (0 until 25).map { receipt(it) }
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(receipts, false, false, {}, {}, {}, {}, null)
      }
    }
    val list = compose.onNodeWithTag(ReceiptDashboardTestTags.HISTORY_LIST)
    list.performScrollToNode(hasTestTag(ReceiptDashboardTestTags.VIEW_MORE))
    compose.onNodeWithText("Item 9").assertExists()
    compose.onNodeWithText("Item 10").assertDoesNotExist()
    compose.onNodeWithTag(ReceiptDashboardTestTags.VIEW_MORE).performClick()
    list.performScrollToNode(hasTestTag(ReceiptDashboardTestTags.VIEW_MORE))
    compose.onNodeWithText("Item 19").assertExists()
    compose.onNodeWithText("Item 20").assertDoesNotExist()
    compose.onNodeWithTag(ReceiptDashboardTestTags.VIEW_MORE).performClick()
    list.performScrollToNode(hasText("Item 24"))
    compose.onNodeWithText("Item 24").assertIsDisplayed()
    compose.onNodeWithTag(ReceiptDashboardTestTags.VIEW_MORE).assertDoesNotExist()
    compose.onNodeWithText("View less").assertDoesNotExist()
  }

  @Test
  fun summaryBoxesFilterAndCardsOpenTheirOwnReceipt() {
    val receipts = listOf(receipt(0), receipt(1, false))
    var opened: String? = null
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(receipts, false, false, {}, {}, {}, { opened = it }, null)
      }
    }
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(1)).performClick()
    compose.onNodeWithText("Item 0").assertDoesNotExist()
    compose.onNodeWithText("Item 1").performClick()
    assertEquals(receipts[1].submission.id, opened)
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(2)).performClick()
    compose.onNodeWithText("Item 1").assertDoesNotExist()
    compose.onNodeWithText("Item 0").assertIsDisplayed()
  }

  @Test
  @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
  fun missingMetadataAndPendingCardsRemainReadableAndActionsWork() {
    val missing = receipt(0, false).copy(details = null, phase = InventorySavePhase.PENDING)
    val failed =
        receipt(1, false).let {
          it.copy(details = it.details?.copy(title = ""), phase = InventorySavePhase.FAILED)
        }
    val ready = receipt(2).let { it.copy(details = it.details?.copy(title = "Draft title")) }
    var scans = 0
    var balances = 0
    var retries = 0
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(
            listOf(missing, failed, ready),
            true,
            true,
            { scans++ },
            { balances++ },
            { retries++ },
            {},
            null)
      }
    }
    compose.onNodeWithText("Balance unavailable").performClick()
    compose
        .onNodeWithText(compose.activity.getString(com.android.sharemate.R.string.scan_receipt))
        .performClick()
    compose
        .onNodeWithTag(ReceiptDashboardTestTags.EDIT_ERROR)
        .assertTextEquals(
            compose.activity.getString(com.android.sharemate.R.string.receipt_edit_failed))
    compose.onNodeWithTag(ReceiptDashboardTestTags.RETRY).performClick()
    assertEquals(1, scans)
    assertEquals(1, balances)
    assertEquals(1, retries)
    val list = compose.onNodeWithTag(ReceiptDashboardTestTags.HISTORY_LIST)
    list.performScrollToNode(hasTestTag(ReceiptDashboardTestTags.card(missing.submission.id)))
    compose.onNodeWithTag(ReceiptDashboardTestTags.card(missing.submission.id)).assertIsDisplayed()
    compose.onAllNodesWithText("Untitled receipt").assertCountEquals(2)
    list.performScrollToNode(hasTestTag(ReceiptDashboardTestTags.card(failed.submission.id)))
    compose.onNodeWithTag(ReceiptDashboardTestTags.card(failed.submission.id)).assertIsDisplayed()
    compose.onNodeWithText("Save failed").assertIsDisplayed()
  }

  @Test
  fun progressHeaderAndExitDialogKeepNavigationAndSaveActionsDistinct() {
    val busy = mutableStateOf(false)
    val failed = mutableStateOf(false)
    val showDialog = mutableStateOf(false)
    val completed = mutableStateOf(1)
    var backs = 0
    var saves = 0
    var discards = 0
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        androidx.compose.foundation.layout.Column {
          ReceiptHeader(
              "Review items", { backs++ }, actions = { androidx.compose.material3.Text("Menu") })
          ReceiptProgress(completed.value)
          ReceiptSyncFeedback(
              InventorySaveState(InventorySavePhase.CONFIRMED),
              InventorySavePhase.PENDING,
              failed.value) {}
        }
        if (showDialog.value)
            ReceiptExitDialog(
                busy.value,
                failed.value,
                onSaveDraft = { saves++ },
                onDiscard = { discards++ },
                onDismiss = { showDialog.value = false })
      }
    }
    compose
        .onNodeWithTag(ReceiptDashboardTestTags.BACK)
        .assertContentDescriptionEquals("Back")
        .performClick()
    assertEquals(1, backs)
    compose.onNodeWithText("Menu").assertIsDisplayed()
    for (step in 0..3) {
      compose.runOnIdle { completed.value = step }
      compose
          .onNode(
              SemanticsMatcher.expectValue(
                  androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo,
                  androidx.compose.ui.semantics.ProgressBarRangeInfo(step.toFloat(), 0f..3f, 2)))
          .assertExists()
    }
    compose.onNodeWithTag(InventorySaveTestTags.STATUS).assertDoesNotExist()
    compose.runOnIdle { showDialog.value = true }
    compose.onNodeWithText("Save as draft").performClick()
    compose.onNodeWithText("Discard").performClick()
    assertEquals(1, saves)
    assertEquals(1, discards)
    compose.runOnIdle {
      busy.value = true
      failed.value = true
    }
    compose.onNodeWithTag(ReceiptDashboardTestTags.SAVE_DRAFT).assertIsNotEnabled()
    compose.onNodeWithTag(ReceiptDashboardTestTags.DISCARD).assertIsNotEnabled()
    compose.onNodeWithText("Could not finish. Try again.").assertIsDisplayed()
    compose.runOnIdle {
      busy.value = false
      showDialog.value = false
    }
    compose.onNodeWithText("Could not save changes").assertIsDisplayed()
  }

  @Test
  fun filterChipsShowTheirCountsAndSyncFailureIsABanner() {
    val receipts = listOf(receipt(0), receipt(1, false), receipt(2))
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(receipts, false, false, {}, {}, {}, {}, null, syncFailed = true)
      }
    }
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(0)).assertTextEquals("All · 3")
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(1)).assertTextEquals("Saved · 1")
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(2)).assertTextEquals("Draft · 2")
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(0)).assertIsSelected()
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.SYNC_ERROR)
        .assertTextEquals("Receipt updates are unavailable.")
    compose.onNodeWithTag(ReceiptDashboardTestTags.EDIT_ERROR).assertDoesNotExist()
  }

  @Test
  @Config(qualifiers = "en-rUS")
  fun rowsShowTheItemCountAndDateUnderTheirMonthAndTheBarcodeLinkIsOptional() {
    val receipt =
        receipt(0).let {
          it.copy(details = it.details?.copy(title = "migros", scannedAtMillis = DECEMBER_8_2026))
        }
    val purchase = mutableStateOf<(() -> Unit)?>(null)
    var purchases = 0
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(listOf(receipt), false, false, {}, {}, {}, {}, purchase.value)
      }
    }
    compose.onNodeWithText("December 2026").assertIsDisplayed()
    compose.onNodeWithText("1 product · Dec 8, 2026").assertIsDisplayed()
    compose.onNodeWithText("M").assertIsDisplayed()
    compose.onNodeWithText("Start barcode purchase").assertDoesNotExist()
    compose.runOnIdle { purchase.value = { purchases++ } }
    compose.onNodeWithText("Start barcode purchase").performClick()
    assertEquals(1, purchases)
  }

  @Test
  @Config(qualifiers = "fr-rFR")
  fun monthTitlesStartWithACapitalLetterInEveryLocale() {
    val receipt =
        receipt(0).let { it.copy(details = it.details?.copy(scannedAtMillis = DECEMBER_8_2026)) }
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(listOf(receipt), false, false, {}, {}, {}, {}, null)
      }
    }
    // French writes month names in lowercase; the section title still starts with a capital.
    compose.onNodeWithText("Décembre 2026").assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "en-rUS-w360dp-h640dp")
  // Real font metrics: the default graphics mode measures text far narrower than a phone does.
  @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
  fun filterChipsKeepTheirCountsAtTwiceTheFontSize() {
    val receipts = List(12) { receipt(it, draft = true) } + List(12) { receipt(it, draft = false) }
    compose.setContent {
      val density = androidx.compose.ui.platform.LocalDensity.current
      androidx.compose.runtime.CompositionLocalProvider(
          androidx.compose.ui.platform.LocalDensity provides
              androidx.compose.ui.unit.Density(density.density, fontScale = 2f)) {
            ShareMateTheme(darkTheme = false) {
              ReceiptDashboard(receipts, false, false, {}, {}, {}, {}, null)
            }
          }
    }
    listOf("All · 24", "Saved · 12", "Draft · 12").forEach { label ->
      val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
      compose
          .onNodeWithText(label, useUnmergedTree = true)
          .assertIsDisplayed()
          .performSemanticsAction(
              androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {
                it(layouts)
              }
      org.junit.Assert.assertTrue(
          "$label is cut: ${layouts.map { it.size }}",
          layouts.isNotEmpty() &&
              layouts.all { !it.isLineEllipsized(it.lineCount - 1) && !it.didOverflowHeight })
    }
  }

  @Test
  @Config(qualifiers = "en-rUS")
  fun scanHintPromisesASplitOnlyWhenTheHouseholdSharesExpenses() {
    val balances = mutableStateOf(false)
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(emptyList(), balances.value, false, {}, {}, {}, {}, null)
      }
    }
    compose.onNodeWithText("We split it with your household for you").assertDoesNotExist()
    compose.runOnIdle { balances.value = true }
    compose.onNodeWithText("We split it with your household for you").assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "en-rUS")
  fun syncErrorBannerRetriesFromInsideTheBanner() {
    var reloads = 0
    var syncRetries = 0
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(
            emptyList(),
            false,
            false,
            {},
            {},
            { reloads++ },
            {},
            null,
            syncFailed = true,
            onRetrySync = { syncRetries++ })
      }
    }
    compose.onNodeWithTag(ReceiptDashboardTestTags.RETRY).assertDoesNotExist()
    compose.onNodeWithTag(ReceiptDashboardTestTags.SYNC_RETRY).assertTextEquals("Retry")
    compose.onNodeWithTag(ReceiptDashboardTestTags.SYNC_RETRY).performClick()
    // The sync Retry retries the sync, not the local reload of the edit error banner.
    assertEquals(1, syncRetries)
    assertEquals(0, reloads)
  }

  @Test
  @Config(qualifiers = "en-rUS")
  fun noRetryIsShownWithoutAnError() {
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(emptyList(), false, false, {}, {}, {}, {}, null)
      }
    }
    compose.onNodeWithTag(ReceiptHistoryTestTags.SYNC_ERROR).assertDoesNotExist()
    compose.onNodeWithTag(ReceiptDashboardTestTags.SYNC_RETRY).assertDoesNotExist()
    compose.onNodeWithTag(ReceiptDashboardTestTags.RETRY).assertDoesNotExist()
  }

  @Test
  @Config(qualifiers = "en-rUS")
  fun emptyStateShowsATitleAndAHintForEachFilter() {
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(emptyList(), false, false, {}, {}, {}, {}, null)
      }
    }
    listOf(
            Triple(
                0,
                "No receipts yet",
                "Your scanned receipts show up here, and their items go to the fridge."),
            Triple(1, "No saved receipts yet", "Receipts show up here once their items are saved."),
            Triple(2, "No drafts yet", "Receipts you leave before saving wait here."))
        .forEach { (filter, title, hint) ->
          compose.onNodeWithTag(ReceiptDashboardTestTags.filter(filter)).performClick()
          compose.onNodeWithText(title).assertIsDisplayed()
          compose
              .onNodeWithTag(ReceiptDashboardTestTags.EMPTY_HINT)
              .assertIsDisplayed()
              .assertTextEquals(hint)
        }
  }

  @Test
  @Config(qualifiers = "en-rUS")
  fun backArrowLeavesReceiptsAndTheTitleStaysThePageTitle() {
    val back = mutableStateOf<(() -> Unit)?>(null)
    var leaves = 0
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(emptyList(), false, false, {}, {}, {}, {}, null, onBack = back.value)
      }
    }
    compose.onNodeWithTag(ReceiptDashboardTestTags.BACK).assertDoesNotExist()
    compose.runOnIdle { back.value = { leaves++ } }
    compose.onNodeWithTag(ReceiptDashboardTestTags.BACK).performClick()
    assertEquals(1, leaves)
    compose
        .onNodeWithTag(com.android.sharemate.ui.navigation.NavigationTestTags.PAGE_CONTENT)
        .assertTextEquals("Receipts")
  }

  @Test
  @Config(qualifiers = "en-rUS")
  fun syncErrorStaysVisibleWhileTheListScrolls() {
    val receipts = List(30) { receipt(it) }
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(receipts, false, false, {}, {}, {}, {}, null, syncFailed = true)
      }
    }
    compose
        .onNodeWithTag(ReceiptDashboardTestTags.HISTORY_LIST)
        .performScrollToNode(hasTestTag(ReceiptDashboardTestTags.VIEW_MORE))
    compose.onNodeWithTag(ReceiptDashboardTestTags.SCAN).assertDoesNotExist()
    compose.onNodeWithTag(ReceiptHistoryTestTags.SYNC_ERROR).assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "en-rUS-w360dp-h640dp")
  fun emptyFilterMessageIsCenteredInTheSpaceUnderTheChips() {
    compose.setContent {
      ShareMateTheme(darkTheme = false) {
        ReceiptDashboard(listOf(receipt(0, draft = false)), false, false, {}, {}, {}, {}, null)
      }
    }
    compose.onNodeWithTag(ReceiptDashboardTestTags.filter(2)).performClick()

    val chips = compose.onNodeWithTag(ReceiptDashboardTestTags.filter(2)).getBoundsInRoot()
    val list = compose.onNodeWithTag(ReceiptDashboardTestTags.HISTORY_LIST).getBoundsInRoot()
    val empty = compose.onNodeWithTag(ReceiptDashboardTestTags.EMPTY).getBoundsInRoot()
    val gap = com.android.sharemate.ui.theme.Dimens.spacingM
    val freeTop = chips.bottom + gap
    val freeBottom = list.bottom - com.android.sharemate.ui.theme.Dimens.screenVerticalPadding
    val middle = (freeTop + freeBottom) / 2
    val center = (empty.top + empty.bottom) / 2
    org.junit.Assert.assertTrue(
        "empty state centered at $center, free space centered at $middle",
        // A few dp of slack: the chips' touch area reaches a little below their visible bounds.
        (center - middle).value in -4f..4f)
  }

  private companion object {
    /** Noon UTC, so the date is December 8 in every time zone the tests may run in. */
    const val DECEMBER_8_2026 = 1796731200000L
  }
}
