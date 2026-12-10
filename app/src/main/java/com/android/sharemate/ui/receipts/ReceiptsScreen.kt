// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.catalog.CategorySuggester
import com.android.sharemate.model.catalog.FoodDefaults
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.finance.HouseholdFinanceRepository
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.profile.UserProfileRepository
import com.android.sharemate.model.receipt.AndroidReceiptPhotoStore
import com.android.sharemate.model.receipt.ReceiptCloudRepository
import com.android.sharemate.model.receipt.ReceiptPhotoReader
import com.android.sharemate.model.receipt.ReceiptReader
import com.android.sharemate.model.staging.AndroidInventorySubmissionStore
import com.android.sharemate.model.staging.ReceiptSubmissionStore
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.model.sync.isOnline
import com.android.sharemate.ui.barcode.BarcodePhotoPicker
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.household.HouseholdMembersViewModel
import com.android.sharemate.ui.photo.DiscardPhotoOnDispose
import com.android.sharemate.ui.photo.OnPhotoPickerCancelled
import com.android.sharemate.ui.photo.PhotoPage
import com.android.sharemate.ui.photo.PhotoPickerDialog
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.photo.photoPickerViewModel
import com.android.sharemate.ui.staging.PurchaseReview
import com.android.sharemate.ui.staging.SavedReceiptState
import com.android.sharemate.ui.staging.StagingScreen
import com.android.sharemate.ui.staging.StagingViewModel
import com.android.sharemate.ui.sync.LocalSyncStatus
import com.android.sharemate.ui.theme.Dimens
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Lets the user scan a receipt and review its items. Private households save items directly; shared
 * households additionally review the payer and participants.
 *
 * @param itemRepository Repository for submitting reviewed items and observing server confirmation.
 * @param userId ID of the signed-in user who owns the submission.
 * @param householdId ID of the current household.
 * @param expenseRepository Authenticated purchase correction and deletion boundary.
 * @param receiptCloudRepository Household receipt updates and explicit deletion markers.
 * @param sharedHousehold Whether receipts include the expense-sharing review.
 * @param profilePhotoBucket Storage bucket of uploaded profile photos, shown next to each member in
 *   the sharing step; null shows Google photos only.
 * @param scanReceiptRequested Whether the add button of the bottom bar asked for a receipt scan,
 *   which this screen then starts like its own scan button.
 * @param onScanReceiptRequestHandled Called once the requested scan is started.
 * @param onScanReceiptCancelled Called when the user leaves the requested scan's photo without
 *   confirming one, so the app can go back to where the user was. Returns whether the app leaves
 *   Receipts for that; if not, the screen shows again.
 * @param expenseRecordings Where expense recordings run so they outlive this screen; without it,
 *   leaving a receipt stops its recording until the sync worker replays it.
 * @param categorySuggester Offline category lookup used for receipt drafts.
 * @param foodDefaults Supplies offline expiry defaults for newly confirmed receipts.
 * @param onBack Leaves Receipts from the back arrow of its header; null hides the arrow.
 */
@Composable
fun ReceiptsScreen(
    itemRepository: ItemRepository,
    userId: String,
    householdId: String,
    sharedHousehold: Boolean,
    showBalances: Boolean = false,
    onOpenBalances: () -> Unit = {},
    expenseRepository: ExpenseSubmissionRepository,
    profileRepository: UserProfileRepository? = null,
    profilePhotoBucket: String? = null,
    barcodeScanner: BarcodeScanner? = null,
    productCatalogRepository: ProductCatalogRepository? = null,
    financeRepository: HouseholdFinanceRepository? = null,
    receiptCloudRepository: ReceiptCloudRepository,
    scanReceiptRequested: Boolean = false,
    onScanReceiptRequestHandled: () -> Unit = {},
    onScanReceiptCancelled: () -> Boolean = { false },
    expenseRecordings: ExpenseRecordings? = null,
    categorySuggester: CategorySuggester? = null,
    foodDefaults: FoodDefaults? = null,
    onBack: (() -> Unit)? = null,
) {
  val balanceModel: ReceiptBalanceViewModel? =
      if (showBalances && financeRepository != null) {
        viewModel(
            key = "receipt-balance_${userId}_$householdId",
            factory =
                viewModelFactory {
                  initializer { ReceiptBalanceViewModel(financeRepository, householdId, userId) }
                })
      } else null
  val balance = balanceModel?.balance?.collectAsStateWithLifecycle()?.value
  val context = LocalContext.current.applicationContext
  val reader = remember(context) { ReceiptPhotoReader(context) }
  val photo = photoPickerViewModel("receipt-photo_${userId}_$householdId")
  val barcode: PurchaseBarcodeViewModel? =
      if (barcodeScanner != null && productCatalogRepository != null) {
        viewModel(
            key = "receipt-barcode_${userId}_$householdId",
            factory =
                viewModelFactory {
                  initializer {
                    PurchaseBarcodeViewModel(
                        barcodeScanner, productCatalogRepository, createSavedStateHandle())
                  }
                })
      } else null
  val barcodePhoto =
      if (barcode != null) photoPickerViewModel("receipt-barcode-photo_${userId}_$householdId")
      else null
  val history: ReceiptHistoryViewModel =
      viewModel(
          key = "receipt-history_${userId}_$householdId",
          factory =
              viewModelFactory {
                initializer {
                  val store =
                      AndroidInventorySubmissionStore(context, scheduleSync = true)
                          .forViewer(userId)
                  ReceiptHistoryViewModel(
                      itemRepository,
                      store,
                      AndroidReceiptPhotoStore(context),
                      userId,
                      householdId,
                      expenses = expenseRepository,
                      synchronization =
                          ReceiptHistorySync(store, receiptCloudRepository, userId, householdId),
                      now = System::currentTimeMillis,
                      foodDefaults = foodDefaults,
                      itemSharing =
                          if (sharedHousehold) ItemSharing.SHARED else ItemSharing.PERSONAL)
                }
              })
  val memberModel: HouseholdMembersViewModel? =
      if (sharedHousehold && profileRepository != null) {
        viewModel(
            key = "receipt-members_${userId}_$householdId",
            factory =
                viewModelFactory {
                  initializer {
                    HouseholdMembersViewModel(
                        profileRepository, householdId, userId, profilePhotoBucket)
                  }
                })
      } else null
  val memberState = memberModel?.state?.collectAsStateWithLifecycle()?.value
  val members =
      memberState?.members?.associate { it.uid to (it.displayName ?: it.email ?: it.uid) }.orEmpty()
  val memberPhotos =
      memberState?.members?.mapNotNull { m -> m.photoUrl?.let { m.uid to it } }?.toMap().orEmpty()
  // Whether the photo shown was opened by the add button, until it is confirmed or cancelled.
  var scanFromAddButton by rememberSaveable(userId, householdId) { mutableStateOf(false) }
  // The screen stays hidden under a photo that the add button opened, until it is confirmed: the
  // user did not open Receipts, and a cancel goes back to their tab while the photo fades out.
  // Not saved, so the screen shows again when the tab is reopened later.
  var hiddenUnderAddButtonScan by remember(userId, householdId) { mutableStateOf(false) }
  LaunchedEffect(scanReceiptRequested) {
    if (!scanReceiptRequested) return@LaunchedEffect
    photo.reset()
    photo.open()
    scanFromAddButton = true
    hiddenUnderAddButtonScan = true
    onScanReceiptRequestHandled()
  }
  val photoConfirmed = photo.state.collectAsStateWithLifecycle().value.confirmed
  LaunchedEffect(photoConfirmed) {
    if (photoConfirmed) {
      scanFromAddButton = false
      hiddenUnderAddButtonScan = false
    }
  }
  OnPhotoPickerCancelled(photo) {
    if (scanFromAddButton) {
      scanFromAddButton = false
      // Stays hidden while the app leaves, so the fading photo does not uncover Receipts.
      if (!onScanReceiptCancelled()) hiddenUnderAddButtonScan = false
    }
  }
  key(userId, householdId) {
    Box(Modifier.alpha(if (hiddenUnderAddButtonScan) 0f else 1f)) {
      ReceiptHistoryFlow(
          photo,
          reader,
          history,
          sharedHousehold,
          showBalances,
          onOpenBalances,
          itemRepository = itemRepository,
          balance = balance,
          expenseRepository =
              expenseRepository.takeIf { !sharedHousehold || profileRepository != null },
          membersFailed = memberState?.hasError == true,
          onRetryMembers = { memberModel?.retry() },
          expenseRecordings = expenseRecordings,
          foodDefaults = foodDefaults,
          onBack = onBack,
          userId = userId,
          householdId = householdId,
          purchaseReview =
              if (sharedHousehold && profileRepository != null)
                  PurchaseReview.forUser(userId, members)
                      .copy(
                          membersAvailable =
                              memberState != null &&
                                  !memberState.isLoading &&
                                  !memberState.hasError)
              else null,
          onPurchase = null,
          memberPhotos = memberPhotos,
          barcode = barcode,
          barcodePhoto = barcodePhoto,
          categorySuggester = categorySuggester)
    }
  }
}

@Composable
internal fun ReceiptHistoryFlow(
    photo: PhotoPickerViewModel,
    reader: ReceiptReader,
    history: ReceiptHistoryViewModel,
    sharedHousehold: Boolean,
    showBalances: Boolean,
    onOpenBalances: () -> Unit,
    onPurchase: (() -> Unit)?,
    itemRepository: ItemRepository,
    expenseRepository: ExpenseSubmissionRepository?,
    userId: String,
    householdId: String,
    purchaseReview: PurchaseReview?,
    memberPhotos: Map<String, String> = emptyMap(),
    balance: Long? = null,
    membersFailed: Boolean = false,
    onRetryMembers: () -> Unit = {},
    barcode: PurchaseBarcodeViewModel? = null,
    barcodePhoto: PhotoPickerViewModel? = null,
    expenseRecordings: ExpenseRecordings? = null,
    categorySuggester: CategorySuggester? = null,
    foodDefaults: FoodDefaults? = null,
    onBack: (() -> Unit)? = null,
) {
  val context = LocalContext.current.applicationContext
  val nav = rememberNavController()
  val historyScope = rememberCoroutineScope { kotlinx.coroutines.Dispatchers.Main.immediate }
  var expandedPhotoUri by remember { mutableStateOf<String?>(null) }
  DiscardPhotoOnDispose(photo)
  val receipts by history.receipts.collectAsStateWithLifecycle()
  val editFailed by history.error.collectAsStateWithLifecycle()
  val syncFailed by history.syncError.collectAsStateWithLifecycle()
  val online = LocalSyncStatus.current.isOnline
  val scan: ReceiptScanViewModel =
      viewModel(
          factory =
              viewModelFactory {
                initializer { ReceiptScanViewModel(reader, createSavedStateHandle()) }
              })
  val newReceiptId by history.scanToReview.collectAsStateWithLifecycle()
  LaunchedEffect(newReceiptId) {
    newReceiptId?.let { id ->
      nav.navigate("receipt/$id?fresh=true") { launchSingleTop = true }
      history.scanReviewOpened(id)
    }
  }
  NavHost(nav, startDestination = RECEIPTS_ROUTE) {
    composable(RECEIPTS_ROUTE) {
      ReceiptDashboard(
          receipts = receipts,
          showBalances = showBalances,
          balance = balance,
          error = editFailed,
          onScan = {
            photo.reset()
            photo.open()
          },
          onBalances = onOpenBalances,
          onRetry = history::reload,
          // Drafts open their review straight away; saved receipts open their detail first.
          onOpen = { id ->
            val draft = receipts.firstOrNull { it.submission.id == id }?.submission?.draft != false
            nav.navigate(if (draft) "receipt/$id" else receiptDetailRoute(id))
          },
          onPurchase = onPurchase,
          online = online,
          syncFailed = syncFailed,
          onBack = onBack,
          onRetrySync = history::retrySync,
      )
    }
    composable(RECEIPT_DETAIL_ROUTE) { entry ->
      val id = entry.arguments?.getString("id")
      val receipt =
          receipts.firstOrNull { it.submission.id == id }?.takeUnless { it.submission.draft }
      if (receipt == null) {
        // Deleted, or not loaded: back to the list, as the review does.
        LaunchedEffect(id) { nav.popBackStack(RECEIPTS_ROUTE, false) }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
      } else {
        var deleting by remember(id) { mutableStateOf(false) }
        ReceiptDetailScreen(
            receipt = receipt,
            userId = userId,
            members = purchaseReview?.members.orEmpty(),
            online = online,
            onBack = { nav.popBackStack(RECEIPTS_ROUTE, false) },
            onReview = {
              nav.navigate("receipt/${receipt.submission.id}") { launchSingleTop = true }
            },
            onDelete =
                if (receipt.submission.ownerId != userId) null
                else {
                  {
                    if (!deleting) {
                      deleting = true
                      historyScope.launch {
                        try {
                          if (history.deleteReceipt(receipt.submission.id))
                              nav.popBackStack(RECEIPTS_ROUTE, false)
                        } finally {
                          deleting = false
                        }
                      }
                    }
                  }
                },
            onExpandPhoto = { expandedPhotoUri = it },
            actionsEnabled = !deleting,
            error = editFailed)
      }
    }
    composable(RECEIPT_REVIEW_ROUTE) { entry ->
      val id = entry.arguments?.getString("id")
      val freshScan = entry.arguments?.getString("fresh") == "true"
      val receipt = receipts.firstOrNull { it.submission.id == id }
      if (receipt == null) {
        LaunchedEffect(id) { nav.popBackStack(RECEIPTS_ROUTE, false) }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
          androidx.compose.material3.CircularProgressIndicator(
              Modifier.align(androidx.compose.ui.Alignment.Center))
        }
      } else {
        // Back without saving goes to where the review was opened from: the receipt's detail, or
        // the list. Saving or deleting the receipt still goes back to the list.
        fun leaveReviewScreen() = nav.popBackStack(RECEIPT_REVIEW_ROUTE, inclusive = true)

        var titleEdit by rememberSaveable(id) { mutableStateOf<ReceiptTitleEdit?>(null) }
        var savingReview by remember { mutableStateOf(false) }
        var correctionRefused by rememberSaveable(id) { mutableStateOf(false) }
        var showExitChoice by rememberSaveable(id) { mutableStateOf(false) }
        val receiptRevision = receipt.details?.revision ?: 0L
        val initialRevision = remember(id) { receiptRevision }
        val initialItems = remember(id) { receipt.submission.items }
        val initialTitle = remember(id) { receipt.details?.title.orEmpty() }
        val discardedTitleEdit =
            titleEdit?.let { it.baseRevision != initialRevision || it.baseTitle != initialTitle } ==
                true
        val title = titleEdit?.title?.takeUnless { discardedTitleEdit } ?: initialTitle
        val initialPaidBy =
            remember(id) {
              receipt.submission.expense?.paidBy
                  ?: receipt.details?.draftPaidBy
                  ?: purchaseReview?.paidBy
            }
        val initialParticipants =
            remember(id) {
              receipt.submission.expense?.shares?.keys
                  ?: receipt.details?.draftParticipants.orEmpty()
            }
        val reviewScope = historyScope
        val purchaseSave: InventorySaveViewModel? =
            if (expenseRepository != null) {
              viewModel(
                  viewModelStoreOwner = entry,
                  key = "retained-purchase-$id",
                  factory =
                      viewModelFactory {
                        initializer {
                          InventorySaveViewModel(
                              itemRepository,
                              ReceiptSubmissionStore(
                                  AndroidInventorySubmissionStore(
                                      context, scheduleSync = true, viewerId = userId),
                                  receipt.submission.id,
                                  receipt.submission.ownerId),
                              userId,
                              householdId,
                              canSave = true,
                              expenses = expenseRepository,
                              itemSharing =
                                  if (sharedHousehold) ItemSharing.SHARED else ItemSharing.PERSONAL,
                              // The list opens before the expense is recorded: keep recording.
                              recordings = expenseRecordings,
                              foodDefaults = foodDefaults)
                        }
                      })
            } else null
        val purchaseState = purchaseSave?.state?.collectAsStateWithLifecycle()?.value
        var submittedHere by rememberSaveable { mutableStateOf(false) }
        // A fast correction can finish between two frames without exposing SUBMITTING to Compose.
        LaunchedEffect(purchaseState?.phase, purchaseState?.correctionPending, submittedHere) {
          if (purchaseState?.correctionPending == true) submittedHere = true
          if (purchaseState?.phase == InventorySavePhase.PENDING) history.refresh()
          if (purchaseState?.phase == InventorySavePhase.CONFIRMED) history.refresh()
        }
        val saveExit = receiptSaveExit(submittedHere, purchaseState?.phase)
        LaunchedEffect(saveExit) {
          if (saveExit == ReceiptSaveExit.LEAVE_AFTER_MESSAGE) {
            kotlinx.coroutines.delay(RECEIPT_SUCCESS_MESSAGE_MILLIS)
          }
          if (saveExit != ReceiptSaveExit.STAY) nav.popBackStack(RECEIPTS_ROUTE, false)
        }
        var awaitingConfirmation by remember(entry) { mutableStateOf(false) }
        LaunchedEffect(receipt.phase, awaitingConfirmation) {
          if (awaitingConfirmation &&
              receipt.phase in setOf(InventorySavePhase.PENDING, InventorySavePhase.CONFIRMED)) {
            nav.popBackStack(RECEIPTS_ROUTE, false)
          }
        }
        val staging: StagingViewModel =
            viewModel(
                viewModelStoreOwner = entry,
                factory =
                    viewModelFactory {
                      initializer {
                        val saved = receipt.submission.expense
                        val review =
                            if (saved != null)
                                PurchaseReview(
                                    members =
                                        (saved.shares.keys + saved.paidBy).associateWith {
                                          purchaseReview?.members?.get(it) ?: it
                                        },
                                    paidBy = saved.paidBy,
                                    participants = saved.shares.keys,
                                    currentUserId = userId,
                                )
                            else
                                purchaseReview?.let { review ->
                                  review.copy(
                                      fixedPayer = true,
                                      participants = receipt.details?.draftParticipants.orEmpty())
                                }
                        StagingViewModel(
                            receipt.submission.items,
                            review,
                            createSavedStateHandle(),
                            receiptRevision,
                            categorySuggester =
                                categorySuggester.takeIf { receipt.submission.draft })
                      }
                    })
        LaunchedEffect(purchaseReview) {
          purchaseReview?.let { staging.updatePurchaseMembers(it.members, it.membersAvailable) }
        }
        val stagingState by staging.state.collectAsStateWithLifecycle()
        val baseChanged =
            !receipt.submission.draft &&
                (!staging.matchesReceiptBase(receipt.submission.items, receiptRevision) ||
                    initialTitle != receipt.details?.title.orEmpty())
        fun correctionTarget() = purchaseSave?.takeIf { it.matchesReceiptBase(receipt) }

        val requiresChargeOwner =
            purchaseSave?.requiresChargeOwner(receipt.submission, stagingState.hasSharedCost) ==
                true
        val sharingBlocked = requiresChargeOwner && stagingState.hasSharedCost
        val chargeOwnerError =
            when {
              sharingBlocked -> R.string.receipt_only_owner_restore_charge
              requiresChargeOwner -> R.string.receipt_only_owner_remove_charge
              else -> null
            }
        val sharingReview = purchaseReview?.takeUnless { requiresChargeOwner }
        val correctInventoryOnly: (List<StagedItem>) -> Boolean = { items ->
          val accepted =
              purchaseReview
                  ?.takeIf { it.membersAvailable }
                  ?.let { review ->
                    correctionTarget()?.correctInventoryOnly(items, review.members, title)
                  } == true
          correctionRefused = !accepted
          accepted
        }
        val savedChanges =
            (title.trim() != initialTitle ||
                stagingState.items != staging.initialReviewItems ||
                stagingState.purchase?.paidBy != initialPaidBy ||
                stagingState.purchase?.participants.orEmpty() != initialParticipants)
        val savedReview by history.savedReview.collectAsStateWithLifecycle()
        DisposableEffect(entry) { onDispose { history.clearSavedReview() } }
        LaunchedEffect(savedReview) {
          if (savedReview == receipt.submission.id) {
            history.clearSavedReview()
            nav.popBackStack(RECEIPTS_ROUTE, false)
          }
        }
        val leaveReview = leave@{
          if (savingReview || purchaseState?.phase == InventorySavePhase.SUBMITTING) return@leave
          if (baseChanged ||
              receiptExitChoice(
                  freshScan,
                  receipt.submission.draft,
                  !receipt.details?.photoUri.isNullOrBlank(),
                  savedChanges) == ReceiptExitChoice.LEAVE) {
            leaveReviewScreen()
          } else showExitChoice = true
          Unit
        }
        BackHandler(onBack = leaveReview)
        val barcodePhotoState = barcodePhoto?.state?.collectAsStateWithLifecycle()?.value
        val barcodeError = barcode?.error?.collectAsStateWithLifecycle()?.value
        val reviewEditable =
            !baseChanged &&
                !savingReview &&
                !(submittedHere && purchaseState?.phase == InventorySavePhase.CONFIRMED) &&
                purchaseState?.correctionPending != true &&
                purchaseState?.phase !in
                    setOf(InventorySavePhase.LOADING, InventorySavePhase.SUBMITTING)
        DisposableEffect(entry, barcode, barcodePhoto) {
          onDispose {
            barcode?.cancelScan()
            barcodePhoto?.discard()
          }
        }
        if (barcode != null && barcodePhoto != null) {
          BarcodePhotoPicker(
              barcodePhoto,
              confirmationError = stringResource(barcodeError.messageResource()),
              onImageConfirmed = { uri ->
                barcode.read(uri)?.let { if (reviewEditable) staging.appendBarcode(it) }
              },
              onBarcodeDetected = { value ->
                barcode.appendLiveBarcode(value, reviewEditable, staging::appendBarcode)
              })
        }
        StagingScreen(
            staging,
            memberPhotos = memberPhotos,
            onConfirm = { items ->
              if (!receipt.submission.draft && !sharedHousehold && !savingReview) {
                val accepted = purchaseSave?.correctPrivateReceipt(items, title) == true
                if (accepted) submittedHere = true else history.reportEditFailure()
              } else if (receipt.submission.draft && !savingReview) {
                savingReview = true
                reviewScope.launch {
                  try {
                    if (history.editDraft(receipt.submission.id, items, title)) {
                      awaitingConfirmation = true
                      history.confirm(receipt.submission.id, items)
                    }
                  } finally {
                    savingReview = false
                  }
                }
              } else if (!savingReview && correctInventoryOnly(items)) {
                submittedHere = true
              }
            },
            onBack = leaveReview,
            separateSharingStep = true,
            savedReceipt =
                SavedReceiptState(
                    sharingBlocked = sharingBlocked,
                    savedPurchase =
                        submittedHere && purchaseState?.phase == InventorySavePhase.CONFIRMED,
                    confirmationError =
                        if (correctionRefused)
                            stringResource(chargeOwnerError ?: R.string.receipt_save_changes_failed)
                        else null,
                    onDeleteReceipt =
                        if (receipt.submission.ownerId != userId) null
                        else {
                          {
                            if (!savingReview &&
                                purchaseState?.phase != InventorySavePhase.SUBMITTING) {
                              savingReview = true
                              reviewScope.launch {
                                try {
                                  if (history.deleteReceipt(receipt.submission.id))
                                      nav.popBackStack(RECEIPTS_ROUTE, false)
                                } finally {
                                  savingReview = false
                                }
                              }
                            }
                          }
                        },
                ),
            onConfirmPurchase =
                sharingReview?.let { review ->
                  { purchase ->
                    if (!savingReview && review.membersAvailable) {
                      correctionRefused = false
                      savingReview = true
                      reviewScope.launch {
                        try {
                          if (receipt.submission.draft) {
                            if (history.editDraft(receipt.submission.id, purchase.items, title) &&
                                purchaseSave?.confirmPurchase(purchase, review.members) == true)
                                submittedHere = true
                          } else if (correctionTarget()
                              ?.correctPurchase(purchase, review.members, title) == true)
                              submittedHere = true
                        } finally {
                          savingReview = false
                        }
                      }
                    }
                    Unit
                  }
                },
            actionsEnabled = reviewEditable && barcodePhotoState?.busy != true,
            onScanBarcode =
                if (barcode != null && barcodePhoto != null) {
                  {
                    barcode.startScan()
                    barcodePhoto.reset()
                    barcodePhoto.open()
                  }
                } else null,
            itemActions = {
              if (barcode != null && barcodePhoto != null) BarcodeErrorText(barcodeError)
            },
            previewContent = {
              // The label sits above the field, then the photo strip, as in the mockup.
              Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                  Text(
                      stringResource(R.string.receipt_title_label),
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      style = MaterialTheme.typography.labelMedium)
                  OutlinedTextField(
                      value = title,
                      onValueChange = {
                        titleEdit = ReceiptTitleEdit(initialRevision, initialTitle, it.take(80))
                      },
                      placeholder = { Text(stringResource(R.string.receipt_title_example)) },
                      singleLine = true,
                      readOnly =
                          baseChanged || savingReview || purchaseState?.correctionPending == true,
                      modifier = Modifier.fillMaxWidth().testTag(ReceiptHistoryTestTags.TITLE))
                }
                ReceiptPhotoButton(receipt.details?.photoUri) { expandedPhotoUri = it }
              }
            },
            statusContent = {
              val notice =
                  when {
                    baseChanged && !submittedHere ->
                        if (savedChanges) R.string.receipt_reopen_changed_unsaved
                        else R.string.receipt_reopen_changed
                    stagingState.discardedRestoredEdits || discardedTitleEdit ->
                        R.string.receipt_restored_edits_discarded
                    else -> null
                  }
              ReceiptReviewNotices(
                  notice,
                  ownerOnly = sharingBlocked,
                  saved = submittedHere && purchaseState?.phase == InventorySavePhase.CONFIRMED)
              if (membersFailed) {
                androidx.compose.material3.TextButton(
                    onClick = onRetryMembers,
                    modifier = Modifier.testTag("purchase_members_retry")) {
                      Text(stringResource(R.string.receipt_retry_members))
                    }
              }
              ReceiptSyncFeedback(
                  purchaseState,
                  receipt.phase,
                  editFailed,
                  onRetry = {
                    retryReceiptSave(
                        editFailed, purchaseState?.phase ?: receipt.phase, history::reload) {
                          if (purchaseSave != null) purchaseSave.retry()
                          else history.retry(receipt.submission.id)
                        }
                  })
            })
        if (showExitChoice && !baseChanged) {
          ReceiptExitDialog(
              busy = savingReview,
              failed = editFailed || correctionRefused,
              errorMessage =
                  chargeOwnerError?.takeIf { correctionRefused }?.let { stringResource(it) }
                      ?: stringResource(R.string.receipt_exit_failed),
              title =
                  if (receipt.submission.draft && freshScan)
                      stringResource(R.string.receipt_exit_title)
                  else stringResource(R.string.receipt_changes_title),
              saveLabel =
                  if (receipt.submission.draft && freshScan)
                      stringResource(R.string.receipt_save_draft)
                  else stringResource(R.string.receipt_keep_changes),
              discardLabel =
                  if (receipt.submission.draft && freshScan)
                      stringResource(R.string.receipt_discard)
                  else stringResource(R.string.receipt_discard_changes),
              onSaveDraft = {
                correctionRefused = false
                savingReview = true
                reviewScope.launch {
                  try {
                    val currentItems = staging.state.value.items
                    val currentPurchase = staging.state.value.purchase
                    val success =
                        if (receipt.submission.draft)
                            history.editDraft(
                                receipt.submission.id,
                                currentItems,
                                title,
                                currentPurchase?.paidBy,
                                currentPurchase?.participants)
                        else {
                          val purchaseChanged =
                              (currentItems != initialItems ||
                                  currentPurchase?.paidBy != initialPaidBy ||
                                  currentPurchase?.participants.orEmpty() != initialParticipants)
                          if (purchaseChanged || title.trim() != initialTitle) {
                            val accepted =
                                if (!sharedHousehold) {
                                  purchaseSave?.correctPrivateReceipt(currentItems, title) == true
                                } else if (!staging.state.value.hasSharedCost) {
                                  correctInventoryOnly(currentItems)
                                } else
                                    currentPurchase
                                        ?.takeIf { it.membersAvailable }
                                        ?.let { review ->
                                          staging.confirmedPurchase()?.let { purchase ->
                                            correctionTarget()
                                                ?.correctPurchase(
                                                    purchase, review.members, title) == true
                                          }
                                        } == true
                            correctionRefused = !accepted
                            if (accepted) {
                              submittedHere = true
                              showExitChoice = false
                            }
                            // The coordinator persists and confirms the correction before leaving.
                            false
                          } else history.rename(receipt.submission.id, title)
                        }
                    if (success) {
                      showExitChoice = false
                      nav.popBackStack(RECEIPTS_ROUTE, false)
                    }
                  } finally {
                    savingReview = false
                  }
                }
              },
              onDiscard = {
                savingReview = true
                reviewScope.launch {
                  try {
                    val success =
                        if (receipt.submission.draft && freshScan)
                            history.discardDraft(receipt.submission.id)
                        else {
                          showExitChoice = false
                          leaveReviewScreen()
                          false
                        }
                    if (success) {
                      showExitChoice = false
                      nav.popBackStack(RECEIPTS_ROUTE, false)
                    }
                  } finally {
                    savingReview = false
                  }
                }
              },
              onDismiss = { showExitChoice = false })
        }
      }
    }
  }
  // Outside the destinations, so the add button can open it on a receipt's details too. Its first
  // page is the "Scan purchase receipt" sheet; the camera and the preview stay full screen.
  // A photo the scan could not read gets its own screen, whose manual path saves the photo as a
  // draft with no items and opens its review.
  val photoState by photo.state.collectAsStateWithLifecycle()
  // Whether the last confirmation read the photo but could not save it: a save failure, which the
  // "Unreadable photo" screen must not report as an unreadable receipt.
  var scanSaveFailed by rememberSaveable { mutableStateOf(false) }
  val retain: suspend (String, List<StagedItem>, LocalDate?) -> Unit = { uri, items, purchasedOn ->
    try {
      history.retainScan(uri, items, purchasedOn)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      scanSaveFailed = true
      throw failure
    }
  }
  val unreadable = rememberUnreadablePhoto(photoState, scanSaveFailed)
  if (photoState.visible && photoState.page == PhotoPage.SOURCE) ReceiptScanSheet(photo, onPurchase)
  else if (unreadable)
      ReceiptUnreadablePhoto(photo, scanSaveFailed) {
        scanSaveFailed = false
        photo.confirm { selection -> retain(selection.uri, emptyList(), null) }
      }
  else
      PhotoPickerDialog(
          photo,
          labels = receiptPhotoLabels,
          confirmationError =
              stringResource(
                  if (scanSaveFailed) R.string.receipt_scan_save_failed
                  else R.string.receipt_unreadable),
          onSaveDraft = { selection ->
            val (items, purchasedOn) =
                try {
                  val day = scan.read(selection.uri)
                  scan.currentItems() to day
                } catch (cancelled: CancellationException) {
                  throw cancelled
                } catch (_: Exception) {
                  emptyList<StagedItem>() to null
                }
            history.addDraft(selection.uri, items, purchasedOn)
          },
          onImageConfirmed = { selection ->
            scanSaveFailed = false
            scan.read(selection.uri) { items, purchasedOn ->
              retain(selection.uri, items, purchasedOn)
            }
          })
  expandedPhotoUri?.let { uri -> ExpandedReceiptPhoto(uri) { expandedPhotoUri = null } }
}

private data class ReceiptTitleEdit(
    val baseRevision: Long,
    val baseTitle: String,
    val title: String
) : java.io.Serializable

/** Briefly shows the saved confirmation before returning to receipt history. */
private const val RECEIPT_SUCCESS_MESSAGE_MILLIS = 900L

private fun InventorySavePhase.labelResource(): Int =
    when (this) {
      InventorySavePhase.READY -> R.string.receipt_status_draft
      InventorySavePhase.CONFIRMED -> R.string.receipt_status_saved
      InventorySavePhase.FAILED -> R.string.inventory_save_failed
      else -> R.string.inventory_save_pending
    }

/** Stable semantics for opening a retained receipt photo. */
object ReceiptHistoryTestTags {
  /** Editable title of the retained receipt. */
  const val TITLE = "receipt_title"
  /** Household synchronization failure, displayed once above the receipt list. */
  const val SYNC_ERROR = "receipt_sync_error"
  /** Button that opens the retained receipt photo full screen; shown only when a photo exists. */
  const val VIEW_PHOTO = "receipt_view_photo"
  /** Full-screen viewer of the retained receipt photo; tapping it or going back closes it. */
  const val PHOTO_EXPANDED = "receipt_photo_expanded"
  /** Warns that the receipt changed elsewhere or that restored edits were discarded. */
  const val NOTICE = "receipt_notice"
  /** Explains that only the receipt owner can restore its shared charge. */
  const val OWNER_ONLY = "receipt_owner_only"
  /** Confirms that a correction of this receipt was saved. */
  const val SAVED = "receipt_saved"
}

internal const val RECEIPTS_ROUTE = "receipts"

/** Review step of a receipt; `fresh` is true right after its scan. */
private const val RECEIPT_REVIEW_ROUTE = "receipt/{id}?fresh={fresh}"

/** Read-only detail of a saved receipt, opened from the list before its review. */
private const val RECEIPT_DETAIL_ROUTE = "receiptDetail/{id}"

/** The detail route of the receipt with this [id]. */
private fun receiptDetailRoute(id: String) = "receiptDetail/$id"

/** Test tags of the barcode purchase actions. */
object PurchaseBarcodeTestTags {
  /** "Scan barcode" next to "Add item": scans one more product barcode into the receipt. */
  const val ADD = "purchase_barcode_add"
  /** Explains why the last barcode could not be added. */
  const val ERROR = "purchase_barcode_error"
}

/** Last barcode error, if any, as an error banner under the "Add item" and "Scan barcode" row. */
@Composable
internal fun BarcodeErrorText(error: PurchaseBarcodeError?) {
  error?.let {
    AppBanner(
        stringResource(it.messageResource()),
        AppBannerTone.ERROR,
        PurchaseBarcodeTestTags.ERROR,
        Modifier.padding(top = Dimens.spacingXs))
  }
}

internal fun PurchaseBarcodeError?.messageResource(): Int =
    when (this) {
      PurchaseBarcodeError.UNREADABLE -> R.string.barcode_lookup_unreadable
      PurchaseBarcodeError.NOT_FOUND -> R.string.barcode_lookup_not_found
      PurchaseBarcodeError.NO_DETAILS -> R.string.barcode_lookup_no_details
      else -> R.string.barcode_lookup_failed
    }

/** Reloads failed history independently of retrying an already submitted receipt. */
internal fun retryReceiptSave(
    historyFailed: Boolean,
    phase: InventorySavePhase,
    reload: () -> Unit,
    retry: () -> Unit,
) {
  if (historyFailed) reload()
  if (phase in
      setOf(
          InventorySavePhase.PENDING,
          InventorySavePhase.FAILED,
          InventorySavePhase.RECOVERY_FAILED))
      retry()
}
