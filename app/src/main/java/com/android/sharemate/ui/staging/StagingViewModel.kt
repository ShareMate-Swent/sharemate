// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.android.sharemate.model.catalog.CategorySuggester
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ExpirationInput
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.staging.PriceInput
import com.android.sharemate.model.staging.Prices
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.text.limitedTo
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Why the edited values were not applied. */
enum class StagedItemError {
  NAME_REQUIRED,
  INVALID_QUANTITY,
  INVALID_PRICE,
  INVALID_EXPIRATION_DATE,
}

/**
 * Values typed in the item dialog. A null [itemId] identifies a new row.
 *
 * @property category The picked category, or null for none.
 * @property expirationDate The picked day as `YYYY-MM-DD`, or blank for none (see
 *   [ExpirationDates.parse]).
 * @property categoryExplicit Whether the current category came from a prefill or a user choice.
 */
data class StagedItemDraft(
    val itemId: String?,
    val name: String,
    val quantity: String,
    val price: String,
    val error: StagedItemError? = null,
    val includedInExpense: Boolean = true,
    val category: ItemCategory? = null,
    val expirationDate: String = "",
    val categoryExplicit: Boolean = category != null,
) {
  /** Blank prices are allowed for rows saved to inventory without sharing their cost. */
  internal fun acceptsPrice(input: PriceInput): Boolean =
      input is PriceInput.Valid || (!includedInExpense && input == PriceInput.Empty)
}

/** State of the staging screen: the items and any open draft. */
data class StagingUiState(
    val items: List<StagedItem> = emptyList(),
    val draft: StagedItemDraft? = null,
    val purchase: PurchaseReview? = null,
    val discardedRestoredEdits: Boolean = false,
) {
  val purchasePreview: PurchasePreview?
    get() = purchase?.preview(items)

  /** Price totals for the reviewed rows, including rows kept for inventory only. */
  internal val receiptTotals: ReceiptTotals?
    get() = purchasePreview?.let { ReceiptTotals.from(items, it.totalCents) }

  /** Total for receipts without a sharing preview, if every row has a price and the sum fits. */
  val totalCents: Long?
    get() {
      if (items.isEmpty()) return null
      var total = 0L
      for (item in items) {
        val price = item.priceCents ?: return null
        if (Long.MAX_VALUE - total < price) return null
        total += price
      }
      return total
    }

  /** The list can be confirmed when it has items and no item dialog is open. */
  val canConfirm: Boolean
    get() = items.isNotEmpty() && draft == null && !hasMissingPrices

  /** Whether at least one row is included in the shared expense. */
  val hasSharedCost: Boolean
    get() = items.any { it.includedInExpense }

  val hasMissingPrices: Boolean
    get() = items.any { it.includedInExpense && it.priceCents == null }
}

/**
 * Lets the user review scanned items before they are saved. It neither knows where the items come
 * from nor persists them: [savedState] retains unsaved rows during system recreation, and
 * [confirmedItems] returns them to the coordinator for durable saving.
 *
 * For receipt history, supply [receiptRevision] so edits are restored only against the same rows
 * and durable revision.
 *
 * @param categorySuggester Offline catalog lookup supplied for editable receipt drafts.
 */
class StagingViewModel(
    private val initialItems: List<StagedItem>,
    purchaseReview: PurchaseReview? = null,
    private val savedState: SavedStateHandle? = null,
    private val receiptRevision: Long? = null,
    private val categorySuggester: CategorySuggester? = null,
) : ViewModel() {
  init {
    require(initialItems.map { it.id }.toSet().size == initialItems.size) {
      "Staged item ids must be unique"
    }
  }

  /** Rows as first shown, including any automatic categories. */
  internal val initialReviewItems = initialItems.map { it.withSuggestedCategory() }
  private val mutableState = MutableStateFlow(restoreRows(purchaseReview))
  val state: StateFlow<StagingUiState> = mutableState.asStateFlow()
  private var purchaseMembersInitialized =
      purchaseReview?.members?.isNotEmpty() == true ||
          purchaseReview?.paidBy != null ||
          purchaseReview?.participants?.isNotEmpty() == true

  internal fun matchesReceiptBase(items: List<StagedItem>, revision: Long): Boolean =
      items == initialItems && revision == receiptRevision

  private fun restoreRows(purchaseReview: PurchaseReview?): StagingUiState {
    val initial = StagingUiState(initialReviewItems, purchase = purchaseReview)
    val saved = savedState ?: return initial
    val edited = saved.getStagedRows(EDITED_ROWS) ?: return initial
    if (receiptRevision == null ||
        (saved.getStagedRows(BASE_ROWS) == initialItems &&
            saved.get<Long>(BASE_REVISION) == receiptRevision)) {
      return initial.copy(items = edited.map { it.withSuggestedCategory() })
    }
    clearSavedRows(saved)
    return initial.copy(discardedRestoredEdits = true)
  }

  private fun StagedItem.withSuggestedCategory(): StagedItem {
    if (category != null) return this
    return categorySuggester?.suggestUnlessExplicit(name, null, categoryExplicit)?.let {
      copy(category = it)
    } ?: this
  }

  /**
   * The coordinator supplies current member names through its existing household abstractions.
   * Removed selections are cleared, never replaced with another payer/participant.
   */
  fun updatePurchaseMembers(members: Map<String, String>, available: Boolean = true) {
    if (!available) {
      mutableState.update { it.copy(purchase = it.purchase?.copy(membersAvailable = false)) }
      return
    }
    val initialize = !purchaseMembersInitialized && members.isNotEmpty()
    purchaseMembersInitialized = purchaseMembersInitialized || members.isNotEmpty()
    mutableState.update { state ->
      state.copy(
          purchase =
              state.purchase?.let {
                if (initialize)
                    PurchaseReview.forUser(it.currentUserId, members)
                        .copy(fixedPayer = it.fixedPayer)
                else it.withMembers(members).copy(membersAvailable = true)
              })
    }
  }

  fun selectPayer(userId: String) {
    mutableState.update { state ->
      state.copy(
          purchase =
              state.purchase?.let {
                if (!it.fixedPayer && userId in it.members)
                    it.copy(paidBy = userId, membershipChanged = false)
                else it
              })
    }
  }

  fun toggleParticipant(userId: String) {
    mutableState.update { state ->
      state.copy(
          purchase =
              state.purchase?.let {
                if (userId !in it.members) it
                else
                    it.copy(
                        membershipChanged = false,
                        participants =
                            if (userId in it.participants) it.participants - userId
                            else it.participants + userId,
                    )
              })
    }
  }

  /** Changes the financial choice for [itemId] while keeping the row available for inventory. */
  fun setIncludedInExpense(itemId: String, included: Boolean) {
    updateRows { state ->
      if (state.purchase == null || state.draft != null) return@updateRows state
      state.copy(
          items =
              state.items.map {
                if (it.id == itemId) it.copy(includedInExpense = included) else it
              })
    }
  }

  /** Snapshot for Task 37.3; this review layer performs no persistence. */
  fun confirmedPurchase(): ReviewedPurchase? {
    val current = state.value
    if (!current.canConfirm) return null
    val review = current.purchase ?: return null
    val preview = current.purchasePreview ?: return null
    if (preview.error != null) return null
    return ReviewedPurchase(
        current.items.toList(),
        checkNotNull(review.paidBy),
        checkNotNull(preview.totalCents),
        preview.shares,
    )
  }

  /** Appends a photo handoff once without replacing corrected rows or an open manual draft. */
  fun appendBarcode(item: StagedItem) {
    updateRows { state ->
      if (state.draft != null || state.items.any { it.id == item.id }) state
      else state.copy(items = state.items + item.withSuggestedCategory())
    }
  }

  /** Opens a blank draft with the default quantity, leaving the current list unchanged. */
  fun startAdding() {
    mutableState.update {
      it.copy(
          draft =
              StagedItemDraft(
                  itemId = null, name = "", quantity = DEFAULT_ADD_QUANTITY, price = ""))
    }
  }

  /** Opens the edit dialog for [itemId] with its current values. */
  fun startEditing(itemId: String) {
    val item = state.value.items.find { it.id == itemId } ?: return
    mutableState.update {
      it.copy(
          draft =
              StagedItemDraft(
                  itemId = item.id,
                  name = item.name,
                  quantity = item.quantity.toString(),
                  price = Prices.format(item.priceCents),
                  includedInExpense = item.includedInExpense,
                  category = item.category,
                  expirationDate = ExpirationDates.formatInput(item.expirationDate),
                  categoryExplicit = item.categoryExplicit,
              ))
    }
  }

  /** Updates the name, cut to [TextLimits.ITEM_NAME] characters so a paste cannot exceed it. */
  fun updateDraftName(name: String) = updateDraft {
    val limitedName = name.limitedTo(TextLimits.ITEM_NAME)
    val category =
        if (limitedName != it.name && categorySuggester != null)
            categorySuggester.suggestUnlessExplicit(limitedName, it.category, it.categoryExplicit)
        else it.category
    it.copy(name = limitedName, category = category, error = null)
  }

  /** Updates the quantity, cut to [ItemQuantity.MAX_INPUT_LENGTH] characters. */
  fun updateDraftQuantity(quantity: String) = updateDraft {
    it.copy(quantity = quantity.limitedTo(ItemQuantity.MAX_INPUT_LENGTH), error = null)
  }

  /**
   * Updates the price without its outer spaces. A text longer than [Prices.MAX_INPUT_LENGTH] is
   * kept, bounded, and reported as an invalid price when the row is saved, so it is never saved as
   * another value and the old price is not kept silently.
   */
  fun updateDraftPrice(price: String) = updateDraft {
    it.copy(price = Prices.acceptInput(price), error = null)
  }

  /** Changes the draft's sharing choice, which is applied to the row only when saved. */
  fun updateDraftCostSharing(included: Boolean) = updateDraft {
    it.copy(includedInExpense = included, error = null)
  }

  /** Picks the draft's category; null is an explicit choice of no category. */
  fun updateDraftCategory(category: ItemCategory?) = updateDraft {
    it.copy(category = category, categoryExplicit = true)
  }

  /** Changes the draft's expiration day, given as `YYYY-MM-DD`; blank removes it. */
  fun updateDraftExpirationDate(date: String) = updateDraft {
    it.copy(expirationDate = date, error = null)
  }

  private fun updateDraft(update: (StagedItemDraft) -> StagedItemDraft) {
    mutableState.update { state -> state.draft?.let { state.copy(draft = update(it)) } ?: state }
  }

  /** Adds or edits a row when the draft is valid; otherwise keeps it open with an error. */
  fun saveDraft() {
    updateRows { state ->
      val draft = state.draft ?: return@updateRows state
      val name = draft.name.trim()
      val quantity = ItemQuantity.parse(draft.quantity)
      val price = Prices.parse(draft.price)
      val expiration = ExpirationDates.parse(draft.expirationDate)
      val error =
          when {
            name.isEmpty() -> StagedItemError.NAME_REQUIRED
            quantity == null -> StagedItemError.INVALID_QUANTITY
            !draft.acceptsPrice(price) -> StagedItemError.INVALID_PRICE
            expiration == ExpirationInput.Invalid -> StagedItemError.INVALID_EXPIRATION_DATE
            else -> null
          }
      if (error != null) return@updateRows state.copy(draft = draft.copy(error = error))
      val updated =
          StagedItem(
              id = draft.itemId ?: UUID.randomUUID().toString(),
              name = name,
              quantity = checkNotNull(quantity),
              priceCents = (price as? PriceInput.Valid)?.cents,
              includedInExpense = draft.includedInExpense,
              category = draft.category,
              expirationDate = (expiration as? ExpirationInput.Valid)?.date,
              categoryExplicit = draft.categoryExplicit,
          )
      val items =
          if (draft.itemId == null) state.items + updated
          else state.items.map { if (it.id == updated.id) updated else it }
      state.copy(items = items, draft = null)
    }
  }

  /** Closes the item dialog without changing the list. */
  fun cancelEditing() {
    mutableState.update { it.copy(draft = null) }
  }

  /** Removes [itemId] from the list, closing its edit dialog if it was open. */
  fun deleteItem(itemId: String) {
    updateRows { state ->
      state.copy(
          items = state.items.filterNot { it.id == itemId },
          draft = state.draft?.takeIf { it.itemId != itemId },
      )
    }
  }

  /**
   * Puts back [item], removed by [deleteItem], at [index], or last if the list got shorter since.
   * Does nothing if an item with its ID is in the list already, so a second undo adds no copy.
   */
  fun restoreItem(item: StagedItem, index: Int) {
    updateRows { state ->
      if (state.items.any { it.id == item.id }) state
      else
          state.copy(
              items = state.items.toMutableList().apply { add(index.coerceIn(0, size), item) })
    }
  }

  /** The final list to save, or null when it cannot be confirmed yet. */
  fun confirmedItems(): List<StagedItem>? = state.value.takeIf { it.canConfirm }?.items

  private fun updateRows(transform: (StagingUiState) -> StagingUiState) {
    val previous = state.value.items
    mutableState.update(transform)
    val current = state.value.items
    val saved = savedState ?: return
    if (current == previous) return
    if (current == initialReviewItems) {
      clearSavedRows(saved)
    } else {
      if (receiptRevision != null && !saved.contains(BASE_ROWS)) {
        saved.setStagedRows(BASE_ROWS, initialItems)
        saved[BASE_REVISION] = receiptRevision
      }
      saved.setStagedRows(EDITED_ROWS, current)
    }
  }

  private fun clearSavedRows(saved: SavedStateHandle) {
    saved.remove<Any>(EDITED_ROWS)
    saved.remove<Any>(BASE_ROWS)
    saved.remove<Long>(BASE_REVISION)
  }
}

private const val DEFAULT_ADD_QUANTITY = "1"
private const val EDITED_ROWS = "editedReceiptRows"
private const val BASE_ROWS = "receiptRowsBeforeEditing"
private const val BASE_REVISION = "receiptRevisionBeforeEditing"
