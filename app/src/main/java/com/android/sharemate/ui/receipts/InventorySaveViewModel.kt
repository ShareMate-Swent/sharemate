// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.catalog.FoodDefaults
import com.android.sharemate.model.finance.ExpenseRejectedException
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.item.ExpenseProgress
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.InventorySubmissionStatus
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.receipt.normalizeReceiptTitle
import com.android.sharemate.model.staging.InventorySubmissionStore
import com.android.sharemate.model.staging.ReceiptCorrection
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.model.staging.withDefaultExpirationDates
import com.android.sharemate.ui.staging.PurchaseReview
import com.android.sharemate.ui.staging.ReviewedPurchase
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Receipt save progress. [LOADING] reads the journal and [READY] allows draft review. [SUBMITTING]
 * persists the draft or reviewed rows, [PENDING] awaits the server, and [CONFIRMED] follows server
 * acknowledgement. [FAILED] reports a failed attempt and [RECOVERY_FAILED] an uncertain recovery.
 */
enum class InventorySavePhase {
  LOADING,
  READY,
  SUBMITTING,
  PENDING,
  CONFIRMED,
  FAILED,
  RECOVERY_FAILED
}

/**
 * Receipt save [phase] and retained [submission] for the current user and household. [invalidInput]
 * marks rows that need correction before retrying.
 */
data class InventorySaveState(
    val phase: InventorySavePhase = InventorySavePhase.LOADING,
    val submission: InventorySubmission? = null,
    val invalidInput: Boolean = false,
    val correctionPending: Boolean = false,
) {
  /** A new scan may begin in [InventorySavePhase.READY] or after server confirmation. */
  val canStartScan: Boolean
    get() = phase == InventorySavePhase.READY || phase == InventorySavePhase.CONFIRMED

  /**
   * The phase allows confirmation in [InventorySavePhase.READY] or [InventorySavePhase.FAILED]. The
   * ViewModel still checks whether saving is enabled and validates the reviewed rows.
   */
  val canConfirm: Boolean
    get() =
        submission?.expense == null &&
            (phase == InventorySavePhase.READY || phase == InventorySavePhase.FAILED)
}

/**
 * Saves one reviewed receipt for a fixed authenticated session/household. Observation belongs to
 * this navigation-entry ViewModel and is cancelled on teardown; SDK writes continue independently.
 * Expense recording may outlive this screen, but only the originating sign-in can send it. The
 * durable store and Firestore queue recover the operation when this owner is recreated.
 */
class InventorySaveViewModel(
    private val repository: ItemRepository,
    private val store: InventorySubmissionStore,
    private val userId: String,
    private val householdId: String,
    private val canSave: Boolean = true,
    private val expenses: ExpenseSubmissionRepository? = null,
    private val itemSharing: ItemSharing = ItemSharing.SHARED,
    recordings: ExpenseRecordings? = null,
    private val foodDefaults: FoodDefaults? = null,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {
  /** Where expense attempts run; by default they end with this ViewModel. */
  private val recordings = recordings ?: ExpenseRecordings(viewModelScope)
  private val isExpenseSessionCurrent = this.recordings.sessionGuard(userId)
  private val mutableState = MutableStateFlow(InventorySaveState())
  /** Current operation and its retained reviewed rows; server confirmation alone marks success. */
  val state = mutableState.asStateFlow()
  private val mutableDeferred = MutableStateFlow<List<InventorySubmission>>(emptyList())
  val deferred = mutableDeferred.asStateFlow()
  private var observation: Job? = null
  private var submissionJob: Job? = null
  private var generation = 0
  private var expenseJob: Job? = null
  private var expenseRetry = CompletableDeferred<Unit>()
  private var activeCorrection: ReceiptCorrection? = null
  private var originalTitle = ""
  private var originalRevision = 0L

  init {
    restore()
  }

  private fun restore() {
    val token = ++generation
    mutableState.value = InventorySaveState()
    submissionJob =
        viewModelScope.launch {
          try {
            mutableDeferred.value = store.deferred(userId, householdId)
            val restored = store.load(userId, householdId)
            val restoredDetails = restored?.let { store.details(userId, householdId, it.id) }
            val restoredTitle = restoredDetails?.title.orEmpty()
            if (generation != token) return@launch
            originalTitle = restoredTitle
            originalRevision = restoredDetails?.revision ?: 0
            val correction = restored?.let { store.pendingCorrection(userId, householdId, it.id) }
            if (correction != null) {
              if (correction.rejected) {
                mutableState.value =
                    InventorySaveState(
                        InventorySavePhase.FAILED, correction.original, correctionPending = true)
              } else launchCorrection(correction)
              return@launch
            }
            mutableState.value =
                InventorySaveState(
                    if (restored == null || restored.draft) InventorySavePhase.READY
                    else InventorySavePhase.PENDING,
                    restored)
            if (canSave)
                restored
                    ?.takeUnless { it.draft }
                    ?.let {
                      if (it.inventoryConfirmed) finishInventory(it, token) else observe(it, token)
                    }
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            if (generation == token)
                mutableState.value = InventorySaveState(InventorySavePhase.RECOVERY_FAILED)
          }
        }
  }

  /**
   * Persists corrected [items] before enqueueing them. Duplicate/pending confirmations are ignored.
   * Invalid input or storage failure retains review data and reports failure without a remote
   * write. Cancellation never claims to revoke a batch that the SDK has already accepted. Returns
   * false when confirmation is unavailable or validation fails; keep the review open.
   */
  fun confirm(items: List<StagedItem>): Boolean = confirmRows(items, null)

  /** Revalidate the live member selection before retaining an immutable purchase. */
  fun confirmPurchase(purchase: ReviewedPurchase, members: Map<String, String>): Boolean {
    if (expenses == null || purchase.paidBy != userId) return false
    val review =
        PurchaseReview.forUser(userId, members)
            .copy(paidBy = purchase.paidBy, participants = purchase.shares.keys)
    val preview = review.preview(purchase.items)
    if (preview.error != null ||
        preview.totalCents != purchase.totalCents ||
        preview.shares != purchase.shares)
        return false
    return confirmRows(purchase.items, purchase)
  }

  /** Queues a shared correction before contacting the server. Only the owner can add a charge. */
  fun correctPurchase(
      purchase: ReviewedPurchase,
      members: Map<String, String>,
      title: String
  ): Boolean {
    val preview =
        PurchaseReview.forUser(userId, members)
            .copy(paidBy = purchase.paidBy, participants = purchase.shares.keys)
            .preview(purchase.items)
    if (preview.error != null ||
        preview.totalCents != purchase.totalCents ||
        preview.shares != purchase.shares)
        return false
    return correctRows(purchase.items, purchase, title)
  }

  /** Corrects an all-excluded receipt. Only its owner can remove an existing shared expense. */
  fun correctInventoryOnly(
      items: List<StagedItem>,
      members: Map<String, String>,
      title: String,
  ): Boolean {
    if (userId !in members || items.isEmpty() || items.any { it.includedInExpense }) return false
    return correctRows(items, null, title)
  }

  /** Whether this correction would add or remove a charge on another member's receipt. */
  internal fun requiresChargeOwner(original: InventorySubmission, hasSharedCost: Boolean): Boolean =
      !original.draft && original.ownerId != userId && (original.expense != null) != hasSharedCost

  /** Checks that the correction journal will use the same receipt version shown in review. */
  internal fun matchesReceiptBase(receipt: RetainedReceipt): Boolean {
    val original = state.value.submission ?: return false
    return original.id == receipt.submission.id &&
        original.items == receipt.submission.items &&
        original.expense == receipt.submission.expense &&
        originalRevision == (receipt.details?.revision ?: 0L)
  }

  private fun correctRows(
      items: List<StagedItem>,
      purchase: ReviewedPurchase?,
      title: String,
  ): Boolean {
    val current = state.value
    val original = current.submission ?: return false
    if (expenses == null ||
        !canSave ||
        original.draft ||
        requiresChargeOwner(original, purchase != null) ||
        current.correctionPending ||
        current.phase in setOf(InventorySavePhase.LOADING, InventorySavePhase.SUBMITTING))
        return false
    val replacement =
        try {
          InventorySubmission(
              original.id,
              original.ownerId,
              householdId,
              items,
              expense =
                  purchase?.let {
                    SharedExpense(original.id, householdId, it.paidBy, it.totalCents, it.shares)
                  },
              sharing = original.sharing)
        } catch (_: IllegalArgumentException) {
          return false
        }
    launchCorrection(
        ReceiptCorrection(
            UUID.randomUUID().toString(),
            original,
            replacement,
            normalizeReceiptTitle(title),
            originalTitle,
            originalRevision))
    return true
  }

  /** Corrects a private receipt without creating a shared expense. */
  fun correctPrivateReceipt(items: List<StagedItem>, title: String): Boolean {
    val current = state.value
    val original = current.submission ?: return false
    if (!canSave ||
        expenses == null ||
        original.draft ||
        original.expense != null ||
        original.ownerId != userId ||
        itemSharing != ItemSharing.PERSONAL ||
        current.phase != InventorySavePhase.CONFIRMED ||
        current.correctionPending ||
        items.any { it.priceCents == null })
        return false
    val replacement =
        try {
          InventorySubmission(
              original.id, original.ownerId, householdId, items, sharing = ItemSharing.PERSONAL)
        } catch (_: IllegalArgumentException) {
          return false
        }
    launchCorrection(
        ReceiptCorrection(
            UUID.randomUUID().toString(),
            original,
            replacement,
            normalizeReceiptTitle(title),
            originalTitle,
            originalRevision))
    return true
  }

  private fun launchCorrection(correction: ReceiptCorrection) {
    val token = ++generation
    activeCorrection = correction
    // Cancelling expenseJob does not stop a running attempt, which may also belong to a screen
    // that was left; wait for it so the correction never races the original expense.
    val previousJobs =
        listOfNotNull(
            observation, expenseJob, recordings.running(correction.original.id), submissionJob)
    observation?.cancel()
    expenseJob?.cancel()
    submissionJob?.cancel()
    mutableState.value =
        InventorySaveState(
            InventorySavePhase.SUBMITTING, correction.original, correctionPending = true)
    submissionJob =
        viewModelScope.launch {
          var journaled = false
          try {
            previousJobs.forEach { it.join() }
            store.saveCorrection(correction)
            journaled = true
            // Journaled: the background job finishes it, so the review can close.
            if (token == generation) mutableState.value = queuedCorrection(correction)
            checkNotNull(expenses).correctReceipt(correction)
            val confirmed = correction.confirmedReplacement()
            store.acknowledgeCorrection(correction)
            activeCorrection = null
            if (token == generation) {
              originalTitle = correction.title
              originalRevision = correction.originalRevision + 1
              mutableState.value = InventorySaveState(InventorySavePhase.CONFIRMED, confirmed)
            }
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (failure: Exception) {
            logCorrectionFailure("Receipt correction failed", failure)
            if (journaled && failure is ExpenseRejectedException) retainRejection(correction)
            if (token == generation)
                mutableState.value =
                    if (journaled && failure !is ExpenseRejectedException)
                        queuedCorrection(correction)
                    else
                        InventorySaveState(
                            InventorySavePhase.FAILED,
                            correction.original,
                            correctionPending = true)
          }
        }
  }

  /** Keeps a refusal in the journal, so the list and the background job both see it. */
  private suspend fun retainRejection(correction: ReceiptCorrection) {
    try {
      store.rejectCorrection(correction)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      logCorrectionFailure("Unable to retain the refused correction", failure)
    }
  }

  /** A journaled correction waits for the background job; only a refusal is a failure. */
  private fun queuedCorrection(correction: ReceiptCorrection) =
      InventorySaveState(InventorySavePhase.PENDING, correction.original, correctionPending = true)

  private fun confirmRows(items: List<StagedItem>, purchase: ReviewedPurchase?): Boolean {
    if (!canSave || !state.value.canConfirm) return false
    val retained = state.value.submission
    val identity = retained?.id ?: UUID.randomUUID().toString()
    val finalized =
        if (retained?.draft == false) items
        else
            foodDefaults?.withDefaultExpirationDates(items, today(), retained?.purchasedOn) ?: items
    val submission =
        try {
          InventorySubmission(
              identity,
              userId,
              householdId,
              finalized,
              expense =
                  purchase?.let {
                    SharedExpense(identity, householdId, it.paidBy, it.totalCents, it.shares)
                  },
              sharing = itemSharing)
        } catch (_: IllegalArgumentException) {
          mutableState.value =
              state.value.copy(phase = InventorySavePhase.FAILED, invalidInput = true)
          return false
        }
    enqueue(submission)
    return true
  }

  private fun enqueue(submission: InventorySubmission) {
    mutableState.value = InventorySaveState(InventorySavePhase.SUBMITTING, submission)
    val token = ++generation
    observation?.cancel()
    submissionJob?.cancel()
    submissionJob =
        viewModelScope.launch {
          try {
            store.save(submission)
            if (generation != token) return@launch
            val write = repository.addItems(submission)
            mutableState.value = InventorySaveState(InventorySavePhase.PENDING, submission)
            observe(submission, token)
            if (write is ItemWrite.Queued) {
              val result = write.confirmation.await()
              if (result.isSuccess && generation == token) {
                finishInventory(submission, token)
              }
              // On rejection, the marker observation distinguishes failed writes from an
              // acknowledged
              // replay. Never turn a rejected replay into another insertion with a fresh identity.
            }
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            if (generation == token)
                mutableState.value = InventorySaveState(InventorySavePhase.FAILED, submission)
          }
        }
  }

  private fun finishInventory(
      submission: InventorySubmission,
      token: Int,
      retryRejected: Boolean = false
  ) {
    if (generation != token || state.value.phase == InventorySavePhase.CONFIRMED) return
    if (!submission.inventoryConfirmed && state.value.submission?.inventoryConfirmed == true) return
    if (submission.expense == null) {
      mutableState.value = InventorySaveState(InventorySavePhase.CONFIRMED, submission)
      return
    }
    if (expenseJob?.isActive == true) return
    val confirmed = submission.withProgress(true)
    mutableState.value =
        InventorySaveState(
            if (confirmed.expenseProgress == ExpenseProgress.CONFIRMED) InventorySavePhase.CONFIRMED
            else InventorySavePhase.PENDING,
            confirmed)
    if (confirmed.expenseProgress == ExpenseProgress.CONFIRMED ||
        confirmed.ownerId != userId ||
        expenses == null ||
        (confirmed.expenseProgress == ExpenseProgress.REJECTED && !retryRejected))
        return
    expenseRetry = CompletableDeferred()
    expenseJob =
        viewModelScope.launch {
          var retained = confirmed
          var backoff = INITIAL_EXPENSE_RETRY_MS
          while (generation == token && isExpenseSessionCurrent()) {
            val attempt = retained
            // The attempt runs in [recordings], so leaving the screen cannot cancel it.
            retained =
                recordings.start(attempt.id) { recordExpense(attempt, expenses, token) }.await()
            if (generation != token || !isExpenseSessionCurrent()) return@launch
            // A joined attempt may come from a screen that was left: publish its outcome here.
            if (retained.expenseProgress == ExpenseProgress.CONFIRMED) {
              mutableState.value = InventorySaveState(InventorySavePhase.CONFIRMED, retained)
              return@launch
            }
            mutableState.value = InventorySaveState(InventorySavePhase.PENDING, retained)
            if (retained.expenseProgress == ExpenseProgress.REJECTED) expenseRetry.await()
            else withTimeoutOrNull(backoff) { expenseRetry.await() }
            expenseRetry = CompletableDeferred()
            backoff = (backoff * 2).coerceAtMost(MAX_EXPENSE_RETRY_MS)
          }
        }
  }

  /**
   * Records [submission]'s expense once and returns it with the stored outcome: CONFIRMED, REJECTED
   * or UNKNOWN. Uncertainty is stored before the remote call, so a failed or interrupted attempt is
   * replayed by the next attempt or the sync worker.
   */
  private suspend fun recordExpense(
      submission: InventorySubmission,
      expenses: ExpenseSubmissionRepository,
      token: Int
  ): InventorySubmission {
    var retained = submission.withProgress(true, ExpenseProgress.UNKNOWN)
    return try {
      // Persist inventory confirmation and uncertainty before crossing the remote boundary.
      store.save(retained)
      if (generation != token || !isExpenseSessionCurrent()) return retained
      check(
          expenses.recordExpense(checkNotNull(retained.expense), retained.ownerId) ==
              retained.expense)
      retained = retained.withProgress(true, ExpenseProgress.CONFIRMED)
      store.save(retained)
      retained
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      // A failure after sign-out cannot establish that the original account was refused.
      if (!isExpenseSessionCurrent()) return retained
      val progress =
          if (failure is ExpenseRejectedException) ExpenseProgress.REJECTED
          else ExpenseProgress.UNKNOWN
      retained = retained.withProgress(true, progress)
      // Shown before the save, which may be cancelled or fail.
      if (generation == token)
          mutableState.value = InventorySaveState(InventorySavePhase.PENDING, retained)
      try {
        store.save(retained)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        /* Original payload remains durable. */
      }
      retained
    }
  }

  /**
   * Retries retained corrections after a definite failure, reusing the original submission ID. An
   * uncertain recovery retries observation only; it never replays a potentially pending write.
   */
  fun retry() {
    val current = state.value
    if (current.correctionPending) {
      if (submissionJob?.isActive == true) return
      submissionJob =
          viewModelScope.launch {
            try {
              val pending =
                  current.submission?.let { store.pendingCorrection(userId, householdId, it.id) }
              (pending ?: activeCorrection)?.let { launchCorrection(it.copy(rejected = false)) }
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (failure: Exception) {
              logCorrectionFailure("Unable to read pending receipt correction", failure)
              mutableState.value = current.copy(phase = InventorySavePhase.FAILED)
            }
          }
      return
    }
    current.submission
        ?.takeIf { it.expense != null }
        ?.let {
          if (!canSave ||
              current.phase == InventorySavePhase.CONFIRMED ||
              current.phase == InventorySavePhase.SUBMITTING)
              return
          if (it.inventoryConfirmed) {
            if (expenseJob?.isActive == true) expenseRetry.complete(Unit)
            else finishInventory(it, generation, retryRejected = true)
          } else if (current.phase == InventorySavePhase.FAILED) enqueue(it)
          else if (current.phase == InventorySavePhase.RECOVERY_FAILED) observe(it, generation)
          return
        }
    if (current.invalidInput) return
    if (current.phase == InventorySavePhase.RECOVERY_FAILED) {
      current.submission?.let {
        mutableState.value = current.copy(phase = InventorySavePhase.PENDING)
        observe(it, generation)
      } ?: restore()
    } else current.submission?.let { confirm(it.items) }
  }

  /** Releases a rejected purchase only after its immutable payload has been archived durably. */
  fun setAside() {
    val retained = state.value.submission ?: return
    if (!canSave ||
        state.value.phase != InventorySavePhase.PENDING ||
        !retained.inventoryConfirmed ||
        retained.expenseProgress != ExpenseProgress.REJECTED)
        return
    mutableState.value = state.value.copy(phase = InventorySavePhase.SUBMITTING)
    val token = ++generation
    viewModelScope.launch {
      observation?.cancelAndJoin()
      submissionJob?.cancelAndJoin()
      expenseJob?.cancelAndJoin()
      recordings.running(retained.id)?.join()
      try {
        store.save(retained)
        store.setAside(retained)
        mutableDeferred.value = store.deferred(userId, householdId)
        if (generation == token) mutableState.value = InventorySaveState(InventorySavePhase.READY)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        if (generation == token)
            mutableState.value = InventorySaveState(InventorySavePhase.RECOVERY_FAILED, retained)
      }
    }
  }

  /** Restores a deferred operation without changing its identity or replaying inventory. */
  fun recoverDeferred(id: String? = mutableDeferred.value.firstOrNull()?.id) {
    if (!canSave || !state.value.canStartScan || state.value.submission?.draft == true) return
    val retained = mutableDeferred.value.firstOrNull { it.id == id } ?: return
    mutableState.value = state.value.copy(phase = InventorySavePhase.SUBMITTING)
    viewModelScope.launch {
      try {
        store.save(retained)
        restore()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        mutableState.value = InventorySaveState(InventorySavePhase.RECOVERY_FAILED)
      }
    }
  }

  /**
   * Durably retains a new reviewed [items] draft before publishing OCR results. Previous receipt
   * prices remain in its server marker. Failure/cancellation blocks further submission until
   * journal recovery, so a crash cannot replace this draft with an older saved receipt.
   */
  suspend fun beginNewScan(items: List<StagedItem>): Boolean {
    if (!state.value.canStartScan) return false
    val next =
        InventorySubmission(
            UUID.randomUUID().toString(),
            userId,
            householdId,
            items,
            draft = true,
            sharing = itemSharing)
    val token = ++generation
    observation?.cancel()
    submissionJob?.cancel()
    mutableState.value = state.value.copy(phase = InventorySavePhase.SUBMITTING)
    try {
      store.save(next)
      if (generation == token)
          mutableState.value = InventorySaveState(InventorySavePhase.READY, next)
    } catch (failure: Exception) {
      if (generation == token)
          mutableState.value = InventorySaveState(InventorySavePhase.RECOVERY_FAILED)
      throw failure
    }
    return generation == token
  }

  private fun observe(submission: InventorySubmission, token: Int) {
    observation?.cancel()
    observation =
        viewModelScope.launch {
          try {
            repository.observeSubmission(submission).collect { status ->
              if (generation != token ||
                  state.value.phase == InventorySavePhase.CONFIRMED ||
                  state.value.submission?.inventoryConfirmed == true)
                  return@collect
              if (status == InventorySubmissionStatus.CONFIRMED) {
                finishInventory(submission, token)
                return@collect
              }
              mutableState.value =
                  InventorySaveState(
                      when (status) {
                        InventorySubmissionStatus.PENDING -> InventorySavePhase.PENDING
                        InventorySubmissionStatus.CONFIRMED -> InventorySavePhase.CONFIRMED
                        InventorySubmissionStatus.MISSING -> InventorySavePhase.FAILED
                      },
                      submission)
            }
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            if (generation == token &&
                state.value.phase != InventorySavePhase.CONFIRMED &&
                state.value.submission?.inventoryConfirmed != true) {
              mutableState.value =
                  InventorySaveState(InventorySavePhase.RECOVERY_FAILED, submission)
            }
          }
        }
  }
}

/** Exception messages may contain receipt data; retain only the failure type for diagnostics. */
private fun logCorrectionFailure(message: String, failure: Exception) {
  Log.w("InventorySave", "$message (${failure.javaClass.simpleName})")
}

private const val INITIAL_EXPENSE_RETRY_MS = 5_000L
private const val MAX_EXPENSE_RETRY_MS = 60_000L
