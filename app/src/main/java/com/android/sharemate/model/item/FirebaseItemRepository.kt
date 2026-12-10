// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.WRITE_CANCELLED_MESSAGE
import com.android.sharemate.model.serverConfirmation
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.text.exceeds
import com.android.sharemate.notifications.push.CurrentUserIdProvider
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Filter
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await

/**
 * Firestore-backed [ItemRepository].
 *
 * Every user write of an item carries its author and the server time (policy 2.2). [currentUser]
 * tells who is signed in; with nobody signed in a write is [ItemWrite.Rejected] before anything is
 * sent.
 */
class FirebaseItemRepository(
    private val firestore: FirebaseFirestore,
    private val currentUser: CurrentUserIdProvider
) : ItemRepository {

  private val items
    get() = firestore.collection(FirestoreCollections.ITEMS)

  override fun getFridgeItems(householdId: String, userId: String): Flow<List<Item>> =
      if (householdId.isBlank() || userId.isBlank()) {
        flowOf(emptyList())
      } else {
        observe(fridgeQuery(householdId, userId)).catch { error ->
          if (error is FirebaseFirestoreException &&
              error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            throw FridgeAccessDeniedException(error)
          }
          throw error
        }
      }

  override fun observeFridgeSync(householdId: String, userId: String): Flow<FridgeSyncSnapshot> =
      if (householdId.isBlank() || userId.isBlank()) {
        flowOf(FridgeSyncSnapshot(emptyList(), emptySet()))
      } else {
        callbackFlow {
              val registration =
                  fridgeQuery(householdId, userId).addSnapshotListener(MetadataChanges.INCLUDE) {
                      snapshot,
                      error ->
                    if (error != null) {
                      close(error)
                      return@addSnapshotListener
                    }
                    // Status and confirmation come from the same snapshot, so a rejected write can
                    // never be seen as confirmed with the locally applied status.
                    val (pending, confirmed) =
                        snapshot?.documents.orEmpty().partition { it.metadata.hasPendingWrites() }
                    trySend(
                        FridgeSyncSnapshot(
                            confirmedItems = confirmed.mapNotNull { it.toItemOrNull() },
                            pendingWriteIds = pending.map { it.id }.toSet(),
                            isFromCache = snapshot?.metadata?.isFromCache ?: false))
                  }
              awaitClose { registration.remove() }
            }
            .distinctUntilChanged()
      }

  override suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item> {
    if (householdId.isBlank() || userId.isBlank()) return emptyList()
    return fridgeQuery(householdId, userId).get(Source.SERVER).await().documents.mapNotNull {
      it.toItemOrNull()
    }
  }

  // Rules require both the household and the shared-or-owned visibility constraint.
  private fun fridgeQuery(householdId: String, userId: String): Query =
      items.where(
          Filter.and(
              Filter.equalTo(ItemFields.HOUSEHOLD_ID, householdId),
              Filter.or(
                  Filter.equalTo(ItemFields.SHARING, ItemSharing.SHARED.name),
                  Filter.equalTo(ItemFields.OWNER_ID, userId))))

  override fun addItem(item: Item): ItemAdd {
    invalidFields(item.name, item.quantity)?.let {
      return ItemAdd.Rejected(it)
    }
    if (item.ownerId.isBlank()) return ItemAdd.Rejected(IllegalArgumentException(OWNER_REQUIRED))
    return try {
      val document = items.document()
      val savedItem = item.copy(id = document.id, name = item.name.trim())
      val data = newItemData(savedItem, requireUserId())
      when (val write = submit(document.id) { document.set(data) }) {
        is ItemWrite.Queued -> ItemAdd.Queued(document.id, write.confirmation)
        is ItemWrite.Rejected -> ItemAdd.Rejected(write.cause)
      }
    } catch (failure: Exception) {
      ItemAdd.Rejected(failure)
    }
  }

  override fun addItems(submission: InventorySubmission): ItemWrite =
      submit(submission.id) {
        require(!submission.draft) { "A retained draft must be validated before submission" }
        val batch = firestore.batch()
        val userId = requireUserId()
        submission.items.forEachIndexed { index, row ->
          val item =
              Item(
                  id = submission.itemId(index),
                  name = row.name,
                  quantity = row.quantity,
                  category = row.category,
                  expirationDate = row.expirationDate,
                  ownerId = submission.ownerId,
                  householdId = submission.householdId,
                  sharing = submission.sharing,
                  status = ItemStatus.ACTIVE)
          batch.set(items.document(item.id), newItemData(item, userId))
        }
        batch.set(submissionDocument(submission.ownerId, submission.id), submission.markerData())
        batch.commit()
      }

  private fun InventorySubmission.markerData() =
      mapOf(
          InventorySubmissionFields.ID to id,
          InventorySubmissionFields.OWNER to ownerId,
          InventorySubmissionFields.HOUSEHOLD to householdId,
          InventorySubmissionFields.ROWS to
              items.map { row ->
                mapOf(
                        InventorySubmissionFields.ID to row.id,
                        InventorySubmissionFields.NAME to row.name,
                        InventorySubmissionFields.QUANTITY to row.quantity.toLong(),
                        InventorySubmissionFields.PRICE to row.priceCents)
                    .let { fields ->
                      if (row.includedInExpense) fields
                      else fields + (InventorySubmissionFields.INCLUDED_IN_EXPENSE to false)
                    }
              })

  override fun observeSubmission(submission: InventorySubmission): Flow<InventorySubmissionStatus> =
      callbackFlow {
            val listener =
                submissionDocument(submission.ownerId, submission.id).addSnapshotListener(
                    MetadataChanges.INCLUDE) { snapshot, error ->
                      if (error != null) {
                        close(error)
                        return@addSnapshotListener
                      }
                      if (snapshot == null) return@addSnapshotListener
                      trySend(
                          when {
                            snapshot.metadata.isFromCache || snapshot.metadata.hasPendingWrites() ->
                                InventorySubmissionStatus.PENDING
                            snapshot.exists() && snapshot.data == submission.markerData() ->
                                InventorySubmissionStatus.CONFIRMED
                            snapshot.exists() -> {
                              close(IllegalStateException("Submission data does not match"))
                              return@addSnapshotListener
                            }
                            else -> InventorySubmissionStatus.MISSING
                          })
                    }
            awaitClose { listener.remove() }
          }
          .distinctUntilChanged()

  private fun submissionDocument(ownerId: String, submissionId: String) =
      firestore
          .collection(FirestoreCollections.USERS)
          .document(ownerId)
          .collection(InventorySubmissionFields.COLLECTION)
          .document(submissionId)

  override suspend fun updateItemImageIfAbsent(
      itemId: String,
      expectedName: String?,
      image: ItemImage
  ): ItemImageUpdateResult {
    if (itemId.isBlank() || '/' in itemId) {
      return ItemImageUpdateResult.Error(IllegalArgumentException("A document ID is required"))
    }
    return try {
      val document = items.document(itemId)
      firestore
          .runTransaction { transaction ->
            val snapshot = transaction.get(document)
            if (!snapshot.exists() ||
                (expectedName != null && snapshot.getString(ItemFields.NAME) != expectedName) ||
                snapshot.get(ItemFields.IMAGE) != null) {
              ItemImageUpdateResult.Ignored
            } else {
              transaction.update(document, ItemFields.IMAGE, image)
              ItemImageUpdateResult.Updated
            }
          }
          .await()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      ItemImageUpdateResult.Error(failure)
    }
  }

  override fun updateItem(itemId: String, edit: ItemEdit): ItemWrite {
    val failure = editRefusal(edit)
    if (failure != null) return ItemWrite.Rejected(failure)
    return submit(itemId) {
      items.document(itemId).update(changedFields(edit) + attributionFields(requireUserId()))
    }
  }

  /** Why [edit] must not be sent, or null. Only changed fields are checked (policy 2.3). */
  private fun editRefusal(edit: ItemEdit): Exception? {
    val name = (edit.name as? FieldEdit.Changed)?.value
    val quantity = (edit.quantity as? FieldEdit.Changed)?.value
    return when {
      edit.isEmpty -> IllegalArgumentException("An edit must change at least one field")
      name != null && name.isBlank() -> IllegalArgumentException("A name is required")
      name != null && !itemNameFits(name) -> IllegalArgumentException(NAME_TOO_LONG)
      quantity != null && quantity !in ItemQuantity.RANGE ->
          IllegalArgumentException(
              "A quantity from ${ItemQuantity.MIN} to ${ItemQuantity.MAX} is required")
      else -> null
    }
  }

  private fun changedFields(edit: ItemEdit): Map<String, Any?> {
    val fields = mutableMapOf<String, Any?>()
    (edit.name as? FieldEdit.Changed)?.let { fields[ItemFields.NAME] = it.value.trim() }
    (edit.quantity as? FieldEdit.Changed)?.let { fields[ItemFields.QUANTITY] = it.value }
    (edit.category as? FieldEdit.Changed)?.let { fields[ItemFields.CATEGORY] = it.value?.name }
    (edit.expirationDate as? FieldEdit.Changed)?.let {
      fields[ItemFields.EXPIRATION_DATE] = it.value
    }
    (edit.sharing as? FieldEdit.Changed)?.let {
      fields[ItemFields.SHARING] = it.value.name
      fields[ItemFields.LEGACY_SHARED] = FieldValue.delete()
    }
    return fields
  }

  override fun setItemStatus(itemId: String, status: ItemStatus): ItemWrite =
      submit(itemId) {
        items
            .document(itemId)
            .update(
                mapOf(
                    ItemFields.STATUS to status.name,
                    ItemFields.STATUS_CHANGED_AT to FieldValue.serverTimestamp()) +
                    attributionFields(requireUserId()))
      }

  override fun deleteItemQueued(itemId: String): ItemWrite =
      submit(itemId) { items.document(itemId).delete() }

  override suspend fun readItemFromServer(itemId: String): ItemServerRead =
      try {
        val snapshot = items.document(itemId).get(Source.SERVER).await()
        if (snapshot.exists()) ItemServerRead.Found(snapshot.itemStatusOrNull())
        else ItemServerRead.Missing
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: FirebaseFirestoreException) {
        // A missing item reads as "not found" (no error); a refused read is a personal item.
        if (failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED)
            ItemServerRead.AccessDenied
        else ItemServerRead.Failed(failure)
      } catch (failure: Exception) {
        ItemServerRead.Failed(failure)
      }

  /** The signed-in user's id; throws, so the write is rejected, when nobody is signed in. */
  private fun requireUserId(): String =
      currentUser.currentUserId()?.takeIf { it.isNotBlank() }
          ?: throw IllegalStateException(NOT_SIGNED_IN)

  private fun submit(itemId: String, write: () -> Task<Void>): ItemWrite {
    if (itemId.isBlank() || '/' in itemId) {
      return ItemWrite.Rejected(IllegalArgumentException("A document ID is required"))
    }
    return try {
      val task = write()
      if (task.isComplete && !task.isSuccessful) {
        ItemWrite.Rejected(task.exception ?: IllegalStateException(WRITE_CANCELLED_MESSAGE))
      } else {
        ItemWrite.Queued(task.serverConfirmation())
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      ItemWrite.Rejected(failure)
    }
  }

  private fun observe(query: Query): Flow<List<Item>> =
      callbackFlow {
            val registration =
                query.addSnapshotListener { snapshot, error ->
                  if (error != null) {
                    close(error)
                    return@addSnapshotListener
                  }
                  // `snapshot` is nullable in Firestore's callback (though never null when there is
                  // no error).
                  // `mapNotNull` converts each document to an Item and drops invalid ones
                  // (toItemOrNull() returns null when name or ownerId is missing/blank).
                  // `orEmpty()` turns a null result (null snapshot) into an empty list,
                  // so we always end up with a non-null List<Item>.
                  val parsed = snapshot?.documents?.mapNotNull { it.toItemOrNull() }.orEmpty()
                  trySend(parsed)
                }
            awaitClose { registration.remove() }
          }
          .distinctUntilChanged()
}

internal fun DocumentSnapshot.itemStatusOrNull(): ItemStatus? =
    ItemStatus.values().firstOrNull { it.name == get(ItemFields.STATUS) }

internal fun DocumentSnapshot.toItemOrNull(): Item? =
    try {
      val name = getString(ItemFields.NAME)?.takeIf { it.isNotBlank() }
      val ownerId = getString(ItemFields.OWNER_ID)?.takeIf { it.isNotBlank() }
      val quantity =
          when (val rawQuantity = get(ItemFields.QUANTITY)) {
            is Long -> rawQuantity.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
            is Int -> rawQuantity.takeIf { it > 0 }
            else -> null
          }
      val status = itemStatusOrNull()
      val householdId = getString(ItemFields.HOUSEHOLD_ID)?.takeIf { it.isNotBlank() }
      val sharing = ItemSharing.values().firstOrNull { it.name == get(ItemFields.SHARING) }
      // Items without a household predate the rule that every item belongs to one; they are
      // skipped rather than guessed at.
      if (name == null ||
          ownerId == null ||
          householdId == null ||
          quantity == null ||
          status == null ||
          sharing == null)
          null
      else
          Item(
              id = id,
              name = name,
              ownerId = ownerId,
              householdId = householdId,
              expirationDate = getTimestamp(ItemFields.EXPIRATION_DATE)?.toDate(),
              // Older items may hold free text; it is read as its category, never rewritten here.
              category = ItemCategory.fromStored(get(ItemFields.CATEGORY) as? String),
              image = getItemImageOrNull(),
              quantity = quantity,
              status = status,
              statusChangedAt = getEstimatedDate(ItemFields.STATUS_CHANGED_AT),
              lastEditedBy = getString(ItemFields.LAST_EDITED_BY)?.takeIf { it.isNotBlank() },
              lastEditedAt = getEstimatedDate(ItemFields.LAST_EDITED_AT),
              sharing = sharing)
    } catch (_: RuntimeException) {
      // A malformed document must not terminate a flow containing other valid items.
      null
    }

/** A timestamp field; one still pending on the server reads as the local estimate. */
private fun DocumentSnapshot.getEstimatedDate(field: String): Date? =
    getTimestamp(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()

private fun DocumentSnapshot.getItemImageOrNull(): ItemImage? {
  val values = get(ItemFields.IMAGE) as? Map<*, *> ?: return null
  val origin =
      (values[ItemImageFields.ORIGIN] as? String)?.let {
        runCatching { ItemImageOrigin.valueOf(it) }.getOrNull()
      } ?: return null
  val reference =
      (values[ItemImageFields.REFERENCE] as? String)?.takeIf { it.isNotBlank() } ?: return null

  return ItemImage(
      origin = origin,
      reference = reference,
      author = values.optionalImageString(ItemImageFields.AUTHOR),
      sourceName = values.optionalImageString(ItemImageFields.SOURCE_NAME),
      sourceUrl = values.optionalImageString(ItemImageFields.SOURCE_URL),
      title = values.optionalImageString(ItemImageFields.TITLE),
      license = values.optionalImageString(ItemImageFields.LICENSE),
      licenseUrl = values.optionalImageString(ItemImageFields.LICENSE_URL),
      licenseVersion = values.optionalImageString(ItemImageFields.LICENSE_VERSION),
      authorUrl = values.optionalImageString(ItemImageFields.AUTHOR_URL))
}

private fun Map<*, *>.optionalImageString(key: String): String? =
    (this[key] as? String)?.takeIf { it.isNotBlank() }

private const val NOT_SIGNED_IN = "A signed-in user is required"
private const val OWNER_REQUIRED = "An owner is required"
private const val NAME_TOO_LONG = "Name is too long"

/** Why [name] and [quantity] cannot be written to an item, or null when they can. */
private fun invalidFields(name: String, quantity: Int): IllegalArgumentException? =
    when {
      name.isBlank() || quantity !in ItemQuantity.RANGE ->
          IllegalArgumentException(
              "A name and a quantity from 1 to ${ItemQuantity.MAX} are required")
      !itemNameFits(name) -> IllegalArgumentException(NAME_TOO_LONG)
      else -> null
    }

/** The trimmed [name] is within [TextLimits.ITEM_NAME], as `firestore.rules` also requires. */
private fun itemNameFits(name: String): Boolean = !name.trim().exceeds(TextLimits.ITEM_NAME)

/** Fields of an item document in Firestore. */
internal object ItemFields {
  const val ID = "id"
  const val NAME = "name"
  const val OWNER_ID = "ownerId"
  const val HOUSEHOLD_ID = "householdId"
  const val QUANTITY = "quantity"
  const val EXPIRATION_DATE = "expirationDate"
  const val CATEGORY = "category"
  const val STATUS = "status"
  const val STATUS_CHANGED_AT = "statusChangedAt"
  const val LAST_EDITED_BY = "lastEditedBy"
  const val LAST_EDITED_AT = "lastEditedAt"
  const val SHARING = "sharing"
  const val LEGACY_SHARED = "shared"
  const val IMAGE = "image"
}

/** Fields of the nested image in an item document. */
internal object ItemImageFields {
  const val ORIGIN = "origin"
  const val REFERENCE = "reference"
  const val AUTHOR = "author"
  const val SOURCE_NAME = "sourceName"
  const val SOURCE_URL = "sourceUrl"
  const val TITLE = "title"
  const val LICENSE = "license"
  const val LICENSE_URL = "licenseUrl"
  const val LICENSE_VERSION = "licenseVersion"
  const val AUTHOR_URL = "authorUrl"
}
