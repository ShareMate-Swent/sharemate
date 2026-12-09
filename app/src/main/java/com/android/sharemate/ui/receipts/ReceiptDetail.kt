// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.android.sharemate.R
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppCardSlice
import com.android.sharemate.ui.components.AppListRow
import com.android.sharemate.ui.components.AppTag
import com.android.sharemate.ui.staging.ReceiptDeleteDialog
import com.android.sharemate.ui.staging.ReceiptTotals
import com.android.sharemate.ui.staging.receiptCost
import com.android.sharemate.ui.theme.Dimens
import com.android.sharemate.ui.theme.ShareMateTheme
import java.text.DateFormat
import java.util.Date

/** Test tags of the saved receipt detail screen. */
object ReceiptDetailTestTags {
  /** The whole detail screen. */
  const val SCREEN = "receipt_detail"
  /** Back button of the header, back to the receipt list. */
  const val BACK = "receipt_detail_back"
  /** Opens the ⋮ menu of the receipt. */
  const val MORE = "receipt_detail_more"
  /** The ⋮ menu of the receipt. */
  const val MENU = "receipt_detail_menu"
  /** "Review items" in the menu: opens the review step of the receipt. */
  const val REVIEW = "receipt_detail_review"
  /** "Delete receipt" in the menu, only for the receipt owner; asks for confirmation first. */
  const val DELETE = "receipt_detail_delete"
  /** Explains that the last change to the receipt, such as its deletion, could not be saved. */
  const val ERROR = "receipt_detail_error"
  /** Card with the status tag, the title and the payer, date and member count. */
  const val SUMMARY = "receipt_detail_summary"
  /** Status tag of the receipt in its summary card, "Saved" once it is saved. */
  const val STATUS = "receipt_detail_status"
  /** "Paid by … · date · shared with n" line of the summary card. */
  const val SUMMARY_LINE = "receipt_detail_summary_line"
  /** "Receipt total" line of the totals card. */
  const val RECEIPT_TOTAL = "receipt_detail_total"
  /** "Your share" line of the totals card. */
  const val YOUR_SHARE = "receipt_detail_your_share"

  /** Row of the item with this ID. */
  fun item(id: String) = "receipt_detail_item_$id"

  /** "Shared" or "Personal" tag of the item with this ID. */
  fun itemTag(id: String) = "receipt_detail_item_tag_$id"
}

/**
 * Read-only detail of a saved receipt: its photo, a summary card, its items and its totals. Editing
 * starts from the ⋮ menu, which opens the review step; nothing on this screen writes the receipt,
 * except "Delete receipt" after its confirmation.
 *
 * @param receipt The saved receipt to show.
 * @param userId ID of the signed-in user, whose share is shown and who is called "You".
 * @param members Display names of the household members by ID; unknown IDs are shown as they are.
 * @param online Whether the device is online, or null when unknown; changes the pending tag.
 * @param onBack Goes back to the receipt list.
 * @param onReview Opens the review step of this receipt.
 * @param onDelete Deletes the receipt once confirmed; null hides "Delete receipt" (not the owner).
 * @param onExpandPhoto Opens the receipt photo with this URI full screen.
 * @param actionsEnabled Whether the menu can be opened, false while the receipt is being deleted.
 * @param error Whether the last change to the receipt, such as its deletion, could not be saved.
 */
@Composable
internal fun ReceiptDetailScreen(
    receipt: RetainedReceipt,
    userId: String,
    members: Map<String, String>,
    online: Boolean?,
    onBack: () -> Unit,
    onReview: () -> Unit,
    onDelete: (() -> Unit)?,
    onExpandPhoto: (String) -> Unit,
    actionsEnabled: Boolean = true,
    error: Boolean = false,
) {
  val title =
      receipt.details?.title?.takeIf { it.isNotBlank() }
          ?: stringResource(R.string.receipt_untitled)
  val items = receipt.submission.items
  LazyColumn(
      Modifier.fillMaxSize()
          .background(MaterialTheme.colorScheme.surfaceContainerLow)
          .testTag(ReceiptDetailTestTags.SCREEN),
      contentPadding =
          PaddingValues(
              start = Dimens.screenHorizontalPadding,
              end = Dimens.screenHorizontalPadding,
              bottom = Dimens.screenVerticalPadding)) {
        spaced {
          ReceiptHeader(title, onBack = onBack, backTag = ReceiptDetailTestTags.BACK) {
            ReceiptDetailMenu(actionsEnabled, onReview, onDelete)
          }
        }
        if (error)
            spaced {
              AppBanner(
                  stringResource(R.string.receipt_edit_failed),
                  AppBannerTone.ERROR,
                  ReceiptDetailTestTags.ERROR)
            }
        receipt.details
            ?.photoUri
            ?.takeIf { it.isNotBlank() }
            ?.let { uri -> spaced { ReceiptPhotoButton(uri, onExpandPhoto) } }
        spaced { ReceiptSummaryCard(receipt, title, userId, members, online) }
        val showSharing = receipt.submission.sharing == ItemSharing.SHARED
        itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
          AppCardSlice(
              first = index == 0,
              last = index == items.lastIndex,
              modifier = if (index == 0) Modifier.padding(top = Dimens.spacingM) else Modifier) {
                ReceiptDetailItem(item, showSharing)
              }
        }
        spaced { ReceiptDetailTotals(receipt, userId) }
      }
}

/** An item set apart from the one above it by the usual gap of the receipt pages. */
private fun LazyListScope.spaced(content: @Composable () -> Unit) {
  item { Box(Modifier.padding(top = Dimens.spacingM)) { content() } }
}

/**
 * The ⋮ button and its menu: "Review items", then "Delete receipt" in red when [onDelete] is set,
 * which asks for confirmation before calling it.
 */
@Composable
private fun ReceiptDetailMenu(enabled: Boolean, onReview: () -> Unit, onDelete: (() -> Unit)?) {
  var menuOpen by rememberSaveable { mutableStateOf(false) }
  var confirmOpen by rememberSaveable { mutableStateOf(false) }
  Box {
    IconButton(
        onClick = { menuOpen = true },
        enabled = enabled,
        modifier = Modifier.testTag(ReceiptDetailTestTags.MORE)) {
          Icon(
              Icons.Outlined.MoreVert,
              contentDescription = stringResource(R.string.receipt_more_actions))
        }
    DropdownMenu(
        expanded = menuOpen && enabled,
        onDismissRequest = { menuOpen = false },
        modifier = Modifier.testTag(ReceiptDetailTestTags.MENU)) {
          DropdownMenuItem(
              text = { Text(stringResource(R.string.staging_title)) },
              onClick = {
                menuOpen = false
                onReview()
              },
              modifier = Modifier.testTag(ReceiptDetailTestTags.REVIEW))
          if (onDelete != null) {
            DropdownMenuItem(
                text = {
                  Text(
                      stringResource(R.string.receipt_delete_receipt),
                      color = MaterialTheme.colorScheme.error)
                },
                onClick = {
                  menuOpen = false
                  confirmOpen = true
                },
                modifier = Modifier.testTag(ReceiptDetailTestTags.DELETE))
          }
        }
  }
  if (confirmOpen && onDelete != null && enabled)
      ReceiptDeleteDialog(
          onConfirm = {
            confirmOpen = false
            onDelete()
          },
          onDismiss = { confirmOpen = false })
}

/** The status tag, the title and "Paid by … · date · shared with n" of [receipt]. */
@Composable
private fun ReceiptSummaryCard(
    receipt: RetainedReceipt,
    title: String,
    userId: String,
    members: Map<String, String>,
    online: Boolean?,
) {
  val colors = MaterialTheme.colorScheme
  val locale = LocalConfiguration.current.locales[0]
  val expense = receipt.submission.expense
  // Never show a raw user id: profiles may still be loading, or the payer may have left.
  val unknownPayer = stringResource(R.string.household_member_unknown)
  val payer =
      expense?.paidBy?.let { id ->
        if (id == userId) stringResource(R.string.household_members_you)
        else members[id]?.takeIf { it.isNotBlank() && it != id } ?: unknownPayer
      }
  val date =
      receipt.details?.scannedAtMillis?.let {
        DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(it))
      }
  val sharedWith =
      expense?.shares?.size?.let {
        pluralStringResource(R.plurals.receipt_detail_shared_with, it, it)
      }
  val line =
      listOfNotNull(
              payer?.let { stringResource(R.string.receipt_detail_paid_by, it) }, date, sharedWith)
          .joinToString(SUMMARY_SEPARATOR)
  AppCard(Modifier.testTag(ReceiptDetailTestTags.SUMMARY)) {
    Column(
        Modifier.padding(vertical = Dimens.spacingM),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
          AppTag(
              stringResource(receiptBadgeLabel(receipt, online)),
              Modifier.testTag(ReceiptDetailTestTags.STATUS),
              colors = badgeColors(receipt))
          Text(title, color = colors.onSurface, style = MaterialTheme.typography.titleMedium)
          if (line.isNotEmpty())
              Text(
                  line,
                  Modifier.testTag(ReceiptDetailTestTags.SUMMARY_LINE),
                  color = colors.onSurfaceVariant,
                  style = MaterialTheme.typography.bodySmall)
        }
  }
}

/** Joins the parts of the summary line, as in the receipt rows of the list. */
private const val SUMMARY_SEPARATOR = " · "

/**
 * One item: its name, "Qty n · price" (or "Qty n" without a price) and, in a shared household, a
 * "Shared" or "Personal" tag instead of the review's switch.
 */
@Composable
private fun ReceiptDetailItem(item: StagedItem, showSharing: Boolean) {
  val subtitle =
      item.priceCents?.let {
        stringResource(R.string.receipt_detail_item_subtitle, item.quantity, receiptCost(it))
      } ?: stringResource(R.string.staging_quantity, item.quantity)
  val status = ShareMateTheme.statusColors
  AppListRow(
      title = item.name,
      subtitle = subtitle,
      modifier = Modifier.testTag(ReceiptDetailTestTags.item(item.id)),
      trailing =
          if (showSharing) {
            {
              AppTag(
                  stringResource(
                      if (item.includedInExpense) R.string.fridge_item_shared
                      else R.string.fridge_item_personal),
                  Modifier.testTag(ReceiptDetailTestTags.itemTag(item.id)),
                  colors = if (item.includedInExpense) status.shared else status.personal)
            }
          } else null)
}

/**
 * "Receipt total" and, when the receipt has a shared expense, "Your share": the user's part of it,
 * 0 when they do not take part.
 */
@Composable
private fun ReceiptDetailTotals(receipt: RetainedReceipt, userId: String) {
  val items = receipt.submission.items
  val shared =
      items
          .filter { it.includedInExpense }
          .fold<StagedItem, Long?>(0L) { sum, item ->
            val price = item.priceCents
            if (sum == null || price == null || Long.MAX_VALUE - sum < price) null else sum + price
          }
  val total = ReceiptTotals.from(items, shared).full
  val expense = receipt.submission.expense
  AppCard {
    Column(Modifier.padding(vertical = Dimens.spacingXs)) {
      TotalRow(
          R.string.receipt_total, total, ReceiptDetailTestTags.RECEIPT_TOTAL, emphasized = true)
      if (expense != null) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        TotalRow(
            R.string.receipt_detail_your_share,
            expense.shares[userId] ?: 0L,
            ReceiptDetailTestTags.YOUR_SHARE,
            emphasized = false)
      }
    }
  }
}

/** One line of the totals card: the [label] on the left and the amount on the right. */
@Composable
private fun TotalRow(label: Int, cents: Long?, tag: String, emphasized: Boolean) {
  val colors = MaterialTheme.colorScheme
  Row(
      Modifier.fillMaxWidth().heightIn(min = Dimens.minTouchTarget).testTag(tag).semantics(
          mergeDescendants = true) {},
      horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
      verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(label),
            Modifier.weight(1f),
            color = if (emphasized) colors.onSurface else colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (emphasized) FontWeight.Bold else null)
        Text(
            receiptCost(cents),
            color = if (emphasized) colors.onSurface else colors.primary,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold)
      }
}
