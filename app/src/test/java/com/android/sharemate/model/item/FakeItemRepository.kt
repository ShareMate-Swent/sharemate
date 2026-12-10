// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class FakeItemRepository : ItemRepository {
  private val items = MutableStateFlow<List<Item>>(emptyList())
  private var nextId = 0
  val addedItems = mutableListOf<Item>()
  val requestedHouseholdIds = mutableListOf<String>()
  val requestedUserIds = mutableListOf<String>()
  var returnNullOnAdd = false
  var addFailure: Exception? = null
  var readFailure: Exception? = null
  var addConfirmation: CompletableDeferred<Result<Unit>>? = null
  val deletedItemIds = mutableListOf<String>()
  val queuedDeletionIds = mutableListOf<String>()
  var deleteConfirmation: CompletableDeferred<Result<Unit>>? = null
  var deleteException: Exception? = null
  var returnFalseOnDelete = false
  var deleteFailure: Exception? = null
  var deleteGate: CompletableDeferred<Unit>? = null
  var emitOnDelete = true
  val edits = mutableListOf<Pair<String, ItemEdit>>()
  var editFailure: Exception? = null
  var editException: Exception? = null
  var editConfirmation: CompletableDeferred<Result<Unit>>? = null
  val statusChanges = mutableListOf<Pair<String, ItemStatus>>()
  var statusFailure: Exception? = null
  var statusException: Exception? = null
  var statusConfirmation: CompletableDeferred<Result<Unit>>? = null
  val serverReadItemIds = mutableListOf<String>()

  /** What the next [readItemFromServer] reports; an item that was never deleted is readable. */
  var serverRead: ItemServerRead = ItemServerRead.Found(ItemStatus.ACTIVE)

  /** When set, the server read thrown as an exception instead of returning [serverRead]. */
  var serverReadException: Exception? = null

  /** What the server read reports for a given item, instead of [serverRead]. */
  val serverReadsById = mutableMapOf<String, ItemServerRead>()

  /** How long the server read takes, in coroutine time, before it answers. */
  var serverReadDelayMs = 0L

  /** When set, the server read waits for it, like a read that hangs offline. */
  var serverReadGate: CompletableDeferred<Unit>? = null
  var imageUpdateFailure: Exception? = null
  val imageUpdates = mutableListOf<Triple<String, String?, ItemImage>>()

  override fun addItems(submission: InventorySubmission): ItemWrite =
      error("Batch saves are not used in this test")

  override fun observeSubmission(
      submission: InventorySubmission
  ): kotlinx.coroutines.flow.Flow<InventorySubmissionStatus> =
      error("Submission observation is not used in this test")

  override suspend fun readItemFromServer(itemId: String): ItemServerRead {
    serverReadItemIds += itemId
    delay(serverReadDelayMs)
    serverReadGate?.await()
    serverReadException?.let { throw it }
    return serverReadsById[itemId] ?: serverRead
  }

  override suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item> =
      getFridgeItems(householdId, userId).first()

  /** Like the real repository: the household's SHARED items plus the user's own PERSONAL ones. */
  override fun getFridgeItems(householdId: String, userId: String): Flow<List<Item>> {
    requestedHouseholdIds += householdId
    requestedUserIds += userId
    readFailure?.let { failure ->
      return flow { throw failure }
    }
    return visibleItems(householdId, userId)
  }

  private fun visibleItems(householdId: String, userId: String): Flow<List<Item>> =
      items.map { current ->
        current.filter {
          it.householdId == householdId &&
              (it.sharing == ItemSharing.SHARED || it.ownerId == userId)
        }
      }

  /**
   * Atomic server view used by [observeFridgeSync]. When null, every visible item is reported as
   * confirmed, which matches an always-online backend.
   */
  val syncSnapshot = MutableStateFlow<FridgeSyncSnapshot?>(null)
  var syncFailure: Exception? = null

  /**
   * Publishes one snapshot in which [confirmed] are acknowledged and [pending] are not;
   * [isFromCache] is true for a snapshot served offline from the local cache.
   */
  fun emitSync(
      confirmed: List<Item>,
      pending: Set<String> = emptySet(),
      isFromCache: Boolean = false,
  ) {
    syncSnapshot.value = FridgeSyncSnapshot(confirmed, pending, isFromCache)
  }

  override fun observeFridgeSync(householdId: String, userId: String): Flow<FridgeSyncSnapshot> {
    syncFailure?.let { failure ->
      return flow { throw failure }
    }
    return combine(visibleItems(householdId, userId), syncSnapshot) { visible, override ->
          override ?: FridgeSyncSnapshot(visible, emptySet())
        }
        .distinctUntilChanged()
  }

  override fun addItem(item: Item): ItemAdd {
    addedItems += item
    addFailure?.let {
      return ItemAdd.Rejected(it)
    }
    if (returnNullOnAdd || item.name.isBlank() || item.ownerId.isBlank() || item.quantity <= 0)
        return ItemAdd.Rejected(IllegalArgumentException("Invalid item"))
    val itemId = "item-${++nextId}"
    items.value += item.copy(id = itemId)
    return ItemAdd.Queued(itemId, addConfirmation ?: CompletableDeferred(Result.success(Unit)))
  }

  override suspend fun updateItemImageIfAbsent(
      itemId: String,
      expectedName: String?,
      image: ItemImage
  ): ItemImageUpdateResult {
    imageUpdates += Triple(itemId, expectedName, image)
    if (itemId.isBlank() || '/' in itemId) {
      return ItemImageUpdateResult.Error(IllegalArgumentException("A document ID is required"))
    }
    imageUpdateFailure?.let {
      return ItemImageUpdateResult.Error(it)
    }
    var result: ItemImageUpdateResult = ItemImageUpdateResult.Ignored
    items.update { current ->
      result = ItemImageUpdateResult.Ignored
      current.map {
        if (it.id == itemId &&
            (expectedName == null || it.name == expectedName) &&
            it.image == null) {
          result = ItemImageUpdateResult.Updated
          it.copy(image = image)
        } else it
      }
    }
    return result
  }

  fun emitItems(updatedItems: List<Item>) {
    items.value = updatedItems
  }

  override fun updateItem(itemId: String, edit: ItemEdit): ItemWrite {
    edits += itemId to edit
    editException?.let { throw it }
    editFailure?.let {
      return ItemWrite.Rejected(it)
    }
    val name = (edit.name as? FieldEdit.Changed)?.value
    val quantity = (edit.quantity as? FieldEdit.Changed)?.value
    if (edit.isEmpty || name?.isBlank() == true || (quantity != null && quantity <= 0)) {
      return ItemWrite.Rejected(IllegalArgumentException("Name and positive quantity are required"))
    }
    return change(itemId, editConfirmation) {
      it.copy(
          name = name?.trim() ?: it.name,
          quantity = quantity ?: it.quantity,
          category = edit.category.valueOr(it.category),
          expirationDate = edit.expirationDate.valueOr(it.expirationDate),
          sharing = edit.sharing.valueOr(it.sharing))
    }
  }

  override fun setItemStatus(itemId: String, status: ItemStatus): ItemWrite {
    statusChanges += itemId to status
    statusException?.let { throw it }
    statusFailure?.let {
      return ItemWrite.Rejected(it)
    }
    return change(itemId, statusConfirmation) { it.copy(status = status) }
  }

  override fun deleteItemQueued(itemId: String): ItemWrite {
    deletedItemIds += itemId
    queuedDeletionIds += itemId
    deleteException?.let { throw it }
    if (itemId.isBlank() || '/' in itemId) {
      return ItemWrite.Rejected(IllegalArgumentException("A document ID is required"))
    }
    deleteFailure?.let {
      return ItemWrite.Rejected(it)
    }
    if (returnFalseOnDelete) return ItemWrite.Rejected(IllegalStateException("Delete failed"))
    if (emitOnDelete) items.value = items.value.filterNot { it.id == itemId }
    return ItemWrite.Queued(deleteConfirmation ?: CompletableDeferred(Result.success(Unit)))
  }

  private fun change(
      itemId: String,
      confirmation: CompletableDeferred<Result<Unit>>? = null,
      transform: (Item) -> Item
  ): ItemWrite {
    if (itemId.isBlank() || '/' in itemId) {
      return ItemWrite.Rejected(IllegalArgumentException("A document ID is required"))
    }
    if (items.value.none { it.id == itemId }) {
      return ItemWrite.Rejected(NoSuchElementException("Item not found: $itemId"))
    }
    items.value = items.value.map { if (it.id == itemId) transform(it) else it }
    return ItemWrite.Queued(confirmation ?: CompletableDeferred(Result.success(Unit)))
  }
}

private fun <T> FieldEdit<T>.valueOr(current: T): T =
    if (this is FieldEdit.Changed) value else current
