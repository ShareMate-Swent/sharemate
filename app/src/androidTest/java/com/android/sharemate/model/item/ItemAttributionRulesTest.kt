// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.utils.FirebaseEmulator
import com.android.sharemate.utils.emulatorItemRepository
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Longest wait for the emulator, in milliseconds, before a test gives up. */
private const val WAIT_MS = 20_000L

private const val OWNER_ALIAS = "attribution-owner"
private const val MEMBER_ALIAS = "attribution-member"
private const val ITEM_NAME = "Milk"
private const val OTHER_NAME = "Oat milk"
private const val LEGACY_ID = "legacy-without-attribution"
private const val PHOTO_REFERENCE = "content://photos/milk"

/**
 * A field the item model does not know, as other features or older apps may leave on a document.
 */
private const val UNKNOWN_FIELD = "extraMetadata"

/** How long the client stays offline between the edit and the reconnection, in milliseconds. */
private const val OFFLINE_PAUSE_MS = 1_000L

/** Smallest gap, in milliseconds, that proves the time is the sync time and not the tap time. */
private const val MIN_SYNC_GAP_MS = 900L

/** The two item documents of a batch whose second item carries the wrong author. */
private const val BATCH_FIRST_ID = "batch-first"
private const val BATCH_SECOND_ID = "batch-second"

/** A client time at the epoch, the oldest a client could send. */
private val EPOCH_TIME = Timestamp(0, 0)

/** A client time at the end of the range Firestore accepts (year 9999). */
private val LAST_TIME = Timestamp(253_402_300_799L, 0)

/** Values that are neither a string nor a timestamp, for the type checks of the two fields. */
private val NOT_A_STRING = listOf(1, true, Timestamp.now())
private val NOT_A_TIMESTAMP = listOf("yesterday", 1, true)

/**
 * Checks the attribution rule of `firestore.rules`: an item is created and edited with
 * `lastEditedBy` equal to the caller and `lastEditedAt` equal to the server time, except by the
 * image-only update. Each refused case is an otherwise complete, valid write with one wrong detail,
 * so the test fails if the rules refuse it for another reason. Each allowed case sits beside it.
 */
@RunWith(AndroidJUnit4::class)
class ItemAttributionRulesTest {
  private val firestore = FirebaseEmulator.firestore
  private val repository = emulatorItemRepository(firestore)
  private lateinit var ownerId: String
  private lateinit var memberId: String
  private lateinit var householdId: String

  @Before
  fun setUp() {
    await(firestore.enableNetwork())
    FirebaseEmulator.clear()
    memberId = FirebaseEmulator.signInAs(MEMBER_ALIAS)
    ownerId = FirebaseEmulator.signInAs(OWNER_ALIAS)
    val households = HouseholdRepositoryFirestore(firestore)
    val household = runBlocking { households.createHousehold("Home", ownerId) }
    householdId = household.id
    FirebaseEmulator.signInAs(MEMBER_ALIAS)
    runBlocking { households.joinHousehold(household.inviteCode, memberId) }
    FirebaseEmulator.signInAs(OWNER_ALIAS)
  }

  @After
  fun tearDown() {
    await(firestore.enableNetwork())
    await(firestore.waitForPendingWrites())
    FirebaseEmulator.clear()
  }

  @Test
  fun anItemIsCreatedWithTheCallersUidAndTheServerTime() {
    val id = await(items().add(newItemData(ownerId, attributionFields(ownerId)))).id

    val stored = await(document(id).get(Source.SERVER))
    assertEquals(ownerId, stored.getString(ItemFields.LAST_EDITED_BY))
    assertNotNull(stored.getTimestamp(ItemFields.LAST_EDITED_AT))
    assertEquals(ownerId, stored.toItemOrNull()?.lastEditedBy)
  }

  @Test
  fun aCreationWithAWrongAuthorOrTimeIsRefused() {
    val withoutAuthor = mapOf(ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp())

    for (attribution in wrongAttributions() + withoutAuthor) {
      assertDenied(items().add(newItemData(ownerId, attribution)))
    }
    assertEquals(0, await(sharedItems().get(Source.SERVER)).size())
  }

  @Test
  fun aCreationByTheAppSetsBothFields() {
    val id = sharedItem()

    val item = await(document(id).get(Source.SERVER)).toItemOrNull()
    assertEquals(ownerId, item?.lastEditedBy)
    assertNotNull(item?.lastEditedAt)
  }

  @Test
  fun anEditWithTheCallersUidAndTheServerTimeIsAccepted() {
    val id = sharedItem()

    await(document(id).update(mapOf(ItemFields.NAME to OTHER_NAME) + attributionFields(ownerId)))

    val stored = await(document(id).get(Source.SERVER))
    assertEquals(OTHER_NAME, stored.getString(ItemFields.NAME))
    assertEquals(ownerId, stored.getString(ItemFields.LAST_EDITED_BY))
  }

  @Test
  fun anEditWithAWrongAuthorOrTimeIsRefused() {
    val id = sharedItem()

    for (attribution in wrongAttributions()) {
      assertDenied(document(id).update(mapOf(ItemFields.NAME to OTHER_NAME) + attribution))
    }

    assertEquals(ITEM_NAME, await(document(id).get(Source.SERVER)).getString(ItemFields.NAME))
  }

  @Test
  fun anEditThatKeepsTheStoredAttributionIsRefused() {
    val id = sharedItem()

    assertDenied(document(id).update(ItemFields.NAME, OTHER_NAME))
    assertDenied(
        document(id)
            .update(
                mapOf(
                    ItemFields.NAME to OTHER_NAME,
                    ItemFields.LAST_EDITED_BY to ownerId,
                    ItemFields.LAST_EDITED_AT to storedTime(id))))
  }

  @Test
  fun aMemberCannotSignAnEditWithAnotherMembersUid() {
    val id = sharedItem()
    FirebaseEmulator.signInAs(MEMBER_ALIAS)

    assertDenied(
        document(id).update(mapOf(ItemFields.NAME to OTHER_NAME) + attributionFields(ownerId)))
    await(document(id).update(mapOf(ItemFields.NAME to OTHER_NAME) + attributionFields(memberId)))

    assertEquals(
        memberId, await(document(id).get(Source.SERVER)).getString(ItemFields.LAST_EDITED_BY))
  }

  @Test
  fun aMemberCannotLeaveTheOwnersAuthorInAnEdit() {
    val id = sharedItem()
    FirebaseEmulator.signInAs(MEMBER_ALIAS)

    assertDenied(
        document(id)
            .update(
                mapOf(
                    ItemFields.NAME to OTHER_NAME,
                    ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp())))
  }

  @Test
  fun theAttributionFollowsTheLastMemberWhoChangedTheItem() {
    val id = sharedItem()
    FirebaseEmulator.signInAs(MEMBER_ALIAS)
    confirm(repository.updateItem(id, ItemEdit(name = FieldEdit.Changed(OTHER_NAME))))
    val memberTime = storedTime(id)
    FirebaseEmulator.signInAs(OWNER_ALIAS)

    confirm(repository.updateItem(id, ItemEdit(name = FieldEdit.Changed(ITEM_NAME))))

    val stored = await(document(id).get(Source.SERVER))
    assertEquals(ownerId, stored.getString(ItemFields.LAST_EDITED_BY))
    assertTrue(stored.getTimestamp(ItemFields.LAST_EDITED_AT)!! > memberTime)
  }

  @Test
  fun anImageOnlyUpdateNeedsNoAttributionAndKeepsTheStoredOne() {
    val id = sharedItem()
    val before = await(document(id).get(Source.SERVER))

    await(document(id).update(ItemFields.IMAGE, ItemImage(reference = PHOTO_REFERENCE)))

    val stored = await(document(id).get(Source.SERVER))
    assertEquals(PHOTO_REFERENCE, stored.toItemOrNull()?.image?.reference)
    assertEquals(
        before.getString(ItemFields.LAST_EDITED_BY), stored.getString(ItemFields.LAST_EDITED_BY))
    assertEquals(
        before.getTimestamp(ItemFields.LAST_EDITED_AT),
        stored.getTimestamp(ItemFields.LAST_EDITED_AT))
  }

  @Test
  fun theAutomaticImageLookupOfTheAppWritesWithoutAttribution() =
      runBlocking<Unit> {
        val id = sharedItem()
        val before = await(document(id).get(Source.SERVER))

        val result =
            repository.updateItemImageIfAbsent(
                id, ITEM_NAME, ItemImage(reference = PHOTO_REFERENCE))

        assertEquals(ItemImageUpdateResult.Updated, result)
        assertEquals(
            before.getTimestamp(ItemFields.LAST_EDITED_AT),
            await(document(id).get(Source.SERVER)).getTimestamp(ItemFields.LAST_EDITED_AT))
      }

  @Test
  fun anUpdateThatRepeatsTheStoredValuesNeedsTheAttribution() {
    val id = sharedItem()
    await(document(id).update(ItemFields.IMAGE, ItemImage(reference = PHOTO_REFERENCE)))
    val stored = await(document(id).get(Source.SERVER)).toItemOrNull()!!

    assertDenied(document(id).update(ItemFields.NAME, ITEM_NAME))
    assertDenied(document(id).update(ItemFields.STATUS, ItemStatus.ACTIVE.name))
    assertDenied(document(id).update(ItemFields.IMAGE, stored.image))
    assertDenied(document(id).update(ItemFields.NAME, ITEM_NAME, ItemFields.QUANTITY, 1))
  }

  @Test
  fun aRepeatedStatusFromAnAppWithoutTheAttributionIsRefusedOnATerminalItem() {
    seedLegacyItem(ItemStatus.EATEN)

    assertDenied(document(LEGACY_ID).update(ItemFields.STATUS, ItemStatus.EATEN.name))

    val stored = await(document(LEGACY_ID).get(Source.SERVER))
    assertFalse(stored.contains(ItemFields.LAST_EDITED_BY))
    assertFalse(stored.contains(ItemFields.STATUS_CHANGED_AT))
  }

  @Test
  fun anEditMadeOfflineGetsTheServerTimeOfTheSyncAndNotTheTimeOfTheTap() {
    val id = sharedItem()
    val created = storedTime(id).toDate().time
    await(firestore.disableNetwork())

    val write = repository.updateItem(id, ItemEdit(name = FieldEdit.Changed(OTHER_NAME)))
    Thread.sleep(OFFLINE_PAUSE_MS)
    await(firestore.enableNetwork())
    confirm(write)

    val stored = await(document(id).get(Source.SERVER))
    assertEquals(OTHER_NAME, stored.getString(ItemFields.NAME))
    assertEquals(ownerId, stored.getString(ItemFields.LAST_EDITED_BY))
    assertTrue(storedTime(id).toDate().time - created >= MIN_SYNC_GAP_MS)
  }

  @Test
  fun anUpdateThatDeletesAnAttributionFieldIsRefused() {
    val id = sharedItem()
    val edit = mapOf(ItemFields.NAME to OTHER_NAME) + attributionFields(ownerId)

    assertDenied(document(id).update(edit + (ItemFields.LAST_EDITED_BY to FieldValue.delete())))
    assertDenied(document(id).update(edit + (ItemFields.LAST_EDITED_AT to FieldValue.delete())))
    assertDenied(document(id).update(ItemFields.LAST_EDITED_BY, FieldValue.delete()))
    assertDenied(document(id).update(ItemFields.LAST_EDITED_AT, FieldValue.delete()))

    val stored = await(document(id).get(Source.SERVER))
    assertEquals(ownerId, stored.getString(ItemFields.LAST_EDITED_BY))
    assertNotNull(stored.getTimestamp(ItemFields.LAST_EDITED_AT))
  }

  @Test
  fun anUpdateOfAFieldTheModelDoesNotKnowNeedsTheAttribution() {
    val id = sharedItem()
    val metadata = mapOf("barcode" to "12345678")

    assertDenied(document(id).update(UNKNOWN_FIELD, metadata))
    assertDenied(document(id).update(ItemFields.LEGACY_SHARED, true))
    await(document(id).update(mapOf(UNKNOWN_FIELD to metadata) + attributionFields(ownerId)))

    assertEquals(metadata, await(document(id).get(Source.SERVER)).get(UNKNOWN_FIELD))
  }

  @Test
  fun aBatchWithOneWronglyAttributedItemIsRefusedAsAWhole() {
    val valid = newItemData(ownerId, attributionFields(ownerId))
    val forged = newItemData(ownerId, attributionFields(memberId))
    val batch = firestore.batch()
    batch.set(document(BATCH_FIRST_ID), valid)
    batch.set(document(BATCH_SECOND_ID), forged)

    assertDenied(batch.commit())

    assertFalse(await(document(BATCH_FIRST_ID).get(Source.SERVER)).exists())
    assertFalse(await(document(BATCH_SECOND_ID).get(Source.SERVER)).exists())
    val goodBatch = firestore.batch()
    goodBatch.set(document(BATCH_FIRST_ID), valid)
    goodBatch.set(document(BATCH_SECOND_ID), valid)
    await(goodBatch.commit())
    assertTrue(await(document(BATCH_SECOND_ID).get(Source.SERVER)).exists())
  }

  @Test
  fun anImageUpdateThatAlsoChangesAnotherFieldNeedsTheAttribution() {
    val id = sharedItem()
    val withName =
        mapOf(ItemFields.IMAGE to ItemImage(reference = PHOTO_REFERENCE)) +
            (ItemFields.NAME to OTHER_NAME)

    assertDenied(document(id).update(withName))
    assertDenied(document(id).update(withName + attributionFields(memberId)))
    await(document(id).update(withName + attributionFields(ownerId)))

    assertEquals(OTHER_NAME, await(document(id).get(Source.SERVER)).getString(ItemFields.NAME))
  }

  @Test
  fun anItemSavedWithoutTheFieldsStaysReadableAndItsImageCanChange() {
    seedLegacyItem()

    val item = await(document(LEGACY_ID).get(Source.SERVER)).toItemOrNull()
    await(document(LEGACY_ID).update(ItemFields.IMAGE, ItemImage(reference = PHOTO_REFERENCE)))

    assertNotNull(item)
    assertNull(item?.lastEditedBy)
    assertNull(item?.lastEditedAt)
    assertFalse(await(document(LEGACY_ID).get(Source.SERVER)).contains(ItemFields.LAST_EDITED_BY))
  }

  @Test
  fun anEditOfAnItemSavedWithoutTheFieldsMustAddThem() {
    seedLegacyItem()

    assertDenied(document(LEGACY_ID).update(ItemFields.NAME, OTHER_NAME))
    confirm(repository.updateItem(LEGACY_ID, ItemEdit(name = FieldEdit.Changed(OTHER_NAME))))

    val stored = await(document(LEGACY_ID).get(Source.SERVER))
    assertEquals(OTHER_NAME, stored.getString(ItemFields.NAME))
    assertEquals(ownerId, stored.getString(ItemFields.LAST_EDITED_BY))
    assertNotNull(stored.getTimestamp(ItemFields.LAST_EDITED_AT))
  }

  @Test
  fun aStatusChangeCarriesTheMarkerAndTheAttributionWithTheSameServerTime() {
    val id = sharedItem()
    FirebaseEmulator.signInAs(MEMBER_ALIAS)

    confirm(repository.setItemStatus(id, ItemStatus.EATEN))

    val stored = await(document(id).get(Source.SERVER))
    assertEquals(memberId, stored.getString(ItemFields.LAST_EDITED_BY))
    assertNotNull(stored.getTimestamp(ItemFields.LAST_EDITED_AT))
    assertEquals(
        stored.getTimestamp(ItemFields.STATUS_CHANGED_AT),
        stored.getTimestamp(ItemFields.LAST_EDITED_AT))
  }

  @Test
  fun aStatusChangeWithAValidMarkerButAWrongAttributionIsRefused() {
    val id = sharedItem()
    val marker = ItemFields.STATUS_CHANGED_AT to FieldValue.serverTimestamp()
    val eaten = mapOf(ItemFields.STATUS to ItemStatus.EATEN.name) + marker

    for (attribution in wrongAttributions()) {
      assertDenied(document(id).update(eaten + attribution))
    }

    assertEquals(ItemStatus.ACTIVE, await(document(id).get(Source.SERVER)).toItemOrNull()?.status)
    await(document(id).update(eaten + attributionFields(ownerId)))
    assertEquals(ItemStatus.EATEN, await(document(id).get(Source.SERVER)).toItemOrNull()?.status)
  }

  @Test
  fun aDeletionNeedsNoAttribution() {
    val id = sharedItem()

    await(document(id).delete())

    assertFalse(await(document(id).get(Source.SERVER)).exists())
  }

  /**
   * Every attribution the rules must refuse, on a creation and on an update that are otherwise
   * valid: another author, a client time (oldest, now, latest), a missing time, a null field and a
   * value of the wrong type. A missing author is not listed: an update keeps the stored one, which
   * is valid when the caller wrote it (see [aMemberCannotLeaveTheOwnersAuthorInAnEdit]).
   */
  private fun wrongAttributions(): List<Map<String, Any?>> {
    val other = memberId
    val server = FieldValue.serverTimestamp()
    val by = ItemFields.LAST_EDITED_BY
    val at = ItemFields.LAST_EDITED_AT
    return buildList {
      add(mapOf(by to other, at to server))
      listOf(EPOCH_TIME, Timestamp.now(), LAST_TIME).forEach { add(mapOf(by to ownerId, at to it)) }
      add(mapOf(by to ownerId))
      add(mapOf(by to null, at to server))
      add(mapOf(by to ownerId, at to null))
      NOT_A_STRING.forEach { add(mapOf(by to it, at to server)) }
      NOT_A_TIMESTAMP.forEach { add(mapOf(by to ownerId, at to it)) }
    }
  }

  private fun sharedItem(): String {
    val add =
        repository.addItem(
            Item(
                name = ITEM_NAME,
                ownerId = ownerId,
                householdId = householdId,
                sharing = ItemSharing.SHARED)) as ItemAdd.Queued
    runBlocking { withTimeout(WAIT_MS) { add.confirmation.await() }.getOrThrow() }
    return add.itemId
  }

  /**
   * An item as it was saved before the attribution existed, with [status], written with admin
   * rights.
   */
  private fun seedLegacyItem(status: ItemStatus = ItemStatus.ACTIVE) {
    FirebaseEmulator.seedDocument(
        FirestoreCollections.ITEMS,
        LEGACY_ID,
        mapOf(
            ItemFields.OWNER_ID to ownerId,
            ItemFields.HOUSEHOLD_ID to householdId,
            ItemFields.NAME to ITEM_NAME,
            ItemFields.QUANTITY to 1,
            ItemFields.STATUS to status.name,
            ItemFields.SHARING to ItemSharing.SHARED.name))
  }

  /** A valid new shared item of [owner], with [attribution] as its only attribution fields. */
  private fun newItemData(owner: String, attribution: Map<String, Any?>): Map<String, Any?> =
      mapOf(
          ItemFields.OWNER_ID to owner,
          ItemFields.HOUSEHOLD_ID to householdId,
          ItemFields.NAME to ITEM_NAME,
          ItemFields.QUANTITY to 1,
          ItemFields.STATUS to ItemStatus.ACTIVE.name,
          ItemFields.SHARING to ItemSharing.SHARED.name) + attribution

  private fun confirm(write: ItemWrite) {
    val queued = write as ItemWrite.Queued
    runBlocking { withTimeout(WAIT_MS) { queued.confirmation.await() }.getOrThrow() }
  }

  private fun storedTime(id: String): Timestamp =
      await(document(id).get(Source.SERVER)).getTimestamp(ItemFields.LAST_EDITED_AT)!!

  private fun items() = firestore.collection(FirestoreCollections.ITEMS)

  private fun document(id: String): DocumentReference = items().document(id)

  private fun sharedItems() =
      items()
          .whereEqualTo(ItemFields.HOUSEHOLD_ID, householdId)
          .whereEqualTo(ItemFields.SHARING, ItemSharing.SHARED.name)

  private fun <T> await(task: Task<T>): T = Tasks.await(task, WAIT_MS, TimeUnit.MILLISECONDS)

  private fun assertDenied(task: Task<*>) {
    val failure = assertThrows(ExecutionException::class.java) { await(task) }
    assertEquals(
        FirebaseFirestoreException.Code.PERMISSION_DENIED,
        (failure.cause as? FirebaseFirestoreException)?.code)
  }
}
