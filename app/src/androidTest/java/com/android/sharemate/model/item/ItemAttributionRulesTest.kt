// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.utils.FirebaseEmulator
import com.android.sharemate.utils.attributed
import com.android.sharemate.utils.emulatorItemRepository
import com.android.sharemate.utils.updateAttributed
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
private const val CLIENT_TIME_MS = 1_000L
private const val LEGACY_ID = "legacy-without-attribution"
private const val IMAGE_REFERENCE = "content://photos/milk"

/**
 * Checks the attribution rule of `firestore.rules` (policy 2.2 and 5): every user write of an item,
 * creation included, carries `lastEditedBy == request.auth.uid` and `lastEditedAt == request.time`;
 * an update that touches only the automatic `image` field carries nothing; an item saved before the
 * fields existed stays readable and editable. Each allowed case sits beside the case the rules
 * refuse, and each refusal also checks that the local copy goes back to what the server holds.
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
    val id = items().document().id

    await(document(id).set(newItemData().attributed()))

    val stored = await(document(id).get(Source.SERVER)).toItemOrNull()
    assertEquals(ownerId, stored?.lastEditedBy)
    assertNotNull(stored?.lastEditedAt)
  }

  @Test
  fun aCreationWithAnotherUidAClientTimeOrMissingFieldsIsRefused() {
    val refused =
        listOf(
            newItemData(),
            newItemData().attributed(memberId),
            newItemData() + (ItemFields.LAST_EDITED_BY to ownerId),
            newItemData() + (ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp()),
            newItemData() +
                mapOf(
                    ItemFields.LAST_EDITED_BY to ownerId,
                    ItemFields.LAST_EDITED_AT to Timestamp(CLIENT_TIME_MS, 0)),
            newItemData() +
                mapOf(
                    ItemFields.LAST_EDITED_BY to 1,
                    ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp()))

    refused.forEach { assertDenied(document(items().document().id).set(it)) }

    assertTrue(await(sharedItems().get(Source.SERVER)).isEmpty)
  }

  @Test
  fun theAppWritersCarryTheAttributionAfterTheServerConfirms() {
    val created = createdByTheApp()
    confirm(repository.updateItem(created, ItemEdit(name = FieldEdit.Changed(OTHER_NAME))))
    val edited = await(document(created).get(Source.SERVER))
    confirm(repository.setItemStatus(created, ItemStatus.EATEN))
    val eaten = await(document(created).get(Source.SERVER))

    for (stored in listOf(edited, eaten)) {
      assertEquals(ownerId, stored.getString(ItemFields.LAST_EDITED_BY))
      assertNotNull(stored.getTimestamp(ItemFields.LAST_EDITED_AT))
      assertFalse(stored.metadata.hasPendingWrites())
    }
    assertNotNull(eaten.getTimestamp(ItemFields.STATUS_CHANGED_AT))
    assertEquals(
        eaten.getTimestamp(ItemFields.STATUS_CHANGED_AT),
        eaten.getTimestamp(ItemFields.LAST_EDITED_AT))
  }

  @Test
  fun anUpdateCarriesTheCallersUidAndTheServerTime() {
    val id = createdByTheApp()

    await(document(id).updateAttributed(ItemFields.NAME, OTHER_NAME))

    assertEquals(OTHER_NAME, await(document(id).get(Source.SERVER)).getString(ItemFields.NAME))
  }

  @Test
  fun anUpdateWithAnotherUidAClientTimeOrMissingFieldsIsRefusedAndTheLocalItemReverts() {
    val id = createdByTheApp()
    FirebaseEmulator.signInAs(MEMBER_ALIAS)
    val name = mapOf(ItemFields.NAME to OTHER_NAME)
    val refused =
        listOf(
            name,
            name.attributed(ownerId),
            name + (ItemFields.LAST_EDITED_BY to memberId),
            name + (ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp()),
            name +
                mapOf(
                    ItemFields.LAST_EDITED_BY to memberId,
                    ItemFields.LAST_EDITED_AT to Timestamp(CLIENT_TIME_MS, 0)),
            mapOf(
                ItemFields.LAST_EDITED_BY to ownerId,
                ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp()))

    refused.forEach {
      assertDenied(document(id).update(it))
      assertEquals(ITEM_NAME, await(document(id).get(Source.CACHE)).getString(ItemFields.NAME))
    }

    assertEquals(ownerId, attributionOf(id))
  }

  @Test
  fun anUpdateOfTheImageAloneNeedsNoAttributionAndLeavesItAsItWas() {
    val id = createdByTheApp()
    val before = await(document(id).get(Source.SERVER))

    await(document(id).update(ItemFields.IMAGE, imageData()))

    val after = await(document(id).get(Source.SERVER))
    assertEquals(IMAGE_REFERENCE, after.toItemOrNull()?.image?.reference)
    assertEquals(
        before.getTimestamp(ItemFields.LAST_EDITED_AT),
        after.getTimestamp(ItemFields.LAST_EDITED_AT))
    assertEquals(ownerId, attributionOf(id))
  }

  @Test
  fun theImageIsNotAWayToChangeAnotherFieldWithoutAttribution() {
    val id = createdByTheApp()

    for (other in
        listOf(
            mapOf(ItemFields.NAME to OTHER_NAME),
            mapOf(ItemFields.STATUS to ItemStatus.EATEN.name),
            mapOf(ItemFields.QUANTITY to 2),
            mapOf(ItemFields.SHARING to ItemSharing.PERSONAL.name))) {
      assertDenied(document(id).update(other + (ItemFields.IMAGE to imageData())))
    }

    assertNull(await(document(id).get(Source.SERVER)).toItemOrNull()?.image)
  }

  @Test
  fun anItemSavedBeforeTheFieldsExistedStaysReadableAndItsEditAddsThem() {
    FirebaseEmulator.seedDocument(FirestoreCollections.ITEMS, LEGACY_ID, legacyData())

    val before = await(document(LEGACY_ID).get(Source.SERVER)).toItemOrNull()
    assertNotNull(before)
    assertNull(before?.lastEditedBy)
    assertNull(before?.lastEditedAt)
    assertDenied(document(LEGACY_ID).update(ItemFields.NAME, OTHER_NAME))
    await(document(LEGACY_ID).update(ItemFields.IMAGE, imageData()))
    confirm(repository.updateItem(LEGACY_ID, ItemEdit(name = FieldEdit.Changed(OTHER_NAME))))

    val after = await(document(LEGACY_ID).get(Source.SERVER)).toItemOrNull()
    assertEquals(OTHER_NAME, after?.name)
    assertEquals(ownerId, after?.lastEditedBy)
    assertNotNull(after?.lastEditedAt)
  }

  @Test
  fun aStatusChangeIsAcceptedWithBothTheMarkerAndTheAttributionAndRefusedWithoutTheLatter() {
    val id = createdByTheApp()
    val marker = mapOf(ItemFields.STATUS_CHANGED_AT to FieldValue.serverTimestamp())
    val status = mapOf(ItemFields.STATUS to ItemStatus.EATEN.name) + marker

    assertDenied(document(id).update(status))
    assertEquals(ItemStatus.ACTIVE, statusOf(id))
    await(document(id).updateAttributed(status))

    assertEquals(ItemStatus.EATEN, statusOf(id))
    val stored = await(document(id).get(Source.SERVER))
    assertNotNull(stored.getTimestamp(ItemFields.STATUS_CHANGED_AT))
    assertNotNull(stored.getTimestamp(ItemFields.LAST_EDITED_AT))
  }

  private fun createdByTheApp(): String {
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

  private fun confirm(write: ItemWrite) {
    val queued = write as ItemWrite.Queued
    runBlocking { withTimeout(WAIT_MS) { queued.confirmation.await() }.getOrThrow() }
  }

  private fun attributionOf(id: String): String? =
      await(document(id).get(Source.SERVER)).getString(ItemFields.LAST_EDITED_BY)

  private fun statusOf(id: String): ItemStatus? =
      await(document(id).get(Source.SERVER)).toItemOrNull()?.status

  private fun items() = firestore.collection(FirestoreCollections.ITEMS)

  private fun document(id: String): DocumentReference = items().document(id)

  private fun sharedItems() =
      items()
          .whereEqualTo(ItemFields.HOUSEHOLD_ID, householdId)
          .whereEqualTo(ItemFields.SHARING, ItemSharing.SHARED.name)

  private fun imageData() =
      mapOf(
          ItemImageFields.ORIGIN to ItemImageOrigin.REMOTE_IMAGE.name,
          ItemImageFields.REFERENCE to IMAGE_REFERENCE)

  /** A valid new shared item, without attribution. */
  private fun newItemData(): Map<String, Any?> =
      mapOf(
          ItemFields.OWNER_ID to ownerId,
          ItemFields.HOUSEHOLD_ID to householdId,
          ItemFields.NAME to ITEM_NAME,
          ItemFields.QUANTITY to 1,
          ItemFields.STATUS to ItemStatus.ACTIVE.name,
          ItemFields.SHARING to ItemSharing.SHARED.name)

  /** The same item as stored before the attribution existed; the emulator seeds it directly. */
  private fun legacyData(): Map<String, Any> = newItemData().mapValues { checkNotNull(it.value) }

  private fun <T> await(task: Task<T>): T = Tasks.await(task, WAIT_MS, TimeUnit.MILLISECONDS)

  private fun assertDenied(task: Task<*>) {
    val failure = assertThrows(ExecutionException::class.java) { await(task) }
    assertTrue(
        (failure.cause as? FirebaseFirestoreException)?.code ==
            FirebaseFirestoreException.Code.PERMISSION_DENIED)
  }
}
