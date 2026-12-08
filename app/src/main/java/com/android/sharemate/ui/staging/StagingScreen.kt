// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.sharemate.R
import com.android.sharemate.model.staging.Prices
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppCardSlice
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.components.AppSecondaryButton
import com.android.sharemate.ui.components.AppTag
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

  fun costSharing(id: String) = "staging_share_cost_$id"

  fun payer(id: String) = "staging_payer_$id"

  fun participant(id: String) = "staging_participant_$id"

  fun share(id: String) = "staging_share_$id"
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
 * When [onScanBarcode] is set, the "Add item" form offers to scan a product barcode instead. The
 * form is closed before [onScanBarcode] runs, so the scanned product can be appended.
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
    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(Dimens.screenHorizontalPadding)) {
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
                actionsEnabled)
          }
          if (!savedPurchase)
              ConfirmPurchaseButton(
                  canConfirmPurchase,
                  confirmPurchase,
                  stringResource(R.string.receipt_save_purchase))
          statusContent()
        }
  } else {
    StagingContent(
        state = state,
        onItemClick = { if (actionsEnabled) viewModel.startEditing(it) },
        onDeleteItem = { if (actionsEnabled) viewModel.deleteItem(it) },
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
            onSave = viewModel::saveDraft,
            onCancel = viewModel::cancelEditing,
            onCostSharingChange =
                viewModel::updateDraftCostSharing.takeIf { state.purchase != null },
            onScanBarcode =
                onScanBarcode
                    ?.takeIf { draft.itemId == null }
                    ?.let { scan ->
                      {
                        // A scanned product is only appended once no draft is open.
                        viewModel.cancelEditing()
                        scan()
                      }
                    },
        )
      }
}

/** Stateless content of [StagingScreen], so it can be tested and previewed with any state. */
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
) {
  val savedPurchase = savedReceipt.savedPurchase
  val confirmationError = savedReceipt.confirmationError
  val totals = state.receiptTotals?.takeIf { state.items.isNotEmpty() }
  var showMissingPrices by remember { mutableStateOf(false) }
  if (!state.hasMissingPrices) showMissingPrices = false
  BoxWithConstraints(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.surfaceContainerLow)
              .padding(
                  horizontal = Dimens.screenHorizontalPadding,
                  vertical = Dimens.screenVerticalPadding,
              )) {
        val density = LocalDensity.current
        var headerHeight by remember { mutableIntStateOf(0) }
        var footerHeight by remember { mutableIntStateOf(0) }
        val listHeight =
            (maxHeight - with(density) { (headerHeight + footerHeight).toDp() }).coerceAtLeast(
                StagingLayout.MinimumListHeight)
        // Keep the preview and controls fixed when they fit. If they do not, the page can scroll
        // around a usable item viewport instead of measuring the item list at zero height.
        Column(
            if (compactReview)
                Modifier.verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .testTag(StagingTestTags.CONTENT)
            else Modifier.fillMaxSize()) {
              Column(Modifier.onSizeChanged { headerHeight = it.height }) {
                ReceiptHeader(
                    title = stringResource(R.string.staging_title),
                    onBack = onBack,
                    backTag = StagingTestTags.BACK,
                    actions = { ReceiptDeleteActions(savedReceipt.onDeleteReceipt) },
                )
                if (compactReview) {
                  ReceiptProgress(if (savedPurchase) 3 else 1)
                  previewContent()
                  Spacer(Modifier.height(Dimens.spacingS))
                }
              }
              Box(
                  (if (compactReview) Modifier.height(listHeight) else Modifier.weight(1f))
                      .fillMaxWidth()) {
                    LazyColumn(
                        modifier =
                            Modifier.fillMaxSize()
                                .then(
                                    if (state.items.isEmpty()) Modifier
                                    else Modifier.testTag(StagingTestTags.LIST)),
                        // Compact rows are slices of one card, so they sit edge to edge.
                        verticalArrangement =
                            Arrangement.spacedBy(if (compactReview) 0.dp else Dimens.spacingXs),
                    ) {
                      if (!compactReview)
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
                        item(key = EMPTY_KEY) {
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
                      } else {
                        itemsIndexed(state.items, key = { _, item -> item.id }) { index, item ->
                          StagedItemRow(
                              item,
                              first = index == 0,
                              last = index == state.items.lastIndex,
                              onClick = { onItemClick(item.id) },
                              onDelete = { onDeleteItem(item.id) },
                              enabled = actionsEnabled,
                              compact = compactReview,
                              onCostSharingChange =
                                  onCostSharingChange?.let { change ->
                                    { included -> change(item.id, included) }
                                  },
                          )
                        }
                      }
                      if (!compactReview)
                          item(key = STATUS_KEY) {
                            if (onAddItem != null && !savedPurchase) {
                              AddItemButton(onAddItem, actionsEnabled)
                            }
                            itemActions()
                            totals?.let {
                              ReceiptCostSummary(
                                  it,
                                  Modifier.padding(top = Dimens.spacingL, bottom = Dimens.spacingS))
                            }
                            statusContent()
                          }
                    }
                  }
              Column(Modifier.onSizeChanged { footerHeight = it.height }) {
                if (compactReview) {
                  if (onAddItem != null && !savedPurchase) {
                    AddItemButton(onAddItem, actionsEnabled)
                  }
                  itemActions()
                  statusContent()
                }
                Spacer(Modifier.height(if (compactReview) Dimens.spacingL else Dimens.spacingM))
                if (compactReview && totals != null) {
                  ReceiptCostSummary(totals, Modifier.padding(bottom = Dimens.spacingXs))
                } else if (totals == null) {
                  state.totalCents?.let {
                    PurchaseTotal(it, Modifier.padding(bottom = Dimens.spacingXs))
                  }
                }
                if (showMissingPrices) {
                  AppBanner(
                      stringResource(R.string.staging_missing_prices),
                      AppBannerTone.WARNING,
                      StagingTestTags.MISSING_PRICES,
                      Modifier.padding(bottom = Dimens.spacingXs))
                }
                if (!continueToSharing && confirmationError != null) {
                  AppBanner(
                      confirmationError,
                      AppBannerTone.ERROR,
                      StagingTestTags.CONFIRMATION_ERROR,
                      Modifier.padding(bottom = Dimens.spacingXs))
                }
                if (!savedPurchase || continueToSharing)
                    AppPrimaryButton(
                        text =
                            stringResource(
                                if (continueToSharing) R.string.receipt_continue
                                else if (state.purchase != null)
                                    R.string.purchase_save_inventory_only
                                else R.string.staging_confirm),
                        onClick = {
                          if (state.hasMissingPrices) showMissingPrices = true else onConfirm()
                        },
                        enabled =
                            (state.items.isNotEmpty() && state.draft == null && actionsEnabled) ||
                                savedPurchase,
                        modifier = Modifier.testTag(StagingTestTags.CONFIRM),
                    )
              }
            }
      }
}

private object StagingLayout {
  /** Keeps at least one editable row reachable when the rest of the page needs to scroll. */
  val MinimumListHeight = 120.dp
}

@Composable
private fun AddItemButton(onClick: () -> Unit, enabled: Boolean) {
  AppSecondaryButton(
      text = stringResource(R.string.staging_add_item),
      onClick = onClick,
      enabled = enabled,
      modifier = Modifier.padding(vertical = Dimens.spacingXs).testTag(StagingTestTags.ADD))
}

@Composable
private fun PurchaseTotal(totalCents: Long, modifier: Modifier = Modifier) {
  Text(
      stringResource(R.string.purchase_total, Prices.format(totalCents)),
      modifier.testTag(StagingTestTags.TOTAL),
      fontWeight = FontWeight.Bold)
}

@Composable
private fun ReceiptCostSummary(totals: ReceiptTotals, modifier: Modifier = Modifier) {
  AppCard(modifier) {
    Column(
        Modifier.padding(vertical = Dimens.spacingXs),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
          Text(
              stringResource(R.string.purchase_total, receiptCost(totals.full)),
              Modifier.testTag(StagingTestTags.RECEIPT_TOTAL))
          Text(
              stringResource(R.string.purchase_personal_subtotal, receiptCost(totals.personal)),
              Modifier.testTag(StagingTestTags.PERSONAL_SUBTOTAL))
          Text(
              stringResource(R.string.purchase_shared_subtotal, receiptCost(totals.shared)),
              Modifier.testTag(StagingTestTags.TOTAL),
              fontWeight = FontWeight.Bold)
        }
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
      AlertDialog(
          modifier = Modifier.testTag(StagingTestTags.RECEIPT_DELETE_DIALOG),
          onDismissRequest = { confirmOpen = false },
          text = { Text(stringResource(R.string.receipt_delete_confirmation)) },
          confirmButton = {
            TextButton(
                onClick = {
                  confirmOpen = false
                  onDeleteReceipt()
                }) {
                  Text(
                      stringResource(R.string.receipt_delete_confirm),
                      color = MaterialTheme.colorScheme.error)
                }
          },
          dismissButton = {
            TextButton(onClick = { confirmOpen = false }) {
              Text(stringResource(R.string.receipt_cancel))
            }
          })
}

// Section keys are integers, distinct from the String identifiers of reviewed rows.
private const val DESCRIPTION_KEY = 0
private const val EMPTY_KEY = 1
private const val STATUS_KEY = 2

/**
 * A staged item: tap to edit it, swipe it to the left or tap its delete button to remove it. In a
 * [compact] review it is a slice of one card, from [first] to [last].
 */
@OptIn(ExperimentalMaterial3Api::class) // SwipeToDismissBox is still experimental in Material 3.
@Composable
private fun StagedItemRow(
    item: StagedItem,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    enabled: Boolean,
    first: Boolean = true,
    last: Boolean = true,
    compact: Boolean = false,
    onCostSharingChange: ((Boolean) -> Unit)? = null,
) {
  if (compact) {
    AppCardSlice(first, last) {
      CompactItemRow(item, onClick, onDelete, enabled, onCostSharingChange)
    }
    return
  }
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
 * A row of the compact review: the name, the quantity and price (or a red "No price" tag), the
 * delete button and, when costs are shared, the Shared / Personal switch under them.
 */
@Composable
private fun ColumnScope.CompactItemRow(
    item: StagedItem,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    enabled: Boolean,
    onCostSharingChange: ((Boolean) -> Unit)?,
) {
  val colors = MaterialTheme.colorScheme
  Row(
      Modifier.fillMaxWidth()
          .clickable(enabled = enabled, onClick = onClick)
          .testTag(StagingTestTags.item(item.id))
          .padding(vertical = Dimens.spacingS),
      verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXxs)) {
          Text(
              item.name,
              maxLines = COMPACT_ITEM_NAME_MAX_LINES,
              overflow = TextOverflow.Ellipsis,
              color = colors.onSurface,
              style = MaterialTheme.typography.bodyLarge,
              fontWeight = FontWeight.SemiBold)
          Row(
              horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
              verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.staging_quantity, item.quantity),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
                val price = item.priceCents
                if (price == null)
                    AppTag(
                        stringResource(R.string.staging_no_price),
                        colors = ShareMateTheme.statusColors.expired)
                else
                    Text(
                        stringResource(R.string.staging_price, Prices.format(price)),
                        color = colors.onSurface,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold)
              }
        }
        IconButton(
            onClick = onDelete,
            enabled = enabled,
            modifier = Modifier.testTag(StagingTestTags.delete(item.id))) {
              Icon(
                  Icons.Outlined.Delete,
                  stringResource(R.string.staging_delete_item, item.name),
                  tint = colors.onSurfaceVariant)
            }
      }
  if (onCostSharingChange != null) {
    CostSharingToggle(
        item.includedInExpense,
        onCostSharingChange,
        enabled,
        Modifier.align(Alignment.End).testTag(StagingTestTags.costSharing(item.id)),
        item.name)
  }
}
