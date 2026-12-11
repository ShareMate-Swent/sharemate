// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** A server-confirmed rejection of the fridge query. Cached results may no longer be shown. */
class FridgeAccessDeniedException(cause: Throwable? = null) :
    Exception("Fridge access denied", cause)

/**
 * Operations available on items. In line with the architecture, this interface abstracts the data
 * source (Firestore).
 */
interface ItemRepository {

  /**
   * Reactive stream of the items of a household fridge that [userId] may see: every SHARED item of
   * the household plus the PERSONAL items owned by [userId]. The personal items of other members
   * are never returned. Blank arguments give an empty stream.
   *
   * The server only accepts this query from a current member of the household: it fails with a
   * [FridgeAccessDeniedException] for a user who left it or never belonged to it.
   */
  fun getFridgeItems(householdId: String, userId: String): Flow<List<Item>>

  /**
   * Reactive stream of the items of [getFridgeItems] split by server confirmation. Each emission is
   * built from a single snapshot, so an item's status and whether it is confirmed always agree.
   * Implementations without offline writes may keep the default, which reports every item as
   * confirmed.
   */
  fun observeFridgeSync(householdId: String, userId: String): Flow<FridgeSyncSnapshot> =
      getFridgeItems(householdId, userId).map { FridgeSyncSnapshot(it, emptySet()) }

  /**
   * Reads the same visible inventory as [getFridgeItems], requiring a server response without cache
   * fallback. Blank scope returns an empty list without reading. Offline, permission and other read
   * failures propagate; cancellation stops waiting. Locally pending writes may be overlaid on the
   * server result by the SDK. This does not change queued-write behavior.
   */
  suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item>

  /**
   * Adds a new item, returning after SDK submission, including offline. [Item.householdId] is
   * required; [Item.sharing] tells whether it is private to its owner or shared with the household.
   * The id is generated locally. An invalid item (blank name or owner, name too long, quantity
   * outside [ItemQuantity.RANGE]) is [ItemAdd.Rejected] before anything is submitted. Never retried
   * by the app: the id and the payload do not change, so a replay creates no second item.
   */
  fun addItem(item: Item): ItemAdd

  /**
   * Atomically creates the reviewed inventory rows and a private immutable submission marker.
   * Returns after SDK submission, including offline. Await Queued.confirmation for server success.
   * Reusing an acknowledged identity is rejected atomically instead of overwriting inventory.
   */
  fun addItems(submission: InventorySubmission): ItemWrite

  /** Observes a private marker across process restart without replaying any writes. */
  fun observeSubmission(submission: InventorySubmission): Flow<InventorySubmissionStatus>

  /**
   * Attaches [image] only if the item still exists, has no image and, when [expectedName] is not
   * null, its persisted name exactly matches [expectedName]. Checks and the image-only write are
   * atomic; image credits are included in [image]. For a lookup result, pass the saved name used
   * for the lookup, without normalizing it, so an image found for an old name is never put on a
   * renamed item. Pass null for a photo the user chose for this item: it follows the item id, so a
   * rename before the attachment does not discard it.
   *
   * Returns after server confirmation. This operation requires connectivity and is not queued
   * offline. Cancellation propagates but does not revoke a transaction already submitted to the
   * SDK.
   */
  suspend fun updateItemImageIfAbsent(
      itemId: String,
      expectedName: String?,
      image: ItemImage
  ): ItemImageUpdateResult

  /**
   * Atomically updates the changed fields in one `update()`; fields left unchanged in [edit] are
   * never written, so another member's change to them is kept. Only changed fields are validated.
   * An edit with no change is [ItemWrite.Rejected]: callers send nothing instead. Never transfers
   * ownership or household association, and never recreates a deleted item.
   */
  fun updateItem(itemId: String, edit: ItemEdit): ItemWrite

  /**
   * Changes lifecycle only. `firestore.rules` accept a status change only while the item is ACTIVE,
   * so an item that was consumed or discarded cannot be restored: the write is refused by the
   * server.
   */
  fun setItemStatus(itemId: String, status: ItemStatus): ItemWrite

  /**
   * Permanently deletes, returning after SDK submission even offline. Missing documents are an
   * idempotent delete.
   */
  fun deleteItemQueued(itemId: String): ItemWrite

  /**
   * Reads the item once from the server, never from the cache, to explain a refused write. It
   * reports every failure as [ItemServerRead.Failed] instead of throwing, and it does not retry.
   * The caller bounds its duration.
   */
  suspend fun readItemFromServer(itemId: String): ItemServerRead
}

/**
 * One fridge snapshot split by write state.
 *
 * @property confirmedItems Items whose current state the server has acknowledged.
 * @property pendingWriteIds Ids of the items that still have a local write the server has not
 *   confirmed; their state may still be rejected.
 * @property isFromCache Whether the snapshot was served from the local cache, which is what an
 *   offline listener sees. Implementations without a cache report false.
 */
data class FridgeSyncSnapshot(
    val confirmedItems: List<Item>,
    val pendingWriteIds: Set<String>,
    val isFromCache: Boolean = false,
)
