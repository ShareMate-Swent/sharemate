// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.chat.FirebaseChatRepository
import com.android.sharemate.model.chat.MessageType
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.incident.IncidentPhotoReference
import com.android.sharemate.model.incident.IncidentPhotoRepository
import com.android.sharemate.utils.FirebaseEmulator
import com.android.sharemate.utils.emulatorItemRepository
import com.android.sharemate.utils.signedInAttribution
import com.android.sharemate.utils.updateAttributed
import com.android.sharemate.utils.updateStatusAttributed
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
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

/** Pause between two checks of a value that a listener updates, in milliseconds. */
private const val POLL_MS = 50L

private const val OWNER_ALIAS = "status-owner"
private const val MEMBER_ALIAS = "status-member"
private const val ITEM_NAME = "Milk"
private const val OTHER_NAME = "Oat milk"
private const val OLD_TIMESTAMP_MS = 1_000L
private const val ACTIVITY_ID = "item-1:EATEN"
private const val SENDER_NAME = "Member"

/** Reports every incident photo as uploaded; these tests send no incident. */
private object NoIncidentPhotos : IncidentPhotoRepository {
  override suspend fun upload(householdId: String, expectedAuthorId: String, source: java.io.File) =
      Result.failure<IncidentPhotoReference>(UnsupportedOperationException())

  override suspend fun load(reference: IncidentPhotoReference) =
      Result.failure<ByteArray>(UnsupportedOperationException())

  override suspend fun exists(reference: IncidentPhotoReference) = Result.success(true)
}

/**
 * Checks the status rule of `firestore.rules`: a status, or its `statusChangedAt` marker, changes
 * only while the item is `ACTIVE`, and the marker is the server time. Each allowed case sits beside
 * the case the rules refuse. The two-client tests also check what the loser sees, and the chat
 * message id that two members share.
 */
@RunWith(AndroidJUnit4::class)
class ItemStatusRulesTest {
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
  fun anActiveItemBecomesEatenOrDiscardedWithTheServerTimeMarker() {
    for (status in listOf(ItemStatus.EATEN, ItemStatus.DISCARDED)) {
      val id = sharedItem()

      confirm(repository.setItemStatus(id, status))

      val stored = await(document(id).get(Source.SERVER))
      assertEquals(status.name, stored.getString(ItemFields.STATUS))
      assertNotNull(stored.getTimestamp(ItemFields.STATUS_CHANGED_AT))
      assertEquals(status, stored.toItemOrNull()?.status)
      assertNotNull(stored.toItemOrNull()?.statusChangedAt)
    }
  }

  @Test
  fun aStatusChangeWithoutTheMarkerIsRefusedFromActive() {
    for (status in listOf(ItemStatus.EATEN, ItemStatus.DISCARDED)) {
      val id = sharedItem()

      assertDenied(document(id).updateAttributed(ItemFields.STATUS, status.name))

      assertEquals(ItemStatus.ACTIVE, statusOf(id))
      assertNull(markerOf(id))
    }
  }

  @Test
  fun aStatusChangeWithANullMarkerIsRefusedFromActive() {
    val id = sharedItem()

    assertDenied(
        document(id)
            .updateAttributed(
                mapOf(
                    ItemFields.STATUS to ItemStatus.EATEN.name,
                    ItemFields.STATUS_CHANGED_AT to null)))

    assertEquals(ItemStatus.ACTIVE, statusOf(id))
  }

  @Test
  fun aStatusChangeWithTheMarkerIsAcceptedBesideTheRefusedOneWithout() {
    val id = sharedItem()
    assertDenied(document(id).updateAttributed(ItemFields.STATUS, ItemStatus.EATEN.name))

    await(document(id).updateStatusAttributed(ItemStatus.EATEN.name))

    assertEquals(ItemStatus.EATEN, statusOf(id))
    assertNotNull(markerOf(id))
  }

  @Test
  fun aMarkerThatIsNotTheServerTimeIsRefused() {
    val id = sharedItem()

    assertDenied(
        document(id)
            .updateAttributed(
                mapOf(
                    ItemFields.STATUS to ItemStatus.EATEN.name,
                    ItemFields.STATUS_CHANGED_AT to Timestamp(OLD_TIMESTAMP_MS, 0))))

    assertEquals(ItemStatus.ACTIVE, statusOf(id))
  }

  @Test
  fun aTerminalStatusNeverChangesToAnotherOneOrBackToActive() {
    for ((first, second) in
        listOf(
            ItemStatus.EATEN to ItemStatus.DISCARDED,
            ItemStatus.DISCARDED to ItemStatus.EATEN,
            ItemStatus.EATEN to ItemStatus.ACTIVE,
            ItemStatus.DISCARDED to ItemStatus.ACTIVE)) {
      val id = sharedItem()
      confirm(repository.setItemStatus(id, first))

      assertDenied(document(id).updateAttributed(statusFields(second)))
      assertDenied(document(id).updateAttributed(ItemFields.STATUS, second.name))

      assertEquals(first, statusOf(id))
    }
  }

  @Test
  fun aRepeatedStatusWithANewMarkerIsRefusedAndTheFirstMarkerStays() {
    val id = sharedItem()
    confirm(repository.setItemStatus(id, ItemStatus.EATEN))
    val firstMarker = markerOf(id)

    assertDenied(document(id).updateAttributed(statusFields(ItemStatus.EATEN)))
    assertDenied(
        document(id).updateAttributed(ItemFields.STATUS_CHANGED_AT, FieldValue.serverTimestamp()))

    assertEquals(firstMarker, markerOf(id))
  }

  @Test
  fun aRepeatedStatusWithoutAMarkerIsAcceptedAndChangesNothing() {
    val id = sharedItem()
    confirm(repository.setItemStatus(id, ItemStatus.EATEN))
    val firstMarker = markerOf(id)

    await(document(id).updateAttributed(ItemFields.STATUS, ItemStatus.EATEN.name))

    assertEquals(ItemStatus.EATEN, statusOf(id))
    assertEquals(firstMarker, markerOf(id))
  }

  @Test
  fun anotherFieldStaysEditableOnATerminalItemAndTheMarkerIsUntouched() {
    val id = sharedItem()
    confirm(repository.setItemStatus(id, ItemStatus.EATEN))
    val marker = markerOf(id)

    confirm(repository.updateItem(id, ItemEdit(name = FieldEdit.Changed(OTHER_NAME))))

    val stored = await(document(id).get(Source.SERVER))
    assertEquals(OTHER_NAME, stored.getString(ItemFields.NAME))
    assertEquals(ItemStatus.EATEN.name, stored.getString(ItemFields.STATUS))
    assertEquals(marker, markerOf(id))
  }

  @Test
  fun anItemSavedWithoutTheMarkerStaysReadableAndEditable() {
    FirebaseEmulator.seedDocument(
        FirestoreCollections.ITEMS,
        LEGACY_ID,
        mapOf(
            ItemFields.OWNER_ID to ownerId,
            ItemFields.HOUSEHOLD_ID to householdId,
            ItemFields.NAME to ITEM_NAME,
            ItemFields.QUANTITY to 1,
            ItemFields.STATUS to ItemStatus.EATEN.name,
            ItemFields.SHARING to ItemSharing.SHARED.name))

    val item = await(document(LEGACY_ID).get(Source.SERVER)).toItemOrNull()
    confirm(repository.updateItem(LEGACY_ID, ItemEdit(name = FieldEdit.Changed(OTHER_NAME))))

    assertNotNull(item)
    assertNull(item?.statusChangedAt)
    assertEquals(OTHER_NAME, await(document(LEGACY_ID).get(Source.SERVER)).getString("name"))
  }

  @Test
  fun aMarkerOfTheWrongTypeIsRefusedOnCreationAndUpdate() {
    for (marker in listOf("yesterday", 1, true)) {
      assertDenied(items().add(newItemData() + (ItemFields.STATUS_CHANGED_AT to marker)))
    }
    val id = sharedItem()

    assertDenied(document(id).updateAttributed(ItemFields.STATUS_CHANGED_AT, "yesterday"))
  }

  @Test
  fun anItemCanBeCreatedWithoutAMarkerOrWithANullOrTimestampOne() {
    val accepted =
        listOf(
            newItemData(),
            newItemData() + (ItemFields.STATUS_CHANGED_AT to null),
            newItemData() + (ItemFields.STATUS_CHANGED_AT to Timestamp.now()))

    accepted.forEach { await(items().add(it)) }

    assertEquals(accepted.size, await(sharedItems().get(Source.SERVER)).size())
  }

  @Test
  fun anItemCreatedByTheAppStoresNoMarker() {
    val id = sharedItem()

    assertFalse(await(document(id).get(Source.SERVER)).contains(ItemFields.STATUS_CHANGED_AT))
  }

  @Test
  fun twoMembersWithDifferentStatusesLeaveOneWinnerAndTheLoserSeesItsValueRevert() =
      runBlocking<Unit> {
        val id = sharedItem()

        val loser = markOffline(id, ItemStatus.EATEN) { markAsWinner(id, ItemStatus.DISCARDED) }

        assertTrue(loser.confirmation.await().exceptionOrNull().isPermissionDenied())
        assertEquals(ItemStatus.DISCARDED, statusOf(id))
      }

  @Test
  fun twoMembersMarkingTheSameStatusLeaveTheWinnersMarkerAndRefuseTheOther() =
      runBlocking<Unit> {
        val id = sharedItem()
        var winnerMarker: Timestamp? = null

        val loser =
            markOffline(id, ItemStatus.EATEN) { winnerMarker = markAsWinner(id, ItemStatus.EATEN) }

        assertTrue(loser.confirmation.await().exceptionOrNull().isPermissionDenied())
        assertEquals(ItemStatus.EATEN, statusOf(id))
        assertNotNull(winnerMarker)
        assertEquals(winnerMarker, markerOf(id))
      }

  @Test
  fun twoMembersSharingTheSameActionLeaveOneChatMessageAndTheSecondWriteIsRefused() =
      runBlocking<Unit> {
        val chat = FirebaseChatRepository(firestore, NoIncidentPhotos)
        val first =
            chat.sendActivity(
                householdId, ownerId, SENDER_NAME, MessageType.EATEN, ITEM_NAME, null, ACTIVITY_ID)
        FirebaseEmulator.signInAs(MEMBER_ALIAS)

        val second =
            chat.sendActivity(
                householdId, memberId, SENDER_NAME, MessageType.EATEN, ITEM_NAME, null, ACTIVITY_ID)

        assertNotNull(first)
        assertEquals(first, second)
        assertEquals(1, await(messages().get(Source.SERVER)).size())
        // A complete, otherwise valid second activity on the same id is refused by the replay rule.
        val stored = checkNotNull(await(messages().document(checkNotNull(first)).get()).data)
        val competing =
            stored + mapOf("senderId" to memberId, "timestamp" to FieldValue.serverTimestamp())
        assertDenied(messages().document(first).set(competing))
        val remaining = await(messages().get(Source.SERVER))
        assertEquals(1, remaining.size())
        assertEquals(ownerId, remaining.documents.single().getString("senderId"))
      }

  /**
   * Makes the signed-in member (the main client) write [status] while offline, lets [meanwhile] run
   * as the other member, then reconnects. Checks that the member sees its own value while offline
   * and the winner's value once the write is refused. Returns the refused write.
   */
  private suspend fun markOffline(
      id: String,
      status: ItemStatus,
      meanwhile: suspend () -> Unit,
  ): ItemWrite.Queued {
    FirebaseEmulator.signInAs(MEMBER_ALIAS)
    val observed = AtomicReference<String?>()
    val registration =
        document(id).addSnapshotListener { snapshot, _ ->
          observed.set(snapshot?.getString(ItemFields.STATUS))
        }
    try {
      awaitValue(observed, ItemStatus.ACTIVE.name)
      await(firestore.disableNetwork())
      val queued = repository.setItemStatus(id, status) as ItemWrite.Queued
      awaitValue(observed, status.name)
      meanwhile()
      await(firestore.enableNetwork())
      withTimeout(WAIT_MS) { queued.confirmation.await() }
      val winner = await(document(id).get(Source.SERVER)).getString(ItemFields.STATUS)
      awaitValue(observed, winner)
      return queued
    } finally {
      registration.remove()
    }
  }

  /**
   * The other member's client marks the item and its write is confirmed by the server. Returns the
   * marker the server stored, read on that client because the main client may be offline.
   */
  private suspend fun markAsWinner(id: String, status: ItemStatus): Timestamp? =
      FirebaseEmulator.secondClientAs(OWNER_ALIAS).use { owner ->
        confirm(emulatorItemRepository(owner.firestore).setItemStatus(id, status))
        await(
                owner.firestore
                    .collection(FirestoreCollections.ITEMS)
                    .document(id)
                    .get(Source.SERVER))
            .getTimestamp(ItemFields.STATUS_CHANGED_AT)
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

  private fun confirm(write: ItemWrite) {
    val queued = write as ItemWrite.Queued
    runBlocking { withTimeout(WAIT_MS) { queued.confirmation.await() }.getOrThrow() }
  }

  private fun statusFields(status: ItemStatus): Map<String, Any> =
      mapOf(
          ItemFields.STATUS to status.name,
          ItemFields.STATUS_CHANGED_AT to FieldValue.serverTimestamp())

  private fun statusOf(id: String): ItemStatus? =
      await(document(id).get(Source.SERVER)).toItemOrNull()?.status

  private fun markerOf(id: String): Timestamp? =
      await(document(id).get(Source.SERVER)).getTimestamp(ItemFields.STATUS_CHANGED_AT)

  private fun items() = firestore.collection(FirestoreCollections.ITEMS)

  private fun sharedItems() =
      items()
          .whereEqualTo(ItemFields.HOUSEHOLD_ID, householdId)
          .whereEqualTo(ItemFields.SHARING, ItemSharing.SHARED.name)

  /** A valid new shared item with the attribution of the signed-in owner, as the rules expect. */
  private fun newItemData(): Map<String, Any?> =
      mapOf(
          ItemFields.OWNER_ID to ownerId,
          ItemFields.HOUSEHOLD_ID to householdId,
          ItemFields.NAME to ITEM_NAME,
          ItemFields.QUANTITY to 1,
          ItemFields.STATUS to ItemStatus.ACTIVE.name,
          ItemFields.SHARING to ItemSharing.SHARED.name) + signedInAttribution()

  private fun document(id: String): DocumentReference =
      firestore.collection(FirestoreCollections.ITEMS).document(id)

  private fun messages() =
      firestore
          .collection(FirestoreCollections.HOUSEHOLDS)
          .document(householdId)
          .collection(FirestoreCollections.MESSAGES)

  private fun awaitValue(observed: AtomicReference<String?>, expected: String?) {
    val deadline = System.currentTimeMillis() + WAIT_MS
    while (observed.get() != expected) {
      check(System.currentTimeMillis() < deadline) {
        "Expected $expected but saw ${observed.get()}"
      }
      Thread.sleep(POLL_MS)
    }
  }

  private fun Throwable?.isPermissionDenied() =
      (this as? FirebaseFirestoreException)?.code ==
          FirebaseFirestoreException.Code.PERMISSION_DENIED

  private fun <T> await(task: Task<T>): T = Tasks.await(task, WAIT_MS, TimeUnit.MILLISECONDS)

  private fun assertDenied(task: Task<*>) {
    val failure = assertThrows(ExecutionException::class.java) { await(task) }
    assertTrue(failure.cause.isPermissionDenied())
  }

  private companion object {
    const val LEGACY_ID = "legacy-without-marker"
  }
}
