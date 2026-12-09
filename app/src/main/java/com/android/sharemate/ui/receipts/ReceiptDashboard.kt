// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.android.sharemate.R
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerAction
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCardSlice
import com.android.sharemate.ui.components.AppChip
import com.android.sharemate.ui.components.AppListRow
import com.android.sharemate.ui.components.AppSecondaryButton
import com.android.sharemate.ui.components.AppTag
import com.android.sharemate.ui.components.AppTagDefaults
import com.android.sharemate.ui.finance.BalancesTestTags
import com.android.sharemate.ui.theme.Dimens
import com.android.sharemate.ui.theme.ShareMateTheme
import com.android.sharemate.ui.theme.StatusColor
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Sizes used only by the receipt dashboard. Shared sizes live in `Dimens`. */
internal object ReceiptDashboardLayout {
  /** Side of the square icon tile of the scan card. */
  val scanTileSize = 56.dp

  /** Size of the scan icon inside its tile. */
  val scanIconSize = 28.dp

  /** Side of the square tile with the store initial at the start of a receipt row. */
  val storeTileSize = 44.dp

  /** Diameter of the round pastel bubble above an empty list message. */
  val emptyBubbleSize = 96.dp

  /** Size of the icon inside the empty bubble. */
  val emptyIconSize = 40.dp
}

/**
 * The receipt filters, in the order of their chips, with the title and hint of their empty state.
 */
private enum class ReceiptFilter(val label: Int, val empty: Int, val emptyHint: Int) {
  ALL(
      R.string.receipt_filter_all,
      R.string.receipt_empty_history,
      R.string.receipt_empty_history_hint),
  SAVED(
      R.string.receipt_status_saved,
      R.string.receipt_empty_saved,
      R.string.receipt_empty_saved_hint),
  DRAFTS(
      R.string.receipt_status_draft,
      R.string.receipt_empty_drafts,
      R.string.receipt_empty_drafts_hint);

  fun matches(receipt: RetainedReceipt): Boolean =
      when (this) {
        ALL -> true
        SAVED -> receipt.phase == InventorySavePhase.CONFIRMED
        DRAFTS -> receipt.submission.draft
      }
}

/**
 * The receipts home: a scan card, the balance entry, filters with their counts and the receipts
 * grouped by month, newest first, [RECEIPT_PAGE_SIZE] at a time.
 *
 * @param receipts The receipts kept on this device.
 * @param showBalances Whether the household shares expenses, so the balance entry is shown.
 * @param error Whether the last receipt change could not be saved; shows a banner with Retry.
 * @param onScan Starts a new receipt scan.
 * @param onBalances Opens the Balances screen.
 * @param onRetry Reloads the receipts, from the Retry of the edit error banner.
 * @param onOpen Opens the receipt with this id.
 * @param onPurchase Starts a barcode purchase, when it is offered here.
 * @param balance The user's net balance in cents, or null while it is unknown.
 * @param online Whether the device is online, or null when unknown; changes the pending badge.
 * @param syncFailed Whether receipt updates from the household are unavailable.
 * @param onBack Leaves Receipts from the back arrow of the header; null hides the arrow.
 * @param onRetrySync Retries the failed sync operations, from the Retry of the sync error banner.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReceiptDashboard(
    receipts: List<RetainedReceipt>,
    showBalances: Boolean,
    error: Boolean,
    onScan: () -> Unit,
    onBalances: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit,
    onPurchase: (() -> Unit)?,
    balance: Long? = null,
    online: Boolean? = null,
    syncFailed: Boolean = false,
    onBack: (() -> Unit)? = null,
    onRetrySync: () -> Unit = {},
) {
  var filterIndex by rememberSaveable { mutableIntStateOf(0) }
  var limit by rememberSaveable { mutableIntStateOf(RECEIPT_PAGE_SIZE) }
  val filter = ReceiptFilter.entries[filterIndex]
  val filtered =
      receipts.sortedByDescending { it.details?.scannedAtMillis ?: 0L }.filter(filter::matches)
  val locale = LocalConfiguration.current.locales[0]
  Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
    // Pinned above the list, so a user scrolling for a missing receipt still sees why.
    if (syncFailed) {
      AppBanner(
          stringResource(R.string.receipt_sync_failed),
          AppBannerTone.ERROR,
          ReceiptHistoryTestTags.SYNC_ERROR,
          action =
              AppBannerAction(
                  stringResource(R.string.receipt_sync_retry),
                  onRetrySync,
                  ReceiptDashboardTestTags.SYNC_RETRY),
          modifier =
              Modifier.padding(
                  start = Dimens.screenHorizontalPadding,
                  top = Dimens.spacingM,
                  end = Dimens.screenHorizontalPadding))
    }
    val listState = rememberLazyListState()
    LazyColumn(
        Modifier.fillMaxWidth().weight(1f).testTag(ReceiptDashboardTestTags.HISTORY_LIST),
        state = listState,
        contentPadding =
            PaddingValues(
                start = Dimens.screenHorizontalPadding,
                end = Dimens.screenHorizontalPadding,
                bottom = Dimens.screenVerticalPadding)) {
          spaced {
            ReceiptHeader(
                stringResource(R.string.receipts_title), onBack = onBack, pageTitle = true)
          }
          if (error)
              spaced {
                AppBanner(
                    stringResource(R.string.receipt_edit_failed),
                    AppBannerTone.ERROR,
                    ReceiptDashboardTestTags.EDIT_ERROR,
                    action =
                        AppBannerAction(
                            stringResource(R.string.receipt_sync_retry),
                            onRetry,
                            ReceiptDashboardTestTags.RETRY))
              }
          spaced { ScanCard(onScan, onPurchase, splitsExpenses = showBalances) }
          if (showBalances) spaced { BalanceEntry(balance, onBalances) }
          spaced {
            // The chips wrap onto a new line instead of cutting the last one at large font sizes.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                  ReceiptFilter.entries.forEach { option ->
                    AppChip(
                        label =
                            stringResource(
                                R.string.receipt_filter_count,
                                stringResource(option.label),
                                receipts.count(option::matches)),
                        selected = option == filter,
                        onClick = {
                          filterIndex = option.ordinal
                          limit = RECEIPT_PAGE_SIZE
                        },
                        modifier =
                            Modifier.testTag(ReceiptDashboardTestTags.filter(option.ordinal)))
                  }
                }
          }
          if (filtered.isEmpty())
              item(key = EMPTY_ITEM_KEY) {
                // Fills the space left under the chips, so the message sits in its middle.
                val free by remember {
                  derivedStateOf { listState.heightBelowItem(EMPTY_ITEM_KEY) }
                }
                Box(
                    Modifier.fillMaxWidth()
                        .heightIn(min = with(LocalDensity.current) { free.toDp() })
                        .padding(top = Dimens.spacingM),
                    contentAlignment = Alignment.Center) {
                      EmptyReceipts(stringResource(filter.empty), stringResource(filter.emptyHint))
                    }
              }
          receiptSections(filtered.take(limit), locale, online, onOpen)
          if (limit < filtered.size)
              spaced {
                AppSecondaryButton(
                    text = stringResource(R.string.receipt_view_more),
                    onClick = { limit = nextReceiptLimit(limit, filtered.size) },
                    modifier = Modifier.fillMaxWidth().testTag(ReceiptDashboardTestTags.VIEW_MORE))
              }
        }
  }
}

/** Key of the item that shows the message of an empty filter. */
private const val EMPTY_ITEM_KEY = "empty"

/**
 * The height from the top of the visible item with this [key] to the end of the list's content
 * area, in pixels; 0 while it is not laid out.
 */
private fun LazyListState.heightBelowItem(key: Any): Int {
  val info = layoutInfo
  val item = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return 0
  return (info.viewportEndOffset - info.afterContentPadding - item.offset).coerceAtLeast(0)
}

/** Month and year, ordered and spelled as the locale writes them, for the month titles. */
private const val MONTH_TITLE_SKELETON = "MMMMyyyy"

/** An item set apart from the one above it by the usual gap of the dashboard. */
private fun LazyListScope.spaced(key: Any? = null, content: @Composable () -> Unit) {
  item(key = key) { Box(Modifier.padding(top = Dimens.spacingM)) { content() } }
}

/**
 * One titled card per month, holding the receipts scanned that month in the given order. Each
 * receipt is its own lazy item, a slice of the card, so a long month still scrolls lazily.
 */
private fun LazyListScope.receiptSections(
    receipts: List<RetainedReceipt>,
    locale: Locale,
    online: Boolean?,
    onOpen: (String) -> Unit,
) {
  val month = android.icu.text.DateFormat.getInstanceForSkeleton(MONTH_TITLE_SKELETON, locale)
  receipts
      .groupBy { receipt ->
        receipt.details?.scannedAtMillis?.let {
          month.format(Date(it)).replaceFirstChar { first -> first.titlecase(locale) }
        }
      }
      .forEach { (title, rows) ->
        spaced(key = "month-$title") {
          title?.let {
            Text(
                it,
                Modifier.padding(bottom = Dimens.spacingXs),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleMedium)
          }
        }
        rows.forEachIndexed { index, receipt ->
          item(key = receipt.submission.id) {
            AppCardSlice(first = index == 0, last = index == rows.lastIndex) {
              ReceiptRow(receipt, locale, online) { onOpen(receipt.submission.id) }
            }
          }
        }
      }
}

/** A receipt: the store initial, its title, its item count and date, and its save status. */
@Composable
private fun ReceiptRow(
    receipt: RetainedReceipt,
    locale: Locale,
    online: Boolean?,
    onClick: () -> Unit
) {
  val title =
      receipt.details?.title?.takeIf { it.isNotBlank() }
          ?: stringResource(R.string.receipt_untitled)
  val count = receipt.submission.items.size
  val items = pluralStringResource(R.plurals.receipt_product_count, count, count)
  val date =
      receipt.details?.scannedAtMillis?.let {
        DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(it))
      }
  AppListRow(
      title = title,
      subtitle = date?.let { stringResource(R.string.receipt_row_subtitle, items, it) } ?: items,
      onClick = onClick,
      modifier = Modifier.testTag(ReceiptDashboardTestTags.card(receipt.submission.id)),
      leading = { StoreTile(receipt.details?.title.orEmpty()) },
      trailing = {
        AppTag(stringResource(receiptBadgeLabel(receipt, online)), colors = badgeColors(receipt))
      })
}

/**
 * The pastel pair of a receipt's status tag: green when saved, amber for drafts, red when it
 * failed, was refused or could not be verified.
 */
@Composable
internal fun badgeColors(receipt: RetainedReceipt): StatusColor {
  val status = ShareMateTheme.statusColors
  return when (receiptBadgeLabel(receipt, online = null)) {
    R.string.receipt_status_saved -> status.fresh
    R.string.receipt_status_draft -> status.expiringSoon
    R.string.receipt_badge_failed,
    R.string.receipt_badge_rejected,
    R.string.receipt_badge_unverified -> status.expired
    else -> AppTagDefaults.colors()
  }
}

/** A square tile with the first letter of the store, or a receipt icon when it has no title. */
@Composable
private fun StoreTile(title: String) {
  val status = ShareMateTheme.statusColors
  val palette = listOf(status.personal, status.shared, status.fresh, AppTagDefaults.colors())
  val initial = title.trim().firstOrNull()?.uppercaseChar()
  val colors = palette[Math.floorMod(title.trim().lowercase().hashCode(), palette.size)]
  Box(
      Modifier.size(ReceiptDashboardLayout.storeTileSize)
          .background(colors.container, RoundedCornerShape(Dimens.cornerRadiusS)),
      contentAlignment = Alignment.Center) {
        if (initial != null)
            Text(
                initial.toString(),
                color = colors.content,
                style = MaterialTheme.typography.titleMedium)
        else
            Icon(
                Icons.AutoMirrored.Filled.ReceiptLong,
                contentDescription = null,
                tint = colors.content)
      }
}

/**
 * The card that starts a scan, and below it the barcode purchase link when [onPurchase] is set. It
 * promises to split the receipt only when the household [splitsExpenses].
 */
@Composable
private fun ScanCard(onScan: () -> Unit, onPurchase: (() -> Unit)?, splitsExpenses: Boolean) {
  val colors = MaterialTheme.colorScheme
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Surface(
        onClick = onScan,
        shape = RoundedCornerShape(Dimens.cornerRadiusXl),
        color = colors.surface,
        border = BorderStroke(Dimens.borderWidth, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag(ReceiptDashboardTestTags.SCAN)) {
          Row(
              Modifier.padding(Dimens.spacingL),
              horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
              verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(ReceiptDashboardLayout.scanTileSize)
                        .background(colors.primary, RoundedCornerShape(Dimens.cornerRadiusM)),
                    contentAlignment = Alignment.Center) {
                      Icon(
                          Icons.Default.DocumentScanner,
                          contentDescription = null,
                          tint = colors.onPrimary,
                          modifier = Modifier.size(ReceiptDashboardLayout.scanIconSize))
                    }
                Column(Modifier.weight(1f)) {
                  Text(
                      stringResource(R.string.scan_receipt),
                      color = colors.onSurface,
                      style = MaterialTheme.typography.titleMedium)
                  if (splitsExpenses) {
                    Text(
                        stringResource(R.string.receipt_scan_hint),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                  }
                }
              }
        }
    if (onPurchase != null)
        TextButton(onClick = onPurchase) { Text(stringResource(R.string.purchase_barcode_start)) }
  }
}

/** The user's balance in a tinted strip that opens Balances. */
@Composable
private fun BalanceEntry(balance: Long?, onBalances: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val amount = balance?.let { java.math.BigDecimal.valueOf(it, 2).abs().toPlainString() }
  Surface(
      onClick = onBalances,
      shape = RoundedCornerShape(Dimens.cornerRadiusM),
      color = colors.primaryContainer,
      modifier = Modifier.fillMaxWidth().testTag(BalancesTestTags.ENTRY)) {
        Row(
            Modifier.padding(Dimens.cardPadding),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            verticalAlignment = Alignment.CenterVertically) {
              Text(
                  when {
                    balance == null -> stringResource(R.string.receipt_balance_loading)
                    balance == 0L -> stringResource(R.string.receipt_balance_settled)
                    balance > 0L ->
                        stringResource(R.string.receipt_balance_credit, amount.orEmpty())
                    else -> stringResource(R.string.receipt_balance_owe, amount.orEmpty())
                  },
                  Modifier.weight(1f),
                  color =
                      when {
                        balance != null && balance < 0L -> colors.error
                        balance != null && balance > 0L -> ShareMateTheme.statusColors.fresh.content
                        else -> colors.onSurface
                      },
                  style = MaterialTheme.typography.titleSmall)
              Text(
                  stringResource(R.string.receipt_view_balances),
                  color = colors.primary,
                  style = MaterialTheme.typography.labelMedium)
              Icon(
                  Icons.AutoMirrored.Filled.ArrowForward,
                  contentDescription = null,
                  tint = colors.primary)
            }
      }
}

/** A receipt icon in a pastel bubble above the [message] of an empty filter and its [hint]. */
@Composable
private fun EmptyReceipts(message: String, hint: String) {
  val colors = MaterialTheme.colorScheme
  Column(
      Modifier.fillMaxWidth()
          .padding(vertical = Dimens.spacingL)
          .testTag(ReceiptDashboardTestTags.EMPTY),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        Box(
            Modifier.size(ReceiptDashboardLayout.emptyBubbleSize)
                .background(colors.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center) {
              Icon(
                  Icons.AutoMirrored.Filled.ReceiptLong,
                  contentDescription = null,
                  tint = colors.primary,
                  modifier = Modifier.size(ReceiptDashboardLayout.emptyIconSize))
            }
        Text(
            message,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium)
        Text(
            hint,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
            modifier =
                Modifier.padding(horizontal = Dimens.spacingL)
                    .testTag(ReceiptDashboardTestTags.EMPTY_HINT))
      }
}
