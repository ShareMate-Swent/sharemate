// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.*
import com.android.sharemate.R
import com.android.sharemate.model.receipt.ReceiptReader
import com.android.sharemate.ui.barcode.BarcodePhotoPicker
import com.android.sharemate.ui.finance.BalancesTestTags
import com.android.sharemate.ui.household.HouseholdTopBar
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.photo.DiscardPhotoOnDispose
import com.android.sharemate.ui.photo.PhotoPickerDialog
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.photo.findActivity
import com.android.sharemate.ui.staging.PurchasePreview
import com.android.sharemate.ui.staging.PurchaseReview
import com.android.sharemate.ui.staging.PurchaseReviewContent
import com.android.sharemate.ui.staging.StagingScreen
import com.android.sharemate.ui.staging.StagingTestTags
import com.android.sharemate.ui.staging.StagingViewModel
import com.android.sharemate.ui.theme.Dimens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Runs receipt scanning and review without an inventory save coordinator. */
@Composable
internal fun ReceiptScanFlow(
    photo: PhotoPickerViewModel,
    showBalances: Boolean = false,
    onOpenBalances: () -> Unit = {},
    reader: ReceiptReader
) {
  ReceiptScanFlow(photo, reader, null, showBalances = showBalances, onOpenBalances = onOpenBalances)
}

/**
 * Runs receipt scanning and review, with optional inventory saving and barcode capture.
 *
 * @param save When null, confirmation updates scan state without writing to inventory or the
 *   journal.
 * @param barcode Pass with [barcodePhoto] to enable barcode capture. This model reads barcodes and
 *   [barcodePhoto] manages the capture UI.
 * @param barcodePhoto The photo picker for barcode capture, supplied together with [barcode].
 */
@Composable
internal fun ReceiptScanFlow(
    photo: PhotoPickerViewModel,
    reader: ReceiptReader,
    save: InventorySaveViewModel?,
    sharedHousehold: Boolean = true,
    showBalances: Boolean = false,
    onOpenBalances: () -> Unit = {},
    purchaseReview: PurchaseReview? = null,
    barcode: PurchaseBarcodeViewModel? = null,
    barcodePhoto: PhotoPickerViewModel? = null,
) {
  val nav = rememberNavController()
  val scope = rememberCoroutineScope()
  var openBarcode by rememberSaveable { mutableStateOf(false) }
  val activity = LocalContext.current.findActivity()
  DiscardPhotoOnDispose(photo)
  DisposableEffect(barcode, barcodePhoto) {
    onDispose {
      if (activity?.isChangingConfigurations != true) {
        barcode?.cancelScan()
        barcodePhoto?.discard()
      }
    }
  }
  val scan: ReceiptScanViewModel =
      viewModel(
          factory =
              viewModelFactory {
                initializer { ReceiptScanViewModel(reader, createSavedStateHandle()) }
              })

  val reviewed by scan.reviewed.collectAsStateWithLifecycle()
  val pending by scan.needsReview.collectAsStateWithLifecycle()
  val deferred = save?.deferred?.collectAsStateWithLifecycle()?.value.orEmpty()
  val saveState = save?.state?.collectAsStateWithLifecycle()?.value
  LaunchedEffect(saveState?.submission?.id) {
    saveState?.submission?.let { scan.confirm(it.items) }
    if (saveState?.phase == InventorySavePhase.READY && saveState.submission == null) {
      nav.popBackStack(RECEIPTS_ROUTE, false)
    }
  }
  LaunchedEffect(pending) {
    if (pending) {
      nav.navigate(REVIEW_ROUTE) { launchSingleTop = true }
      scan.reviewOpened()
    }
  }
  NavHost(nav, startDestination = RECEIPTS_ROUTE) {
    composable(RECEIPTS_ROUTE) {
      Column(
          modifier = Modifier.verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            Text(
                stringResource(R.string.receipts_title),
                modifier = Modifier.testTag(NavigationTestTags.PAGE_CONTENT),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary)
            Button(
                enabled = saveState?.canStartScan != false,
                onClick = {
                  photo.reset()
                  photo.open()
                }) {
                  Text(stringResource(R.string.scan_receipt))
                }
            if (barcode != null && barcodePhoto != null) {
              Button(
                  enabled = sharedHousehold && saveState?.canStartScan != false,
                  modifier = Modifier.testTag(PurchaseBarcodeTestTags.START),
                  onClick = {
                    scope.launch {
                      try {
                        val draft = saveState?.submission?.takeIf { it.draft }
                        if (save == null || draft != null || save.beginNewScan(emptyList())) {
                          scan.confirm(
                              draft?.items
                                  ?: if (save == null) scan.currentItems() else emptyList())
                          openBarcode = true
                          nav.navigate(REVIEW_ROUTE) { launchSingleTop = true }
                        }
                      } catch (cancelled: CancellationException) {
                        throw cancelled
                      } catch (_: Exception) {
                        // The coordinator exposes journal failure through its recovery feedback.
                      }
                    }
                  }) {
                    Text(stringResource(R.string.purchase_barcode_start))
                  }
            }
            deferred.forEach { retained ->
              Button(
                  onClick = { save?.recoverDeferred(retained.id) },
                  enabled = saveState?.canStartScan == true && saveState.submission?.draft != true,
                  modifier = Modifier.testTag(InventorySaveTestTags.RECOVER_DEFERRED)) {
                    Text(
                        stringResource(
                            R.string.purchase_recover_deferred,
                            retained.items.joinToString { it.name }))
                  }
            }
            if (reviewed && (save == null || saveState?.submission != null)) {
              if (save == null) Text(stringResource(R.string.receipt_reviewed))
              Button(onClick = { nav.navigate(REVIEW_ROUTE) }) {
                Text(stringResource(R.string.staging_title))
              }
            }
            if (showBalances) {
              Button(
                  onClick = onOpenBalances, modifier = Modifier.testTag(BalancesTestTags.ENTRY)) {
                    Text(stringResource(R.string.balances_title))
                  }
            }
            InventorySaveFeedback(
                saveState,
                sharedHousehold,
                onRetry = { save?.retry() },
                onSetAside = { save?.setAside() })
          }
      PhotoPickerDialog(
          photo,
          labels = receiptPhotoLabels,
          confirmationError =
              stringResource(
                  if (saveState?.phase == InventorySavePhase.RECOVERY_FAILED)
                      R.string.inventory_save_recovery_failed
                  else R.string.receipt_unreadable),
          onImageConfirmed = { selection ->
            scan.read(selection.uri) { items -> if (save != null) check(save.beginNewScan(items)) }
          })
    }
    composable(REVIEW_ROUTE) { entry ->
      var retainingEdits by rememberSaveable { mutableStateOf(false) }
      val recovering =
          saveState?.let {
            it.phase == InventorySavePhase.LOADING ||
                (it.phase == InventorySavePhase.RECOVERY_FAILED && it.submission == null)
          } == true
      if (recovering) {
        // SavedStateHandle may contain an older receipt than the durable journal. Do not create
        // the editable review ViewModel until its authoritative payload has been recovered.
        BackHandler(enabled = retainingEdits) {}
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          HouseholdTopBar(
              title = stringResource(R.string.staging_title),
              onBack = { if (!retainingEdits) nav.popBackStack() },
              backTestTag = StagingTestTags.BACK)
          InventorySaveFeedback(
              saveState,
              sharedHousehold,
              onRetry = { save?.retry() },
              onSetAside = { save?.setAside() })
        }
        return@composable
      }
      val staging: StagingViewModel =
          viewModel(
              viewModelStoreOwner = entry,
              key =
                  "$REVIEW_MODEL_KEY:${saveState?.submission?.id ?: UNSUBMITTED_REVIEW}:${saveState?.submission?.expense != null}",
              factory =
                  viewModelFactory {
                    initializer {
                      StagingViewModel(
                          saveState?.submission?.items ?: scan.currentItems(),
                          purchaseReview.takeIf { saveState?.submission?.expense == null },
                          createSavedStateHandle().takeIf { saveState?.canConfirm != false })
                    }
                  })
      LaunchedEffect(staging, purchaseReview?.members, purchaseReview?.membersAvailable) {
        purchaseReview?.let { staging.updatePurchaseMembers(it.members, it.membersAvailable) }
      }
      val stagingState by staging.state.collectAsStateWithLifecycle()
      val barcodePhotoState = barcodePhoto?.state?.collectAsStateWithLifecycle()?.value
      val barcodeError = barcode?.error?.collectAsStateWithLifecycle()?.value
      LaunchedEffect(staging, barcode, barcodePhoto) {
        if (openBarcode && barcode != null && barcodePhoto != null) {
          openBarcode = false
          barcode.startScan()
          barcodePhoto.reset()
          barcodePhoto.open()
        }
      }
      val editable =
          sharedHousehold &&
              saveState?.canConfirm != false &&
              (save == null || saveState?.submission != null)
      val leaveReview: () -> Unit = leave@{
        if (saveState?.phase == InventorySavePhase.SUBMITTING) return@leave
        barcode?.cancelScan()
        scope.launch {
          try {
            // Keep this entry's editable rows alive if writing the journal fails.
            retainingEdits = true
            if (!editable ||
                save == null ||
                saveState?.canStartScan != true ||
                save.beginNewScan(stagingState.items)) {
              scan.confirm(stagingState.items)
              nav.popBackStack()
            }
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            // Retain the editable rows until journal recovery succeeds.
          }
        }
      }
      BackHandler { leaveReview() }
      if (barcode != null && barcodePhoto != null) {
        BarcodePhotoPicker(
            barcodePhoto,
            confirmationError = stringResource(barcodeError.messageResource()),
            onImageConfirmed = { uri ->
              barcode.read(uri)?.let { item -> if (editable) staging.appendBarcode(item) }
            },
            onBarcodeDetected = { value ->
              barcode.appendLiveBarcode(value, editable, staging::appendBarcode)
            })
      }
      StagingScreen(
          staging,
          onConfirm = { confirmed ->
            if (save == null || save.confirm(confirmed)) {
              scan.confirm(confirmed)
              nav.popBackStack()
            }
          },
          onBack = leaveReview,
          actionsEnabled = editable && barcodePhotoState?.busy != true,
          separateSharingStep = true,
          onConfirmPurchase =
              purchaseReview?.let { review ->
                { purchase ->
                  if (review.membersAvailable &&
                      save?.confirmPurchase(purchase, review.members) == true) {
                    scan.confirm(purchase.items)
                    nav.popBackStack()
                  }
                }
              },
          statusContent = {
            if (barcode != null && barcodePhoto != null) {
              Text(stringResource(R.string.purchase_barcode_price_hint))
              Button(
                  enabled =
                      editable && stagingState.draft == null && barcodePhotoState?.busy != true,
                  modifier = Modifier.testTag(PurchaseBarcodeTestTags.ADD),
                  onClick = {
                    barcode.startScan()
                    barcodePhoto.reset()
                    barcodePhoto.open()
                  }) {
                    Text(stringResource(R.string.purchase_barcode_add))
                  }
              barcodeError?.let {
                Text(stringResource(it.messageResource()), color = MaterialTheme.colorScheme.error)
              }
            }
            saveState?.submission?.expense?.let { expense ->
              val names =
                  (expense.shares.keys + expense.paidBy).associateWith {
                    purchaseReview?.members?.get(it) ?: it
                  }
              PurchaseReviewContent(
                  PurchasePreview(expense.totalAmountCents, expense.shares),
                  PurchaseReview(names, expense.paidBy, expense.shares.keys),
                  {},
                  {},
                  enabled = false)
            }
            InventorySaveFeedback(
                saveState,
                sharedHousehold,
                onRetry = { save?.retry() },
                onSetAside = { save?.setAside() })
          })
    }
  }
}

private const val REVIEW_ROUTE = "review"
private const val REVIEW_MODEL_KEY = "receipt-review"
private const val UNSUBMITTED_REVIEW = "unsubmitted"
