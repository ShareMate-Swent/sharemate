// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.barcode.BarcodeScanResult
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.catalog.CategorySuggester
import com.android.sharemate.model.catalog.FoodDefaults
import com.android.sharemate.model.chat.ChatRepository
import com.android.sharemate.model.chat.MessageType
import com.android.sharemate.model.chat.PendingFridgeActivity
import com.android.sharemate.model.chat.PendingFridgeActivityStore
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.image.FridgeImageCacheSession
import com.android.sharemate.model.image.PersonalPhotoFiles
import com.android.sharemate.model.image.PersonalPhotoRepository
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ExpirationInput
import com.android.sharemate.model.item.ExpiryStatus
import com.android.sharemate.model.item.ExpiryStatuses
import com.android.sharemate.model.item.FieldEdit
import com.android.sharemate.model.item.FridgeAccessDeniedException
import com.android.sharemate.model.item.FridgeSyncSnapshot
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemAdd
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemEdit
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.item.RefusedWrite
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.product.ProductLookupResult
import com.android.sharemate.model.product.ProductLookupResult.Failure
import com.android.sharemate.model.product.ProductLookupResult.Reason
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.text.limitedTo
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.MemberNameRepository
import com.android.sharemate.model.user.PseudoRepository
import com.android.sharemate.ui.PendingIndicators
import com.android.sharemate.ui.STATE_STOP_TIMEOUT_MILLIS
import com.android.sharemate.ui.navigation.AddItemMethod
import java.text.Normalizer
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "FridgeViewModel"
private const val OWNER_NAMES_FAILURE_MESSAGE = "Owner names"
private const val ACTIVITY_SEND_FAILURE_MESSAGE = "Fridge activity message could not be sent"
private const val FRIDGE_SYNC_FAILURE_MESSAGE = "Unable to observe confirmed fridge items"
private const val PENDING_ACTIVITY_ID_SEPARATOR = ':'
private val SEARCH_DIACRITICS = Regex("\\p{M}+")

private fun String.withoutSearchDiacritics(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD).replace(SEARCH_DIACRITICS, "")

/** An item owner offered by the Owner filter; [pseudo] is null when the owner has none. */
data class OwnerOption(val id: String, val pseudo: String?)

enum class FridgeSortOrder {
  EXPIRATION_DATE,
  NAME,
}

internal data class FridgeScreenState(
    val uiState: FridgeUiState,
    val visibleItems: List<Item> = emptyList(),
    val sortOrder: FridgeSortOrder = FridgeSortOrder.EXPIRATION_DATE,
    val selectedCategory: ItemCategory? = null,
    val selectedOwnerId: String? = null,
    val nameQuery: String = "",
)

/**
 * Coordinates the fridge inventory and its presentation state.
 *
 * @param chatRepository Optional repository used to post confirmed shared-item activity.
 * @param activitySenderName Name displayed for activity messages sent by the current user.
 * @param pendingActivityStore Optional durable queue replayed after process restarts. A null store
 *   disables badge replay; it does not change normal status updates.
 * @param categorySuggester Offline lookup for names typed when creating an item.
 */
class FridgeViewModel(
    private val itemRepository: ItemRepository,
    private val refusalExplainer: RefusedWriteExplainer,
    private val userId: String,
    private val householdId: String,
    foodImageSelector: FoodImageSelector,
    private val barcodeScanner: BarcodeScanner,
    private val productCatalogRepository: ProductCatalogRepository,
    photoStorage: PersonalPhotoRepository? = null,
    photoFiles: PersonalPhotoFiles? = null,
    private val expirationPreferences: ExpirationPreferencesProvider,
    pseudoRepository: PseudoRepository,
    private val fridgeType: FridgeType,
    private val today: () -> LocalDate = { LocalDate.now() },
    memberNameRepository: MemberNameRepository,
    currentUserDisplayName: String?,
    private val chatRepository: ChatRepository? = null,
    private val activitySenderName: String = currentUserDisplayName.orEmpty(),
    private val pendingActivityStore: PendingFridgeActivityStore? = null,
    private val photoCache: FridgeImageCacheSession? = null,
    private val categorySuggester: CategorySuggester = CategorySuggester { null },
    private val foodDefaults: FoodDefaults? = null,
) : ViewModel() {
  private val supportsSharing = fridgeType == FridgeType.SHARED
  private val ownerNames =
      FridgeOwnerNames(
          memberNameRepository,
          pseudoRepository,
          householdId,
          userId,
          fridgeType,
          currentUserDisplayName,
          viewModelScope,
          { failure, cause -> Log.w(TAG, "$OWNER_NAMES_FAILURE_MESSAGE: $failure", cause) })
  private val mutableUiState =
      MutableStateFlow(
          FridgeUiState(
              fridgeType = fridgeType,
              isLoading = true,
              showSharingSelector = supportsSharing,
              currentUserId = userId,
              ownerNames = ownerNames.names.value))
  val personalPhotos =
      if (photoStorage != null && photoFiles != null)
          PersonalPhotoController(
              itemRepository, photoStorage, photoFiles, viewModelScope, photoCache)
      else null

  private val itemCreation =
      ItemCreationCoordinator(
          itemRepository,
          foodImageSelector,
          personalPhotos,
          viewModelScope,
          ::reportCreationFailure)

  val uiState = mutableUiState.asStateFlow()

  /** The user's "expiring soon" window; the default until their preferences load. */
  private val soonThresholdDays: Flow<Long> =
      expirationPreferences
          .observe(userId)
          .map { it.soonDays.toLong() }
          .onStart { emit(ExpirationDates.SOON_THRESHOLD_DAYS) }
          .distinctUntilChanged()

  /**
   * How close each loaded item, by id, is to its expiration date, according to the user's window.
   * The screen only displays it. It is worked out when the items or the window change, so it is not
   * refreshed by the day changing while the screen stays open.
   */
  val expiryStatuses: StateFlow<Map<String, ExpiryStatus>> =
      combine(mutableUiState.map { it.items }.distinctUntilChanged(), soonThresholdDays) {
              items,
              soonDays ->
            ExpiryStatuses.of(items, today(), soonDays)
          }
          .stateIn(
              viewModelScope, SharingStarted.WhileSubscribed(STATE_STOP_TIMEOUT_MILLIS), emptyMap())

  private val deletionOperations = mutableMapOf<String, Any>()
  private val confirmationHandlers = mutableMapOf<Any, DisposableHandle?>()
  private val latestStatusWrites = mutableMapOf<String, Any>()
  private val pendingActivityDispatches = mutableSetOf<String>()
  // Activities whose status write was issued by this ViewModel: their own confirmation handler
  // publishes or drops them, so replay must not touch them while the write is in flight. Once the
  // handler is done the claim is released, so one that failed transiently is retried by the replay
  // of the next sync snapshot, such as the one a reconnect emits.
  private val inFlightActivityIds = mutableSetOf<String>()
  // Busy activities a sync snapshot had to skip. Each is replayed alone once it is free, so a
  // transient failure is retried even when the reconnect snapshot came during the send. Only a
  // snapshot records a skip, so retries never schedule each other.
  private val skippedActivityIds = mutableSetOf<String>()
  private var latestSync: FridgeSyncSnapshot? = null
  /** Pending write badges observed by the visible fridge cards. */
  val pendingItemIndicators = PendingIndicators(viewModelScope, SystemClock::elapsedRealtime)
  private var barcodeDialogGeneration = 0L
  private var barcodeScanJob: Job? = null

  private val sortOrderState = MutableStateFlow(FridgeSortOrder.EXPIRATION_DATE)
  private val categoryFilterState = MutableStateFlow<ItemCategory?>(null)
  private val ownerFilterState = MutableStateFlow<String?>(null)
  private val nameQueryState = MutableStateFlow("")

  val sortOrder: StateFlow<FridgeSortOrder> = sortOrderState
  val selectedCategory: StateFlow<ItemCategory?> = categoryFilterState
  val selectedOwnerId: StateFlow<String?> = ownerFilterState

  /** The owners of the loaded items, with the pseudo to show for each. */
  val ownerOptions: StateFlow<List<OwnerOption>> =
      mutableUiState
          .map { state ->
            state.items
                .map(Item::ownerId)
                .filter(String::isNotBlank)
                .toSortedSet()
                .map { OwnerOption(it, state.ownerNameFor(it)) }
                .sortedWith(
                    compareBy<OwnerOption> { it.pseudo == null }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.pseudo ?: it.id })
          }
          .distinctUntilChanged()
          .stateIn(
              viewModelScope,
              SharingStarted.WhileSubscribed(STATE_STOP_TIMEOUT_MILLIS),
              emptyList())

  internal val screenState: StateFlow<FridgeScreenState> =
      combine(
              mutableUiState,
              sortOrderState,
              categoryFilterState,
              ownerFilterState,
              nameQueryState,
          ) { state, sortOrder, category, ownerId, nameQuery ->
            val query = nameQuery.trim().withoutSearchDiacritics()
            val filteredItems =
                state.items.filter { item ->
                  item.status == ItemStatus.ACTIVE &&
                      // An item without a category only shows under "All".
                      (category == null || item.category == category) &&
                      (ownerId == null || item.ownerId == ownerId) &&
                      (query.isEmpty() ||
                          item.name.withoutSearchDiacritics().contains(query, ignoreCase = true))
                }

            val visibleItems =
                when (sortOrder) {
                  FridgeSortOrder.EXPIRATION_DATE ->
                      filteredItems.sortedWith(
                          compareBy<Item> { it.expirationDate == null }
                              .thenBy { it.expirationDate })
                  FridgeSortOrder.NAME ->
                      filteredItems.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                }
            FridgeScreenState(state, visibleItems, sortOrder, category, ownerId, nameQuery)
          }
          .stateIn(viewModelScope, SharingStarted.Eagerly, FridgeScreenState(uiState.value))

  val visibleItems: StateFlow<List<Item>> =
      screenState
          .map { it.visibleItems }
          .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  init {
    require(userId.isNotBlank()) { "A real user ID is required" }
    require(householdId.isNotBlank()) { "A household ID is required" }
    viewModelScope.launch {
      ownerNames.names.collect { names -> mutableUiState.update { it.copy(ownerNames = names) } }
    }
    observeFridgeSync()
    viewModelScope.launch {
      try {
        itemRepository.getFridgeItems(householdId, userId).collect { items ->
          mutableUiState.update { state ->
            val pending = state.pendingRemovalItem
            val stale =
                !state.isDeleting && pending != null && activeItem(items, pending.id) == null
            state.copy(
                items = items,
                pendingDeletionIds =
                    state.pendingDeletionIds.intersect(items.map { it.id }.toSet()),
                isLoading = false,
                loadFailed = false,
                pendingRemovalItem = if (stale) null else pending,
                removalFailed = if (stale) false else state.removalFailed)
          }
        }
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: FridgeAccessDeniedException) {
        mutableUiState.update {
          it.copy(
              items = emptyList(),
              isLoading = false,
              loadFailed = true,
              pendingRemovalItem = null,
              pendingDeletionIds = emptySet(),
              removalFailed = false)
        }
        photoCache?.revoke()
      } catch (exception: Exception) {
        mutableUiState.update { it.copy(isLoading = false, loadFailed = true) }
      }
    }
  }

  /**
   * Replays queued activities from server-confirmed state on every sync snapshot. Items and their
   * confirmation come from the same snapshot, so a rejected write is never read as confirmed.
   */
  private fun observeFridgeSync() {
    viewModelScope.launch {
      try {
        itemRepository.observeFridgeSync(householdId, userId).collect { sync ->
          latestSync = sync
          pendingItemIndicators.update(sync.pendingWriteIds)
          viewModelScope.launch { flushPendingActivities() }
        }
      } catch (exception: CancellationException) {
        throw exception
      } catch (exception: Exception) {
        Log.w(TAG, FRIDGE_SYNC_FAILURE_MESSAGE, exception)
        pendingItemIndicators.update(emptySet())
      }
    }
  }

  fun requestRemoval(itemId: String) {
    val state = uiState.value
    if (state.isDeleting ||
        state.isSaving ||
        state.isAddItemDialogOpen ||
        state.pendingRemovalItem != null ||
        itemId in state.pendingDeletionIds ||
        itemId in state.pendingStatusIds ||
        itemId.isBlank())
        return
    val item = activeItem(state.items, itemId) ?: return
    mutableUiState.update { it.copy(pendingRemovalItem = item, removalFailed = false) }
  }

  fun cancelRemoval() {
    if (uiState.value.isDeleting) return
    mutableUiState.update { it.copy(pendingRemovalItem = null, removalFailed = false) }
  }

  fun confirmRemoval() {
    val state = uiState.value
    if (state.isDeleting) return
    val item = state.pendingRemovalItem ?: return
    if (item.id in state.pendingDeletionIds) return
    val operation = Any().also { deletionOperations[item.id] = it }
    // Register before submission: a local snapshot can arrive before Queued is returned.
    mutableUiState.update {
      it.copy(
          isDeleting = true,
          removalFailed = false,
          pendingDeletionIds = it.pendingDeletionIds + item.id)
    }
    viewModelScope.launch {
      try {
        if (activeItem(uiState.value.items, item.id) == null) {
          releaseDeletion(item.id, operation, failed = false)
          mutableUiState.update { it.copy(pendingRemovalItem = null) }
          return@launch
        }
        val current = activeItem(uiState.value.items, item.id) ?: item
        personalPhotos?.prepareRemoval(current)
        // A photo still waiting for the add of this item would outlive it in Storage.
        itemCreation.cancelFollowUp(item.id)
        when (val write = itemRepository.deleteItemQueued(item.id)) {
          is ItemWrite.Rejected -> {
            if (write.cause is CancellationException) throw write.cause
            releaseDeletion(item.id, operation, failed = true)
          }
          is ItemWrite.Queued -> {
            mutableUiState.update {
              it.copy(pendingRemovalItem = null, isDeleting = false, removalFailed = false)
            }
            trackConfirmation(
                write, onComplete = { deletionOperations.remove(item.id, operation) }) {
                  if (deletionOperations.remove(item.id, operation)) {
                    mutableUiState.update {
                      it.copy(
                          pendingDeletionIds = it.pendingDeletionIds - item.id,
                          removalSyncError = FridgeRemovalSyncError(item.name))
                    }
                  }
                }
          }
        }
      } catch (exception: CancellationException) {
        releaseDeletion(item.id, operation, failed = false)
        throw exception
      } catch (exception: Exception) {
        releaseDeletion(item.id, operation, failed = true)
      }
    }
  }

  private fun activeItem(items: List<Item>, itemId: String): Item? =
      items.firstOrNull {
        it.id == itemId && it.householdId == householdId && it.status == ItemStatus.ACTIVE
      }

  private fun releaseDeletion(itemId: String, operation: Any, failed: Boolean) {
    if (!deletionOperations.remove(itemId, operation)) return
    mutableUiState.update {
      it.copy(
          isDeleting = false,
          removalFailed = failed,
          pendingDeletionIds = it.pendingDeletionIds - itemId)
    }
  }

  fun dismissRemovalSyncError(error: FridgeRemovalSyncError) {
    mutableUiState.update {
      if (it.removalSyncError === error) it.copy(removalSyncError = null) else it
    }
  }

  fun setSortOrder(sortOrder: FridgeSortOrder) {
    sortOrderState.value = sortOrder
  }

  fun setItemStatus(itemId: String, status: ItemStatus) {
    val state = uiState.value
    if (status == ItemStatus.ACTIVE ||
        state.isSaving ||
        state.isDeleting ||
        state.isAddItemDialogOpen ||
        state.pendingRemovalItem != null ||
        itemId in state.pendingDeletionIds ||
        itemId in state.pendingStatusIds)
        return
    val item =
        state.items.firstOrNull {
          it.id == itemId && it.householdId == householdId && it.status == ItemStatus.ACTIVE
        } ?: return
    // Invalidate older confirmations as soon as this action is accepted, before launching it.
    val operation = Any()
    latestStatusWrites[itemId] = operation
    mutableUiState.update { it.copy(pendingStatusIds = it.pendingStatusIds + itemId) }
    val pendingActivity = pendingActivity(itemId, item.name, status, item.sharing)
    // Claimed before anything is persisted so a concurrent replay never drops this entry.
    pendingActivity?.let { inFlightActivityIds += it.id }
    var confirmationTracked = false
    viewModelScope.launch {
      try {
        if (uiState.value.items.none {
          it.id == itemId && it.householdId == householdId && it.status == ItemStatus.ACTIVE
        })
            return@launch
        pendingActivity?.let { persistPendingActivity(it) }
        when (val write = itemRepository.setItemStatus(itemId, status)) {
          is ItemWrite.Rejected -> {
            if (write.cause is CancellationException) throw write.cause
            pendingActivity?.let { removePendingActivity(it) }
            reportStatusError(item.name)
          }
          is ItemWrite.Queued -> {
            confirmationTracked = true
            trackConfirmation(
                write,
                onComplete = {
                  pendingActivity?.let {
                    inFlightActivityIds -= it.id
                    replayIfSkipped(it.id)
                  }
                },
                onFailure = {
                  viewModelScope.launch { pendingActivity?.let { removePendingActivity(it) } }
                  explainRefusal(itemId, item.name, RefusedWrite.STATUS) {
                    latestStatusWrites[itemId] === operation
                  }
                },
                onSuccess = {
                  if (latestStatusWrites[itemId] === operation) postActivity(itemId, status)
                })
          }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        pendingActivity?.let { removePendingActivity(it) }
        reportStatusError(item.name)
      } finally {
        if (!confirmationTracked) pendingActivity?.let { inFlightActivityIds -= it.id }
        mutableUiState.update { it.copy(pendingStatusIds = it.pendingStatusIds - itemId) }
      }
    }
  }

  /**
   * Publishes a confirmed action. A transient send failure keeps its entry, which the next sync
   * snapshot's replay retries.
   */
  private suspend fun postActivity(itemId: String, status: ItemStatus) {
    if (chatRepository == null) return
    val item =
        uiState.value.items.firstOrNull { it.id == itemId && it.householdId == householdId }
            ?: run {
              removePendingActivity(buildPendingActivity(itemId, "", status))
              return
            }
    if (fridgeType != FridgeType.SHARED) return
    val expectedStatus = if (status == ItemStatus.EATEN) ItemStatus.EATEN else ItemStatus.DISCARDED
    if (item.status != expectedStatus || item.sharing != ItemSharing.SHARED) {
      removePendingActivity(buildPendingActivity(itemId, item.name, status))
      return
    }
    val pending = pendingActivity(itemId, item.name, status, item.sharing) ?: return
    sendPendingActivity(pending, item.name)
  }

  private fun pendingActivity(
      itemId: String,
      itemName: String,
      status: ItemStatus,
      sharing: ItemSharing,
  ): PendingFridgeActivity? {
    if (fridgeType != FridgeType.SHARED ||
        sharing != ItemSharing.SHARED ||
        itemId.isBlank() ||
        itemName.isBlank()) {
      return null
    }
    return buildPendingActivity(itemId, itemName.trim(), status)
  }

  private fun buildPendingActivity(
      itemId: String,
      itemName: String,
      status: ItemStatus,
  ): PendingFridgeActivity {
    val type = if (status == ItemStatus.EATEN) MessageType.EATEN else MessageType.THROWN
    return PendingFridgeActivity(
        id = "$itemId$PENDING_ACTIVITY_ID_SEPARATOR${type.name}",
        householdId = householdId,
        userId = userId,
        type = type,
        itemName = itemName,
    )
  }

  private suspend fun persistPendingActivity(activity: PendingFridgeActivity) {
    val store = pendingActivityStore ?: return
    try {
      store.save(activity)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, "Unable to persist pending fridge activity", failure)
    }
  }

  private suspend fun removePendingActivity(activity: PendingFridgeActivity) {
    val store = pendingActivityStore ?: return
    try {
      store.remove(activity)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, "Unable to remove pending fridge activity", failure)
    }
  }

  /**
   * Replays the queued activities against the latest snapshot, or only the one with [onlyId]. A
   * full replay records the busy activities it skips; a single retry leaves a busy one to the send
   * that holds it.
   */
  private suspend fun flushPendingActivities(onlyId: String? = null) {
    val store = pendingActivityStore ?: return
    if (fridgeType != FridgeType.SHARED) return
    val sync = latestSync ?: return
    try {
      store.list(householdId, userId).forEach { activity ->
        when {
          onlyId != null && activity.id != onlyId -> Unit
          !isActivityBusy(activity.id) -> replayPendingActivity(activity, sync)
          onlyId == null -> skippedActivityIds += activity.id
        }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, "Unable to load pending fridge activities", failure)
    }
  }

  /** Whether a status write or a send of this ViewModel is still handling the activity. */
  private fun isActivityBusy(activityId: String) =
      activityId in inFlightActivityIds || activityId in pendingActivityDispatches

  /** Replays [activityId] alone once it is free, if a snapshot skipped it meanwhile. */
  private fun replayIfSkipped(activityId: String) {
    if (isActivityBusy(activityId) || !skippedActivityIds.remove(activityId)) return
    viewModelScope.launch { flushPendingActivities(onlyId = activityId) }
  }

  /**
   * Publishes [activity] only if [sync] shows its status confirmed by the server. An item whose
   * write is still unconfirmed keeps its entry; any other state means the action did not happen.
   */
  private suspend fun replayPendingActivity(
      activity: PendingFridgeActivity,
      sync: FridgeSyncSnapshot,
  ) {
    val itemId = activity.id.substringBefore(PENDING_ACTIVITY_ID_SEPARATOR)
    if (itemId in sync.pendingWriteIds) return
    val expectedStatus =
        when (activity.type) {
          MessageType.EATEN -> ItemStatus.EATEN
          MessageType.THROWN -> ItemStatus.DISCARDED
          else -> null
        }
    val item =
        expectedStatus?.let { status ->
          sync.confirmedItems.firstOrNull {
            it.id == itemId &&
                it.householdId == householdId &&
                it.status == status &&
                it.sharing == ItemSharing.SHARED
          }
        }
    if (item == null) {
      removePendingActivity(activity)
      return
    }
    sendPendingActivity(activity, item.name)
  }

  /** Sends [activity] and drops its entry, unless a transient failure keeps it for a retry. */
  private suspend fun sendPendingActivity(activity: PendingFridgeActivity, itemName: String) {
    val repository = chatRepository ?: return
    pendingActivityDispatches += activity.id
    try {
      // A null result is permanent: drop the entry. A thrown failure is transient: keep it.
      if (repository.sendActivity(
          activity.householdId,
          activity.userId,
          activitySenderName,
          activity.type,
          itemName,
          activityId = activity.id,
      ) == null) {
        Log.w(TAG, ACTIVITY_SEND_FAILURE_MESSAGE)
      }
      removePendingActivity(activity)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, ACTIVITY_SEND_FAILURE_MESSAGE, failure)
    } finally {
      pendingActivityDispatches -= activity.id
      replayIfSkipped(activity.id)
    }
  }

  private fun reportStatusError(name: String) {
    mutableUiState.update { it.copy(statusError = FridgeStatusError(name)) }
  }

  fun dismissStatusError(error: FridgeStatusError) {
    mutableUiState.update { if (it.statusError === error) it.copy(statusError = null) else it }
  }

  /** Shows only the items of [category], or every item when it is null ("All"). */
  fun setCategoryFilter(category: ItemCategory?) {
    categoryFilterState.value = category
  }

  fun setOwnerFilter(ownerId: String?) {
    ownerFilterState.value = ownerId.normalizedFilter()
  }

  /** Searches loaded active items by partial name, ignoring case and accents. */
  fun setNameQuery(query: String) {
    nameQueryState.value = query
  }

  /**
   * Opens the add-item form, unless another form or action is in progress.
   *
   * @param fromAddButton The option of the add button of the bottom bar that opens the form, the
   *   only way to add an item. [AddItemMethod.BARCODE] opens the barcode photo right away.
   */
  fun openAddItemDialog(fromAddButton: AddItemMethod) {
    if (uiState.value.isSaving ||
        uiState.value.isAddItemDialogOpen ||
        uiState.value.pendingRemovalItem != null ||
        uiState.value.isDeleting)
        return
    barcodeDialogGeneration++
    cancelBarcodeScan()
    mutableUiState.update {
      it.resetItemFields()
          .copy(
              isAddItemDialogOpen = true,
              addButtonMethod = fromAddButton,
              scanBarcodeOnOpen = fromAddButton == AddItemMethod.BARCODE,
              closeOnBarcodeCancel = fromAddButton == AddItemMethod.BARCODE,
              canChangeSharing = supportsSharing,
              editingItemId = null,
              isScanningBarcode = false,
              barcodeValue = null,
              barcodeScanFailed = false,
              barcodeLookupError = null,
              formError = null)
    }
  }

  /** Called by the add-item form once it opened the barcode photo asked by [openAddItemDialog]. */
  fun barcodeScanOpened() {
    mutableUiState.update { it.copy(scanBarcodeOnOpen = false) }
  }

  fun dismissAddItemDialog() {
    if (uiState.value.isSaving) return
    personalPhotos?.discardDraft()
    barcodeDialogGeneration++
    cancelBarcodeScan()
    mutableUiState.update {
      it.resetItemFields()
          .copy(
              isAddItemDialogOpen = false,
              editingItemId = null,
              isScanningBarcode = false,
              barcodeValue = null,
              barcodeScanFailed = false,
              barcodeLookupError = null,
              formError = null)
    }
  }

  /** Called once the app opened the fridge for [FridgeUiState.addButtonItemSaved]. */
  fun addButtonSaveHandled() {
    mutableUiState.update { it.copy(addButtonItemSaved = false) }
  }

  /**
   * Decodes an image and looks up its barcode in the product catalog.
   *
   * The caller receives the catalog result directly and decides how to apply any returned details
   * to its form. A scan that finds no barcode is reported as [Reason.INVALID_BARCODE]; unexpected
   * scanner failures use [Reason.SCANNER_FAILURE]. Coroutine cancellation is propagated.
   */
  suspend fun lookupProductFromImage(imageUri: String): ProductLookupResult {
    if (imageUri.isBlank()) return Failure(Reason.INVALID_BARCODE)
    val scanResult =
        try {
          barcodeScanner.scan(imageUri)
        } catch (exception: CancellationException) {
          throw exception
        } catch (exception: Exception) {
          return Failure(Reason.SCANNER_FAILURE)
        }
    return when (scanResult) {
      is BarcodeScanResult.Found -> lookupProductByBarcode(scanResult.value)
      BarcodeScanResult.NotFound -> Failure(Reason.INVALID_BARCODE)
    }
  }

  /**
   * Looks up [value] in the product catalog, trimmed; a blank one is reported as
   * [Reason.INVALID_BARCODE] without a lookup.
   */
  private suspend fun lookupProductByBarcode(value: String): ProductLookupResult {
    val barcode = value.trim()
    return if (barcode.isEmpty()) Failure(Reason.INVALID_BARCODE)
    else productCatalogRepository.lookupByBarcode(barcode)
  }

  /**
   * Suspends until the image is no longer needed; never detach this work from photo confirmation.
   */
  suspend fun confirmBarcodeImage(imageUri: String): Unit = fillFrom {
    lookupProductFromImage(imageUri)
  }

  /**
   * Looks up a barcode the camera read live and fills the form like [confirmBarcodeImage].
   *
   * @param value The barcode as read; a blank one is reported as [BarcodeLookupError.UNREADABLE].
   * @throws BarcodeLookupException When the lookup gives no usable product, so the scanner stays
   *   open with the error.
   */
  suspend fun confirmBarcodeValue(value: String): Unit = fillFrom { lookupProductByBarcode(value) }

  /** Fills the form from the product [lookup] finds, or throws its error. */
  private suspend fun fillFrom(lookup: suspend () -> ProductLookupResult): Unit = coroutineScope {
    val initial = uiState.value
    if (!initial.isAddItemDialogOpen ||
        initial.editingItemId != null ||
        initial.isSaving ||
        initial.isScanningBarcode) {
      throw CancellationException("Barcode confirmation is no longer available")
    }
    val generation = barcodeDialogGeneration
    val operation = currentCoroutineContext()[Job]
    barcodeScanJob = operation
    mutableUiState.update {
      it.copy(
          closeOnBarcodeCancel = false,
          isScanningBarcode = true,
          barcodeLookupError = null,
          barcodeScanFailed = false,
          barcodeValue = null)
    }
    try {
      val result =
          try {
            lookup()
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            Failure(Reason.NETWORK)
          }
      currentCoroutineContext().ensureActive()
      if (generation != barcodeDialogGeneration || !uiState.value.isAddItemDialogOpen) {
        throw CancellationException("The item form was closed")
      }
      val error =
          when (result) {
            is ProductLookupResult.Found -> {
              // The item schema has one editable name, so retain both catalog details there.
              val details =
                  listOfNotNull(result.product.name, result.product.brand)
                      .map(String::trim)
                      .filter(String::isNotEmpty)
                      .distinct()
              if (details.isEmpty()) {
                updateBarcodeScanState(generation) {
                  it.copy(barcodeValue = result.product.barcode)
                }
                BarcodeLookupError.NO_DETAILS
              } else {
                val name = details.joinToString(" — ").limitedTo(TextLimits.ITEM_NAME)
                updateBarcodeScanState(generation) {
                  val fillName = it.itemName == initial.itemName
                  it.copy(
                      itemName = if (fillName) name else it.itemName,
                      itemCategory =
                          if (fillName)
                              categorySuggester.suggestUnlessExplicit(
                                  details.first(), it.itemCategory, it.itemCategoryExplicit)
                          else it.itemCategory,
                      barcodeValue = result.product.barcode,
                      formError =
                          if (it.formError == FridgeFormError.NAME_REQUIRED) null else it.formError)
                }
                null
              }
            }
            ProductLookupResult.NotFound -> BarcodeLookupError.NOT_FOUND
            is Failure ->
                when (result.reason) {
                  Reason.INVALID_BARCODE -> BarcodeLookupError.UNREADABLE
                  Reason.SCANNER_FAILURE -> BarcodeLookupError.SCANNER_FAILED
                  else -> BarcodeLookupError.LOOKUP_FAILED
                }
          }
      if (error != null) {
        updateBarcodeScanState(generation) { it.copy(barcodeLookupError = error) }
        throw BarcodeLookupException(error)
      }
    } finally {
      updateBarcodeScanState(generation) { it.copy(isScanningBarcode = false) }
      if (barcodeScanJob === operation) barcodeScanJob = null
    }
  }

  fun scanBarcodeImage(imageUri: String) {
    val state = uiState.value
    if (!state.isAddItemDialogOpen ||
        state.editingItemId != null ||
        state.isSaving ||
        state.isScanningBarcode)
        return
    val generation = barcodeDialogGeneration
    mutableUiState.update {
      it.copy(isScanningBarcode = true, barcodeValue = null, barcodeScanFailed = false)
    }
    val scanJob =
        viewModelScope.launch(start = CoroutineStart.LAZY) {
          try {
            when (val result = barcodeScanner.scan(imageUri)) {
              is BarcodeScanResult.Found -> {
                val value = result.value.trim()
                updateBarcodeScanState(generation) {
                  it.copy(
                      isScanningBarcode = false,
                      barcodeValue = value.takeIf(String::isNotEmpty),
                      barcodeScanFailed = value.isEmpty())
                }
              }
              BarcodeScanResult.NotFound ->
                  updateBarcodeScanState(generation) {
                    it.copy(isScanningBarcode = false, barcodeScanFailed = true)
                  }
            }
          } catch (exception: CancellationException) {
            updateBarcodeScanState(generation) { it.copy(isScanningBarcode = false) }
            throw exception
          } catch (exception: Exception) {
            updateBarcodeScanState(generation) {
              it.copy(isScanningBarcode = false, barcodeValue = null, barcodeScanFailed = true)
            }
          } finally {
            if (barcodeScanJob === currentCoroutineContext()[Job]) barcodeScanJob = null
          }
        }
    barcodeScanJob = scanJob
    scanJob.start()
  }

  private fun cancelBarcodeScan() {
    barcodeScanJob?.cancel()
    barcodeScanJob = null
  }

  private fun updateBarcodeScanState(
      generation: Long,
      transform: (FridgeUiState) -> FridgeUiState,
  ) {
    if (barcodeDialogGeneration != generation) return
    mutableUiState.update { state ->
      if (state.isAddItemDialogOpen && state.editingItemId == null) transform(state) else state
    }
  }

  fun openEditItemDialog(itemId: String) {
    val state = uiState.value
    if (state.isSaving ||
        state.isAddItemDialogOpen ||
        state.pendingRemovalItem != null ||
        state.isDeleting ||
        itemId in state.pendingDeletionIds ||
        itemId in state.pendingStatusIds)
        return
    val item =
        state.items.firstOrNull {
          it.id == itemId && it.status == ItemStatus.ACTIVE && it.householdId == householdId
        } ?: return
    mutableUiState.update {
      it.copy(
          isAddItemDialogOpen = true,
          editingItemId = item.id,
          itemSharing = item.sharing,
          originalItemSharing = item.sharing,
          canChangeSharing = supportsSharing && item.ownerId == userId,
          itemName = item.name,
          originalItemName = item.name,
          itemQuantity = item.quantity.toString(),
          originalItemQuantity = item.quantity.toString(),
          itemCategory = item.category,
          itemCategoryExplicit = true,
          originalItemCategory = item.category,
          expirationDateInput = ExpirationDates.formatInput(item.expirationDate),
          originalExpirationDateInput = ExpirationDates.formatInput(item.expirationDate),
          formError = null)
    }
  }

  /** Updates the quantity, cut to [ItemQuantity.MAX_INPUT_LENGTH] characters. */
  fun updateQuantity(quantity: String) = updateDraft {
    it.copy(itemQuantity = quantity.limitedTo(ItemQuantity.MAX_INPUT_LENGTH), formError = null)
  }

  /** Updates the name, cut to [TextLimits.ITEM_NAME] characters so a paste cannot exceed it. */
  fun updateName(name: String) = updateDraft {
    val limitedName = name.limitedTo(TextLimits.ITEM_NAME)
    val category =
        if (it.editingItemId == null)
            categorySuggester.suggestUnlessExplicit(
                limitedName, it.itemCategory, it.itemCategoryExplicit)
        else it.itemCategory
    it.copy(itemName = limitedName, itemCategory = category, formError = null)
  }

  /** Picks the category of the item in the form; null is "No category". */
  fun updateCategory(category: ItemCategory?) = updateDraft {
    it.copy(itemCategory = category, itemCategoryExplicit = true, formError = null)
  }

  fun updateExpirationDate(date: String) = updateDraft {
    it.copy(expirationDateInput = date, formError = null)
  }

  fun updateSharing(sharing: ItemSharing) {
    val state = uiState.value
    if (!supportsSharing || !state.canChangeSharing) return
    val itemId = state.editingItemId
    if (itemId != null && activeItem(state.items, itemId)?.ownerId != userId) return
    updateDraft { it.copy(itemSharing = sharing, formError = null) }
  }

  private fun updateDraft(update: (FridgeUiState) -> FridgeUiState) {
    if (!uiState.value.isAddItemDialogOpen || uiState.value.isSaving) return
    mutableUiState.update(update)
  }

  fun saveItem() {
    if (personalPhotos?.draft?.value?.importing == true) return
    val state = uiState.value
    if (!state.isAddItemDialogOpen || state.isSaving || state.isScanningBarcode) return
    if (state.editingItemId != null) {
      submitEditForm(state, state.editingItemId)
      return
    }
    val name = state.itemName.trim()
    if (name.isEmpty()) {
      mutableUiState.update { it.copy(formError = FridgeFormError.NAME_REQUIRED) }
      return
    }
    validateItemTexts(name)?.let { error ->
      mutableUiState.update { it.copy(formError = error) }
      return
    }
    val expirationDate =
        when (val parsed = ExpirationDates.parse(state.expirationDateInput)) {
          ExpirationInput.Empty -> null
          is ExpirationInput.Valid -> parsed.date
          ExpirationInput.Invalid -> {
            mutableUiState.update { it.copy(formError = FridgeFormError.INVALID_EXPIRATION_DATE) }
            return
          }
        }
    val quantity = ItemQuantity.parse(state.itemQuantity)
    if (quantity == null) {
      mutableUiState.update { it.copy(formError = FridgeFormError.INVALID_QUANTITY) }
      return
    }
    val draftItem =
        Item(
            name = name,
            ownerId = userId,
            householdId = householdId,
            quantity = quantity,
            expirationDate = expirationDate ?: foodDefaults?.defaultExpirationDate(name, today()),
            category = state.itemCategory,
            sharing = if (supportsSharing) state.itemSharing else ItemSharing.PERSONAL)
    if (itemCreation.submit(draftItem) is ItemAdd.Queued) closeFormAfterCreation()
    else mutableUiState.update { it.copy(formError = FridgeFormError.SAVE_FAILED) }
  }

  /** The item is submitted: the form closes at once, and the snapshot shows the pending item. */
  private fun closeFormAfterCreation() {
    mutableUiState.update {
      it.resetItemFields()
          .copy(
              isAddItemDialogOpen = false,
              // Kept here, as the form may close while its host is being recreated.
              addButtonItemSaved = it.addButtonMethod != null,
              barcodeValue = null,
              barcodeScanFailed = false,
              formError = null)
    }
  }

  // Sends only the fields the user changed; nothing changed means nothing is sent.
  private fun submitEditForm(state: FridgeUiState, itemId: String) {
    when (val composition = ItemEditComposer.compose(state, supportsSharing)) {
      is EditComposition.Invalid -> mutableUiState.update { it.copy(formError = composition.error) }
      EditComposition.NoChange ->
          mutableUiState.update {
            it.resetItemFields().copy(isAddItemDialogOpen = false, editingItemId = null)
          }
      is EditComposition.Ready -> saveEdit(itemId, composition.edit)
    }
  }

  private fun saveEdit(itemId: String, edit: ItemEdit) {
    val state = uiState.value
    val item = activeItem(state.items, itemId)
    if (itemId in state.pendingDeletionIds ||
        item == null ||
        (edit.sharing is FieldEdit.Changed && (!supportsSharing || item.ownerId != userId))) {
      mutableUiState.update { it.copy(formError = FridgeFormError.SAVE_FAILED) }
      return
    }
    val editedItemName = (edit.name as? FieldEdit.Changed)?.value ?: item.name
    mutableUiState.update { it.copy(isSaving = true, formError = null) }
    viewModelScope.launch {
      try {
        if (edit.sharing is FieldEdit.Changed &&
            activeItem(uiState.value.items, itemId)?.ownerId != userId) {
          mutableUiState.update {
            it.copy(isSaving = false, formError = FridgeFormError.SAVE_FAILED)
          }
          return@launch
        }
        when (val write = itemRepository.updateItem(itemId, edit)) {
          is ItemWrite.Rejected -> {
            if (write.cause is CancellationException) throw write.cause
            mutableUiState.update {
              it.copy(isSaving = false, formError = FridgeFormError.SAVE_FAILED)
            }
          }
          is ItemWrite.Queued -> {
            // Snapshots own local application and rollback; submission is not server approval.
            mutableUiState.update {
              it.resetItemFields()
                  .copy(isSaving = false, isAddItemDialogOpen = false, editingItemId = null)
            }
            trackConfirmation(write) { explainRefusal(itemId, editedItemName, RefusedWrite.EDIT) }
          }
        }
      } catch (cancelled: CancellationException) {
        mutableUiState.update { it.copy(isSaving = false) }
        throw cancelled
      } catch (_: Exception) {
        mutableUiState.update { it.copy(isSaving = false, formError = FridgeFormError.SAVE_FAILED) }
      }
    }
  }

  // Observe each queued write independently without a waiting job while offline.
  private fun trackConfirmation(
      write: ItemWrite.Queued,
      onComplete: () -> Unit = {},
      onSuccess: suspend () -> Unit = {},
      onFailure: () -> Unit,
  ) {
    val operation = Any()
    confirmationHandlers[operation] = null
    val handler =
        write.confirmation.invokeOnCompletion { cause ->
          viewModelScope.launch {
            confirmationHandlers.remove(operation)?.dispose()
            if (cause !is CancellationException) {
              val result =
                  try {
                    write.confirmation.await()
                  } catch (cancelled: CancellationException) {
                    throw cancelled
                  } catch (_: Exception) {
                    null
                  }
              if (result == null || result.isFailure) {
                onFailure()
              } else {
                onSuccess()
              }
            }
            onComplete()
          }
        }
    if (operation in confirmationHandlers) confirmationHandlers[operation] = handler
    else handler.dispose()
  }

  override fun onCleared() {
    personalPhotos?.discardDraft()
    barcodeDialogGeneration++
    cancelBarcodeScan()
    confirmationHandlers.values.forEach { it?.dispose() }
    confirmationHandlers.clear()
    latestStatusWrites.clear()
    barcodeScanner.close()
    mutableUiState.update { it.copy(pendingStatusIds = emptySet()) }
  }

  // Several adds can be refused together on reconnection: their names share one notice, kept apart
  // from the edit notice, so a later refusal never replaces the explanation of an earlier one.
  private fun reportCreationFailure(name: String) {
    mutableUiState.update { state ->
      val names =
          listOfNotNull(state.creationSyncError?.itemNames, name).joinToString(ITEM_NAME_SEPARATOR)
      state.copy(creationSyncError = FridgeCreationSyncError(names))
    }
  }

  fun dismissCreationSyncError(error: FridgeCreationSyncError) {
    mutableUiState.update {
      if (it.creationSyncError === error) it.copy(creationSyncError = null) else it
    }
  }

  // The read that names the reason runs once, off the main flow, so the revert is never delayed.
  private fun explainRefusal(
      itemId: String,
      name: String,
      write: RefusedWrite,
      isStillCurrent: () -> Boolean = { true },
  ) {
    if (!isStillCurrent()) return
    viewModelScope.launch {
      val reason = refusalExplainer.explain(itemId, write)
      if (isStillCurrent()) {
        mutableUiState.update {
          it.copy(refusalNotices = it.refusalNotices.withRefusal(reason, itemId, name))
        }
      }
    }
  }

  /** Removes [notice] once it was shown; a notice that was replaced meanwhile is left alone. */
  fun dismissRefusalNotice(notice: FridgeRefusalNotice) {
    mutableUiState.update {
      it.copy(refusalNotices = it.refusalNotices.filterNot { n -> n === notice })
    }
  }

  private fun String?.normalizedFilter(): String? = this?.trim()?.takeIf(String::isNotEmpty)
}
