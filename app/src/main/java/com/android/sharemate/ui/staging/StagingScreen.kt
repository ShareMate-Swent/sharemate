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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import com.android.sharemate.ui.receipts.ReceiptHeader
import com.android.sharemate.ui.receipts.ReceiptProgress
import com.android.sharemate.ui.theme.Dimens

private const val ITEM_NAME_MAX_LINES = 1
private const val COMPACT_ITEM_NAME_MAX_LINES = 2

object StagingTestTags {
  const val CONTENT = "staging_content"
  const val BACK = "staging_back"
  const val LIST = "staging_list"
  const val EMPTY = "staging_empty"
  const val CONFIRM = "staging_confirm"
  const val ADD = "staging_add"
  /** Single block that groups every way to add a product: by hand and, if offered, by barcode. */
  const val ADD_ACTIONS = "staging_add_actions"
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
    addActions: (@Composable () -> Unit)? = null,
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
        addActions = addActions,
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
        )
      }
}

/**
 * Stateless content of [StagingScreen], so it can be tested and previewed with any state.
 *
 * [addActions] holds extra ways to add a product (such as scanning another barcode). They are shown
 * in the same block as the "Add item" button, followed by [itemActions].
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
    addActions: (@Composable () -> Unit)? = null,
) {
  val savedPurchase = savedReceipt.savedPurchase
  val addItem = onAddItem?.takeIf { !savedPurchase }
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
        var headerHeight by remember { mutableStateOf(0) }
        var footerHeight by remember { mutableStateOf(0) }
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
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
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
                        items(state.items, key = { it.id }) { item ->
                          StagedItemRow(
                              item,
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
                            AddActions(addItem, actionsEnabled, addActions)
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
                  AddActions(addItem, actionsEnabled, addActions)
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
                  Text(
                      stringResource(R.string.staging_missing_prices),
                      color = MaterialTheme.colorScheme.error,
                      modifier = Modifier.testTag(StagingTestTags.MISSING_PRICES),
                  )
                }
                if (!continueToSharing && confirmationError != null) {
                  Text(confirmationError, color = MaterialTheme.colorScheme.error)
                }
                if (!savedPurchase || continueToSharing)
                    Button(
                        shape = MaterialTheme.shapes.medium,
                        onClick = {
                          if (state.hasMissingPrices) showMissingPrices = true else onConfirm()
                        },
                        enabled =
                            (state.items.isNotEmpty() && state.draft == null && actionsEnabled) ||
                                savedPurchase,
                        modifier = Modifier.fillMaxWidth().testTag(StagingTestTags.CONFIRM),
                    ) {
                      Text(
                          stringResource(
                              if (continueToSharing) R.string.receipt_continue
                              else if (state.purchase != null) R.string.purchase_save_inventory_only
                              else R.string.staging_confirm))
                    }
              }
            }
      }
}

private object StagingLayout {
  /** Keeps at least one editable row reachable when the rest of the page needs to scroll. */
  val MinimumListHeight = 120.dp
}

/**
 * Groups the "Add item" button with the [extraActions] that also add a product, so all of them are
 * found in one place. Shows nothing when there is no way to add a product.
 */
@Composable
private fun AddActions(
    onAddItem: (() -> Unit)?,
    enabled: Boolean,
    extraActions: (@Composable () -> Unit)?,
) {
  if (onAddItem == null && extraActions == null) return
  Column(
      Modifier.fillMaxWidth().testTag(StagingTestTags.ADD_ACTIONS),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
  ) {
    onAddItem?.let { AddItemButton(it, enabled) }
    extraActions?.invoke()
  }
}

@Composable
private fun AddItemButton(onClick: () -> Unit, enabled: Boolean) {
  TextButton(
      onClick = onClick,
      enabled = enabled,
      modifier = Modifier.fillMaxWidth().testTag(StagingTestTags.ADD)) {
        Icon(Icons.Default.Add, contentDescription = null)
        Spacer(Modifier.width(Dimens.spacingXs))
        Text(stringResource(R.string.staging_add_item))
      }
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
  Column(modifier, verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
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

@Composable
private fun ConfirmPurchaseButton(enabled: Boolean, onClick: () -> Unit, label: String) {
  Button(
      onClick = onClick,
      enabled = enabled,
      shape = MaterialTheme.shapes.medium,
      modifier = Modifier.fillMaxWidth().testTag(StagingTestTags.CONFIRM_PURCHASE)) {
        Text(label)
      }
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

/** A staged item: tap to edit it, swipe it to the left or tap its delete button to remove it. */
@OptIn(ExperimentalMaterial3Api::class) // SwipeToDismissBox is still experimental in Material 3.
@Composable
private fun StagedItemRow(
    item: StagedItem,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    enabled: Boolean,
    compact: Boolean = false,
    onCostSharingChange: ((Boolean) -> Unit)? = null,
) {
  if (compact) {
    Column(Modifier.fillMaxWidth()) {
      Row(
          Modifier.fillMaxWidth()
              .clickable(enabled = enabled, onClick = onClick)
              .testTag(StagingTestTags.item(item.id))
              .padding(vertical = Dimens.spacingM),
          verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.name,
                Modifier.weight(1f),
                maxLines = COMPACT_ITEM_NAME_MAX_LINES,
                style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.staging_quantity, item.quantity),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Dimens.spacingXs))
            Text(
                item.priceCents?.let { stringResource(R.string.staging_price, Prices.format(it)) }
                    ?: stringResource(R.string.staging_no_price),
                fontWeight = FontWeight.Bold)
            IconButton(
                onClick = onDelete,
                enabled = enabled,
                modifier = Modifier.testTag(StagingTestTags.delete(item.id))) {
                  Icon(
                      Icons.Outlined.Delete,
                      stringResource(R.string.staging_delete_item, item.name),
                      tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
          }
      if (onCostSharingChange != null) {
        CostSharingToggle(
            item.includedInExpense,
            onCostSharingChange,
            enabled,
            Modifier.testTag(StagingTestTags.costSharing(item.id)),
            item.name)
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
