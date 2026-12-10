// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.sharemate.R
import com.android.sharemate.model.staging.Prices
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.components.AppSecondaryButton
import com.android.sharemate.ui.components.AppTag
import com.android.sharemate.ui.fridge.labelRes
import com.android.sharemate.ui.receipts.ReceiptHeader
import com.android.sharemate.ui.receipts.ReceiptProgress
import com.android.sharemate.ui.theme.Dimens
import com.android.sharemate.ui.theme.ShareMateTheme

private const val ITEM_NAME_MAX_LINES = 1
private const val COMPACT_ITEM_NAME_MAX_LINES = 2

object StagingTestTags {
  const val CONTENT = "staging_content"
  const val BACK = "staging_back"
  const val LIST = "staging_list"
  const val EMPTY = "staging_empty"
  const val CONFIRM = "staging_confirm"
  const val ADD = "staging_add"
  const val TOTAL = "staging_total"
  const val RECEIPT_TOTAL = "staging_receipt_total"
  const val PERSONAL_SUBTOTAL = "staging_personal_subtotal"
  /** Confirms the reviewed payer and participant allocation. */
  const val CONFIRM_PURCHASE = "staging_confirm_purchase"
  const val PURCHASE_ERROR = "staging_purchase_error"
  /** "Paid by" field of the sharing step; it opens the [payer] options. */
  const val PAYER = "staging_payer"
  /** The current user's cost, last line of the sharing step's subtotals. */
  const val YOUR_COST = "staging_your_cost"
  /** Opens the receipt actions menu. */
  const val RECEIPT_MORE = "receipt_more"
  /** Requests receipt deletion, before confirmation. */
  const val RECEIPT_DELETE = "receipt_delete"
  /** Receipt actions popup surface. */
  const val RECEIPT_MENU = "receipt_menu"
  /** Receipt deletion confirmation surface. */
  const val RECEIPT_DELETE_DIALOG = "receipt_delete_dialog"
  /** Explains why items without prices cannot be confirmed. */
  const val MISSING_PRICES = "staging_missing_prices"
  /** Explains why a saved receipt could not be corrected. */
  const val CONFIRMATION_ERROR = "staging_confirmation_error"

  fun item(id: String) = "staging_item_$id"

  fun delete(id: String) = "staging_delete_$id"

  /** Holds the "Item deleted" snackbar of the review step, with its Undo action. */
  const val DELETED_SNACKBAR = "staging_deleted_snackbar"

  fun costSharing(id: String) = "staging_share_cost_$id"

  fun payer(id: String) = "staging_payer_$id"

  fun participant(id: String) = "staging_participant_$id"

  fun share(id: String) = "staging_share_$id"

  /** Profile photo of a member in the sharing step. */
  fun avatar(id: String) = "staging_avatar_$id"

  /** Placeholder shown while a member has no photo, or it has not loaded. */
  fun avatarPlaceholder(id: String) = "staging_avatar_placeholder_$id"
}

/**
 * Options supplied by receipt history. The default state also supports new scans.
 *
 * @property savedPurchase whether this screen has confirmed a correction and should show step 3.
 * @property confirmationError the message shown when a correction could not start, if any.
 * @property onDeleteReceipt opens deletion for the receipt owner. Null when deletion is
 *   unavailable.
 * @property sharingBlocked whether receipt ownership prevents restoring the shared charge.
 */
data class SavedReceiptState(
    val savedPurchase: Boolean = false,
    val confirmationError: String? = null,
    val onDeleteReceipt: (() -> Unit)? = null,
    val sharingBlocked: Boolean = false,
)

/**
 * Staging screen where the user reviews scanned items before saving them. [onConfirm] receives the
 * final list; saving it is up to the caller (US-25).
 *
 * When [onScanBarcode] is set, a "Scan barcode" button next to "Add item" scans a product barcode,
 * which is appended to the list. [memberPhotos] maps member ids to their profile photo URLs, shown
 * next to each member in the sharing step.
 */
@Composable
fun StagingScreen(
    viewModel: StagingViewModel,
    onConfirm: (List<StagedItem>) -> Unit,
    onBack: () -> Unit,
    actionsEnabled: Boolean = true,
    statusContent: @Composable () -> Unit = {},
    onConfirmPurchase: ((ReviewedPurchase) -> Unit)? = null,
    separateSharingStep: Boolean = false,
    previewContent: @Composable () -> Unit = {},
    itemActions: @Composable () -> Unit = {},
    savedReceipt: SavedReceiptState = SavedReceiptState(),
    onScanBarcode: (() -> Unit)? = null,
    memberPhotos: Map<String, String> = emptyMap(),
) {
  val state = viewModel.state.collectAsState().value
  val savedPurchase = savedReceipt.savedPurchase
  var sharing by rememberSaveable { mutableStateOf(false) }
  val showSharing = state.purchase != null && (state.items.isEmpty() || state.hasSharedCost)
  val stagedPurchase = separateSharingStep && showSharing
  val canConfirmPurchase =
      actionsEnabled &&
          !savedReceipt.sharingBlocked &&
          state.canConfirm &&
          state.purchasePreview?.error == null &&
          onConfirmPurchase != null
  val confirmPurchase: () -> Unit = {
    viewModel.confirmedPurchase()?.let { onConfirmPurchase?.invoke(it) }
    Unit
  }
  BackHandler(enabled = stagedPurchase && sharing) { sharing = false }
  if (stagedPurchase && sharing) {
    // As in the review step, the page scrolls under a pinned "Confirm purchase".
    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(Dimens.screenHorizontalPadding)) {
          Column(
              Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
              verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                ReceiptHeader(
                    title = stringResource(R.string.receipt_share_expense),
                    onBack = { sharing = false },
                    backTag = StagingTestTags.BACK,
                    actions = { ReceiptDeleteActions(savedReceipt.onDeleteReceipt) })
                ReceiptProgress(if (savedPurchase) 3 else 2)
                if (!savedReceipt.sharingBlocked) {
                  PurchaseReviewContent(
                      state.purchasePreview,
                      checkNotNull(state.purchase),
                      viewModel::selectPayer,
                      viewModel::toggleParticipant,
                      actionsEnabled,
                      totals = state.receiptTotals,
                      memberPhotos = memberPhotos)
                }
              }
          // The save feedback stays pinned right above "Confirm purchase", so the result of a
          // tap shows even when the member list is longer than the screen. Capped, and
          // scrolling inside, so several banners never push the button off a small screen.
          Column(
              Modifier.heightIn(max = StagingLayout.StatusMaxHeight)
                  .verticalScroll(rememberScrollState())) {
                statusContent()
              }
          Spacer(Modifier.height(Dimens.spacingM))
          if (!savedPurchase)
              ConfirmPurchaseButton(
                  canConfirmPurchase, confirmPurchase, stringResource(R.string.purchase_confirm))
        }
  } else {
    StagingContent(
        state = state,
        onItemClick = { if (actionsEnabled) viewModel.startEditing(it) },
        onDeleteItem = { if (actionsEnabled) viewModel.deleteItem(it) },
        onRestoreItem = { item, index -> if (actionsEnabled) viewModel.restoreItem(item, index) },
        onConfirm = {
          if (actionsEnabled || savedPurchase) {
            if (stagedPurchase) sharing = true else viewModel.confirmedItems()?.let(onConfirm)
          }
        },
        onBack = onBack,
        actionsEnabled = actionsEnabled,
        statusContent = {
          state.purchase
              ?.takeIf { showSharing && !stagedPurchase }
              ?.let {
                PurchaseReviewContent(
                    state.purchasePreview,
                    it,
                    viewModel::selectPayer,
                    viewModel::toggleParticipant,
                    actionsEnabled,
                    showTotal = false,
                    memberPhotos = memberPhotos,
                )
                ConfirmPurchaseButton(
                    canConfirmPurchase, confirmPurchase, stringResource(R.string.purchase_confirm))
              }
          statusContent()
        },
        onAddItem = viewModel::startAdding,
        continueToSharing = stagedPurchase,
        compactReview = separateSharingStep && state.purchase != null,
        onCostSharingChange = viewModel::setIncludedInExpense.takeIf { state.purchase != null },
        previewContent = previewContent,
        itemActions = itemActions,
        savedReceipt = savedReceipt,
        onScanBarcode = onScanBarcode,
    )
  }
  state.draft
      ?.takeIf { actionsEnabled }
      ?.let { draft ->
        StagedItemEditDialog(
            draft = draft,
            onNameChange = viewModel::updateDraftName,
            onQuantityChange = viewModel::updateDraftQuantity,
            onPriceChange = viewModel::updateDraftPrice,
            onCategoryChange = viewModel::updateDraftCategory,
            onExpirationDateChange = viewModel::updateDraftExpirationDate,
            onSave = viewModel::saveDraft,
            onCancel = viewModel::cancelEditing,
            onCostSharingChange =
                viewModel::updateDraftCostSharing.takeIf { state.purchase != null },
            onDelete = draft.itemId?.let { id -> { viewModel.deleteItem(id) } },
        )
      }
}

/**
 * Stateless content of [StagingScreen], so it can be tested and previewed with any state. A
 * [compactReview] is the receipt review step of the redesign; otherwise the plain list is shown.
 * [onScanBarcode] adds a "Scan barcode" button next to "Add item". In the review step, a row swiped
 * to the right goes to [onDeleteItem], and the Undo of the snackbar that follows to [onRestoreItem]
 * with the item and its former index; without [onRestoreItem], no snackbar shows.
 */
@Composable
fun StagingContent(
    state: StagingUiState,
    onItemClick: (String) -> Unit,
    onDeleteItem: (String) -> Unit,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    actionsEnabled: Boolean = true,
    statusContent: @Composable () -> Unit = {},
    onAddItem: (() -> Unit)? = null,
    continueToSharing: Boolean = false,
    previewContent: @Composable () -> Unit = {},
    itemActions: @Composable () -> Unit = {},
    savedReceipt: SavedReceiptState = SavedReceiptState(),
    compactReview: Boolean = continueToSharing,
    onCostSharingChange: ((String, Boolean) -> Unit)? = null,
    onScanBarcode: (() -> Unit)? = null,
    onRestoreItem: ((StagedItem, Int) -> Unit)? = null,
) {
  if (compactReview) {
    CompactReview(
        state,
        onItemClick,
        ReviewDeletion(onDeleteItem, onRestoreItem),
        onConfirm,
        onBack,
        actionsEnabled,
        statusContent,
        onAddItem,
        continueToSharing,
        previewContent,
        itemActions,
        savedReceipt,
        onCostSharingChange,
        onScanBarcode)
    return
  }
  val savedPurchase = savedReceipt.savedPurchase
  val totals = state.receiptTotals?.takeIf { state.items.isNotEmpty() }
  var showMissingPrices by remember { mutableStateOf(false) }
  if (!state.hasMissingPrices) showMissingPrices = false
  Column(
      Modifier.fillMaxSize()
          .background(MaterialTheme.colorScheme.surfaceContainerLow)
          .padding(
              horizontal = Dimens.screenHorizontalPadding,
              vertical = Dimens.screenVerticalPadding,
          )) {
        ReceiptHeader(
            title = stringResource(R.string.staging_title),
            onBack = onBack,
            backTag = StagingTestTags.BACK,
            actions = { ReceiptDeleteActions(savedReceipt.onDeleteReceipt) },
        )
        LazyColumn(
            modifier =
                Modifier.weight(1f)
                    .fillMaxWidth()
                    .then(
                        if (state.items.isEmpty()) Modifier
                        else Modifier.testTag(StagingTestTags.LIST)),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
          item(key = DESCRIPTION_KEY) {
            previewContent()
            Text(
                text = stringResource(R.string.staging_description),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Dimens.spacingM))
          }
          if (state.items.isEmpty()) {
            item(key = EMPTY_KEY) { EmptyItems() }
          } else {
            items(state.items, key = { it.id }) { item ->
              StagedItemRow(
                  item,
                  onClick = { onItemClick(item.id) },
                  onDelete = { onDeleteItem(item.id) },
                  enabled = actionsEnabled,
                  onCostSharingChange =
                      onCostSharingChange?.let { change ->
                        { included -> change(item.id, included) }
                      },
              )
            }
          }
          item(key = STATUS_KEY) {
            if (onAddItem != null && !savedPurchase) {
              AddActions(
                  onAddItem,
                  onScanBarcode,
                  actionsEnabled,
                  Modifier.padding(vertical = Dimens.spacingXs))
            }
            itemActions()
            totals?.let {
              ReceiptCostSummary(
                  it, Modifier.padding(top = Dimens.spacingL, bottom = Dimens.spacingS))
            }
            statusContent()
          }
        }
        Spacer(Modifier.height(Dimens.spacingM))
        if (totals == null) {
          state.totalCents?.let { PurchaseTotal(it, Modifier.padding(bottom = Dimens.spacingXs)) }
        }
        if (showMissingPrices) {
          MissingPricesBanner(Modifier.padding(bottom = Dimens.spacingXs))
        }
        savedReceipt.confirmationError?.let {
          AppBanner(
              it,
              AppBannerTone.ERROR,
              StagingTestTags.CONFIRMATION_ERROR,
              Modifier.padding(bottom = Dimens.spacingXs))
        }
        if (!savedPurchase)
            AppPrimaryButton(
                text =
                    stringResource(
                        if (state.purchase != null) R.string.purchase_save_inventory_only
                        else R.string.staging_confirm),
                onClick = { if (state.hasMissingPrices) showMissingPrices = true else onConfirm() },
                enabled = state.items.isNotEmpty() && state.draft == null && actionsEnabled,
                modifier = Modifier.testTag(StagingTestTags.CONFIRM),
            )
      }
}

/**
 * The receipt review step: one page that scrolls as a whole (header, progress, [previewContent],
 * the missing-price warning, the item card, the add actions and the subtotals), with Continue
 * pinned under it and any confirmation error pinned just above Continue. Continue stays disabled
 * while a shared item has no price. A row swiped to the right is deleted through [deletion], with
 * an "Item deleted" snackbar above Continue whose Undo puts it back.
 */
@Composable
private fun CompactReview(
    state: StagingUiState,
    onItemClick: (String) -> Unit,
    deletion: ReviewDeletion,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    actionsEnabled: Boolean,
    statusContent: @Composable () -> Unit,
    onAddItem: (() -> Unit)?,
    continueToSharing: Boolean,
    previewContent: @Composable () -> Unit,
    itemActions: @Composable () -> Unit,
    savedReceipt: SavedReceiptState,
    onCostSharingChange: ((String, Boolean) -> Unit)?,
    onScanBarcode: (() -> Unit)?,
) {
  val savedPurchase = savedReceipt.savedPurchase
  val totals = state.receiptTotals?.takeIf { state.items.isNotEmpty() }
  val snackbar = remember { SnackbarHostState() }
  val delete = rememberDeleteWithUndo(snackbar, deletion.onDelete, deletion.onRestore)
  Column(
      Modifier.fillMaxSize()
          .background(MaterialTheme.colorScheme.surfaceContainerLow)
          .padding(
              horizontal = Dimens.screenHorizontalPadding,
              vertical = Dimens.screenVerticalPadding,
          )) {
        Column(
            Modifier.weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag(StagingTestTags.CONTENT),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
              ReceiptHeader(
                  title = stringResource(R.string.staging_title),
                  onBack = onBack,
                  backTag = StagingTestTags.BACK,
                  actions = { ReceiptDeleteActions(savedReceipt.onDeleteReceipt) },
              )
              ReceiptProgress(if (savedPurchase) 3 else 1)
              previewContent()
              Text(
                  stringResource(R.string.staging_description),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant)
              if (state.hasMissingPrices) MissingPricesBanner()
              if (state.items.isEmpty()) EmptyItems()
              else
                  AppCard(Modifier.testTag(StagingTestTags.LIST)) {
                    state.items.forEachIndexed { index, item ->
                      if (index > 0)
                          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                      // Keyed, so a deleted row's swipe never carries over to the next one.
                      key(item.id) {
                        SwipeToDeleteRow(
                            item.name, actionsEnabled, onDelete = { delete(item, index) }) {
                              CompactItemRow(
                                  item,
                                  onClick = { onItemClick(item.id) },
                                  enabled = actionsEnabled,
                                  onCostSharingChange =
                                      onCostSharingChange?.let { change ->
                                        { included -> change(item.id, included) }
                                      })
                            }
                      }
                    }
                  }
              if (onAddItem != null && !savedPurchase) {
                AddActions(onAddItem, onScanBarcode, actionsEnabled)
              }
              itemActions()
              statusContent()
              if (totals != null) ReceiptCostSummary(totals)
              else state.totalCents?.let { PurchaseTotal(it) }
            }
        SnackbarHost(snackbar, Modifier.testTag(StagingTestTags.DELETED_SNACKBAR))
        // Outside the scrolling page, so a refusal is seen right after tapping the button.
        if (!continueToSharing) {
          savedReceipt.confirmationError?.let {
            AppBanner(
                it,
                AppBannerTone.ERROR,
                StagingTestTags.CONFIRMATION_ERROR,
                Modifier.padding(top = Dimens.spacingM))
          }
        }
        if (!savedPurchase || continueToSharing) {
          Spacer(Modifier.height(Dimens.spacingM))
          AppPrimaryButton(
              text =
                  stringResource(
                      if (continueToSharing) R.string.receipt_continue
                      else if (state.purchase != null) R.string.purchase_save_inventory_only
                      else R.string.staging_confirm),
              onClick = onConfirm,
              enabled = savedPurchase || (state.canConfirm && actionsEnabled),
              modifier = Modifier.testTag(StagingTestTags.CONFIRM),
          )
        }
      }
}

/**
 * How the review step deletes a row: [onDelete] with its ID, then [onRestore] with the item and its
 * former index if the user taps Undo. Without [onRestore], deletions cannot be undone.
 */
private class ReviewDeletion(
    val onDelete: (String) -> Unit,
    val onRestore: ((StagedItem, Int) -> Unit)?,
)

private object StagingLayout {
  /** Height of a line of the subtotals card, from the mockup. */
  val CostRowHeight = 31.dp

  /**
   * Tallest the save feedback pinned above "Confirm purchase" may grow, so the member list keeps
   * some room on a small screen; longer feedback scrolls inside it.
   */
  val StatusMaxHeight = 160.dp
}

@Composable
private fun MissingPricesBanner(modifier: Modifier = Modifier) {
  AppBanner(
      stringResource(R.string.staging_missing_prices),
      AppBannerTone.WARNING,
      StagingTestTags.MISSING_PRICES,
      modifier)
}

@Composable
private fun EmptyItems() {
  Box(
      Modifier.fillMaxWidth().padding(vertical = Dimens.spacingM),
      contentAlignment = Alignment.Center,
  ) {
    Text(
        text = stringResource(R.string.staging_empty),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(StagingTestTags.EMPTY),
    )
  }
}

/** "Add item" and, when [onScanBarcode] is set, "Scan barcode" next to it. */
@Composable
private fun AddActions(
    onAddItem: () -> Unit,
    onScanBarcode: (() -> Unit)?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
    AppSecondaryButton(
        text = stringResource(R.string.staging_add_item),
        onClick = onAddItem,
        enabled = enabled,
        modifier = Modifier.weight(1f).testTag(StagingTestTags.ADD))
    onScanBarcode?.let {
      AppSecondaryButton(
          text = stringResource(R.string.receipt_scan_barcode),
          onClick = it,
          enabled = enabled,
          modifier = Modifier.weight(1f).testTag(StagedItemEditTestTags.SCAN_BARCODE))
    }
  }
}

@Composable
private fun PurchaseTotal(totalCents: Long, modifier: Modifier = Modifier) {
  Text(
      stringResource(R.string.purchase_total, Prices.format(totalCents)),
      modifier.testTag(StagingTestTags.TOTAL),
      fontWeight = FontWeight.Bold)
}

/**
 * The shared and personal subtotals, then the bold receipt total under a divider and, when
 * [yourCost] is given, the user's own cost in the primary color. A cost that cannot be computed yet
 * (a shared item without a price) reads "Unavailable".
 */
@Composable
internal fun ReceiptCostSummary(
    totals: ReceiptTotals,
    modifier: Modifier = Modifier,
    yourCost: Long? = null,
) {
  AppCard(modifier) {
    Column(Modifier.padding(vertical = Dimens.spacingXs)) {
      CostRow(R.string.receipt_shared_subtotal, totals.shared, StagingTestTags.TOTAL)
      CostRow(
          R.string.receipt_personal_subtotal, totals.personal, StagingTestTags.PERSONAL_SUBTOTAL)
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      CostRow(R.string.receipt_total, totals.full, StagingTestTags.RECEIPT_TOTAL, emphasized = true)
      yourCost?.let {
        CostRow(
            R.string.receipt_your_cost,
            it,
            StagingTestTags.YOUR_COST,
            amountColor = MaterialTheme.colorScheme.primary)
      }
    }
  }
}

/** One line of [ReceiptCostSummary]: [label] on the left and the cost on the right. */
@Composable
private fun CostRow(
    label: Int,
    cents: Long?,
    tag: String,
    emphasized: Boolean = false,
    amountColor: Color = MaterialTheme.colorScheme.onSurface,
) {
  val colors = MaterialTheme.colorScheme
  Row(
      Modifier.fillMaxWidth().heightIn(min = StagingLayout.CostRowHeight).testTag(tag).semantics(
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
            color = amountColor,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold)
      }
}

@Composable
private fun ConfirmPurchaseButton(enabled: Boolean, onClick: () -> Unit, label: String) {
  AppPrimaryButton(
      text = label,
      onClick = onClick,
      enabled = enabled,
      modifier = Modifier.testTag(StagingTestTags.CONFIRM_PURCHASE))
}

@Composable
private fun ReceiptDeleteActions(onDeleteReceipt: (() -> Unit)?) {
  if (onDeleteReceipt == null) return
  var menuOpen by rememberSaveable { mutableStateOf(false) }
  var confirmOpen by rememberSaveable { mutableStateOf(false) }
  Box {
    IconButton(
        onClick = { menuOpen = true }, modifier = Modifier.testTag(StagingTestTags.RECEIPT_MORE)) {
          Icon(
              Icons.Outlined.MoreVert,
              contentDescription = stringResource(R.string.receipt_more_actions))
        }
    DropdownMenu(
        expanded = menuOpen,
        onDismissRequest = { menuOpen = false },
        modifier = Modifier.testTag(StagingTestTags.RECEIPT_MENU)) {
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
              modifier = Modifier.testTag(StagingTestTags.RECEIPT_DELETE))
        }
  }
  if (confirmOpen)
      ReceiptDeleteDialog(
          onConfirm = {
            confirmOpen = false
            onDeleteReceipt()
          },
          onDismiss = { confirmOpen = false })
}

/**
 * Asks the receipt owner to confirm the deletion of a receipt, with a red Delete button.
 *
 * @param onConfirm Called when the user confirms; the caller closes the dialog.
 * @param onDismiss Called on Cancel or when the dialog is dismissed.
 */
@Composable
internal fun ReceiptDeleteDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
      modifier = Modifier.testTag(StagingTestTags.RECEIPT_DELETE_DIALOG),
      onDismissRequest = onDismiss,
      title = { Text(stringResource(R.string.receipt_delete_receipt)) },
      text = { Text(stringResource(R.string.receipt_delete_confirmation)) },
      confirmButton = {
        Button(
            onClick = onConfirm,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError)) {
              Text(stringResource(R.string.receipt_delete_confirm))
            }
      },
      dismissButton = {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.receipt_cancel)) }
      })
}

// Section keys are integers, distinct from the String identifiers of reviewed rows.
private const val DESCRIPTION_KEY = 0
private const val EMPTY_KEY = 1
private const val STATUS_KEY = 2

/** A staged item: tap to edit it, swipe it to the left or tap its delete button to remove it. */
@OptIn(ExperimentalMaterial3Api::class) // SwipeToDismissBox is still experimental in Material 3.
@Composable
private fun StagedItemRow(
    item: StagedItem,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    enabled: Boolean,
    onCostSharingChange: ((Boolean) -> Unit)? = null,
) {
  val currentOnDelete by rememberUpdatedState(onDelete)
  val currentEnabled by rememberUpdatedState(enabled)
  val dismissState =
      rememberSwipeToDismissBoxState(
          confirmValueChange = { value ->
            val dismissed = currentEnabled && value == SwipeToDismissBoxValue.EndToStart
            if (dismissed) currentOnDelete()
            dismissed
          })
  SwipeToDismissBox(
      state = dismissState,
      enableDismissFromStartToEnd = false,
      enableDismissFromEndToStart = enabled,
      backgroundContent = { DeleteBackground() },
  ) {
    StagedItemCard(item, onClick, onDelete, enabled, onCostSharingChange)
  }
}

/** Shown behind a row while it is swiped away. */
@Composable
private fun DeleteBackground() {
  Box(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.errorContainer, CardDefaults.shape)
              .padding(horizontal = Dimens.cardPadding),
      contentAlignment = Alignment.CenterEnd,
  ) {
    Icon(
        imageVector = Icons.Outlined.Delete,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onErrorContainer,
    )
  }
}

@Composable
private fun StagedItemCard(
    item: StagedItem,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    enabled: Boolean,
    onCostSharingChange: ((Boolean) -> Unit)?,
) {
  Card(
      // Keep the card content fully opaque when editing is unavailable. Material's disabled
      // Card applies disabled alpha to every child, which makes receipt names and prices
      // unreadable.
      onClick = { if (enabled) onClick() },
      modifier = Modifier.fillMaxWidth().testTag(StagingTestTags.item(item.id)),
      shape = MaterialTheme.shapes.large,
      border = BorderStroke(Dimens.borderWidth, MaterialTheme.colorScheme.outlineVariant),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
  ) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(Dimens.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = ITEM_NAME_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(R.string.staging_quantity, item.quantity),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StagedCategoryLabel(item)
      }
      Spacer(Modifier.width(Dimens.spacingS))
      Text(
          text =
              item.priceCents?.let { stringResource(R.string.staging_price, Prices.format(it)) }
                  ?: stringResource(R.string.staging_no_price),
          style = MaterialTheme.typography.bodyLarge,
          color =
              if (item.priceCents == null) MaterialTheme.colorScheme.onSurfaceVariant
              else MaterialTheme.colorScheme.onSurface,
      )
      IconButton(
          // The action remains a no-op when editing is unavailable, while the icon stays visible.
          onClick = { if (enabled) onDelete() },
          modifier = Modifier.testTag(StagingTestTags.delete(item.id)),
      ) {
        Icon(
            imageVector = Icons.Outlined.Delete,
            contentDescription = stringResource(R.string.staging_delete_item, item.name),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    if (onCostSharingChange != null) {
      CostSharingToggle(
          item.includedInExpense,
          onCostSharingChange,
          enabled,
          Modifier.padding(horizontal = Dimens.cardPadding)
              .testTag(StagingTestTags.costSharing(item.id)),
          item.name)
    }
  }
}

/**
 * A row of the compact review: the name with "Qty n · price" (or a red "No price" tag) under it,
 * and, when costs are shared, the Shared / Personal switch on the right. Tapping the row opens the
 * "Edit item" dialog, which also deletes it; swiping it to the right deletes it too.
 */
@Composable
private fun CompactItemRow(
    item: StagedItem,
    onClick: () -> Unit,
    enabled: Boolean,
    onCostSharingChange: ((Boolean) -> Unit)?,
) {
  val colors = MaterialTheme.colorScheme
  Row(
      Modifier.fillMaxWidth()
          .clickable(enabled = enabled, onClick = onClick)
          .testTag(StagingTestTags.item(item.id))
          .padding(vertical = Dimens.spacingS),
      horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
      verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXxs)) {
          Text(
              item.name,
              maxLines = COMPACT_ITEM_NAME_MAX_LINES,
              overflow = TextOverflow.Ellipsis,
              color = colors.onSurface,
              style = MaterialTheme.typography.bodyLarge,
              fontWeight = FontWeight.SemiBold)
          val quantity = stringResource(R.string.staging_quantity, item.quantity)
          val price = item.priceCents
          if (price == null)
              Row(
                  horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                  verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        quantity,
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                    AppTag(
                        stringResource(R.string.staging_no_price),
                        colors = ShareMateTheme.statusColors.error)
                  }
          else
              Text(
                  stringResource(
                      R.string.receipt_row_subtitle,
                      quantity,
                      stringResource(R.string.staging_price, Prices.format(price))),
                  color = colors.onSurfaceVariant,
                  style = MaterialTheme.typography.bodySmall)
          StagedCategoryLabel(item)
        }
        if (onCostSharingChange != null) {
          CostSharingToggle(
              item.includedInExpense,
              onCostSharingChange,
              enabled,
              Modifier.testTag(StagingTestTags.costSharing(item.id)),
              item.name)
        }
      }
}

@Composable
private fun StagedCategoryLabel(item: StagedItem) {
  item.category?.let {
    Text(
        stringResource(it.labelRes()),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
  }
}
