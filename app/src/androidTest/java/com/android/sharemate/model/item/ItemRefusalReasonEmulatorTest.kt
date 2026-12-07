// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.item

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.utils.FirebaseEmulator
import com.android.sharemate.utils.emulatorItemRepository
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Longest wait for the emulator, in milliseconds, before a test gives up. */
private const val WAIT_MS = 20_000L

/** The bound of the offline test: short, so the test is quick, and well under [WAIT_MS]. */
private const val OFFLINE_BOUND_MS = 1_000L

private const val OWNER_ALIAS = "refusal-owner"
private const val MEMBER_ALIAS = "refusal-member"
private const val ITEM_NAME = "Milk"
private const val OTHER_NAME = "Oat milk"
private const val NEVER_CREATED_ID = "never-created"

/**
 * Checks, against the real rules, that the item read after a refused write names the reason (policy
 * 2.5): the codes the server returns, the reason for each cause, and, beside each refused write, a
 * complete valid write that the rules accept. The writes are complete and valid, so a refusal comes
 * from the rule under test and not from a general denial.
 */
@RunWith(AndroidJUnit4::class)
class ItemRefusalReasonEmulatorTest {
  private val firestore = FirebaseEmulator.firestore
  private val repository = emulatorItemRepository(firestore)
  private val explainer = RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS)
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
  fun anItemThatNeverExistedAndAnItemSharedWithTheCallerReadWithoutError() =
      runBlocking<Unit> {
        val id = item(ItemSharing.SHARED)
        FirebaseEmulator.signInAs(MEMBER_ALIAS)

        assertEquals(ItemServerRead.Missing, repository.readItemFromServer(NEVER_CREATED_ID))
        assertEquals(ItemServerRead.Found(ItemStatus.ACTIVE), repository.readItemFromServer(id))
      }

  @Test
  fun aPersonalItemOfSomeoneElseIsAccessDeniedWhileItsOwnerStillReadsIt() =
      runBlocking<Unit> {
        val id = item(ItemSharing.PERSONAL)

        assertEquals(ItemServerRead.Found(ItemStatus.ACTIVE), repository.readItemFromServer(id))
        FirebaseEmulator.signInAs(MEMBER_ALIAS)
        assertEquals(ItemServerRead.AccessDenied, repository.readItemFromServer(id))
      }

  @Test
  fun aWriteOnADeletedItemIsRefusedAsPermissionDeniedAndExplainedAsDeleted() =
      runBlocking<Unit> {
        val id = item(ItemSharing.SHARED)
        confirm(repository.deleteItemQueued(id))
        FirebaseEmulator.signInAs(MEMBER_ALIAS)

        assertTrue(refusal(repository.updateItem(id, rename())).isPermissionDenied())
        assertTrue(refusal(repository.setItemStatus(id, ItemStatus.EATEN)).isPermissionDenied())

        assertEquals(RefusalReason.DELETED, explainer.explain(id, RefusedWrite.EDIT))
        assertEquals(RefusalReason.DELETED, explainer.explain(id, RefusedWrite.STATUS))
        assertFalse(await(document(id).get(Source.SERVER)).exists())
      }

  @Test
  fun aWriteOnAnItemMadePersonalIsRefusedAndExplainedAsNoLongerShared() =
      runBlocking<Unit> {
        val id = item(ItemSharing.SHARED)
        FirebaseEmulator.signInAs(MEMBER_ALIAS)
        confirm(repository.updateItem(id, rename()))
        FirebaseEmulator.signInAs(OWNER_ALIAS)
        confirm(
            repository.updateItem(id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.PERSONAL))))
        FirebaseEmulator.signInAs(MEMBER_ALIAS)

        assertTrue(refusal(repository.updateItem(id, rename(OTHER_NAME))).isPermissionDenied())
        assertTrue(refusal(repository.setItemStatus(id, ItemStatus.EATEN)).isPermissionDenied())

        assertEquals(RefusalReason.NO_LONGER_SHARED, explainer.explain(id, RefusedWrite.EDIT))
        assertEquals(RefusalReason.NO_LONGER_SHARED, explainer.explain(id, RefusedWrite.STATUS))
      }

  @Test
  fun aRefusedStatusWriteNamesTheStatusAlreadyStoredWhileAnEditIsStillAccepted() =
      runBlocking<Unit> {
        for (stored in listOf(ItemStatus.EATEN, ItemStatus.DISCARDED)) {
          val id = item(ItemSharing.SHARED)
          confirm(repository.setItemStatus(id, stored))
          FirebaseEmulator.signInAs(MEMBER_ALIAS)
          val other = if (stored == ItemStatus.EATEN) ItemStatus.DISCARDED else ItemStatus.EATEN
          val named =
              if (stored == ItemStatus.EATEN) RefusalReason.ALREADY_EATEN
              else RefusalReason.ALREADY_DISCARDED

          assertTrue(refusal(repository.setItemStatus(id, other)).isPermissionDenied())
          assertTrue(refusal(repository.setItemStatus(id, stored)).isPermissionDenied())
          assertEquals(named, explainer.explain(id, RefusedWrite.STATUS))
          // The rules accept an edit of a finished item, so an edit has no such explanation.
          confirm(repository.updateItem(id, rename()))
          assertEquals(RefusalReason.EDIT_NOT_SYNCED, explainer.explain(id, RefusedWrite.EDIT))

          FirebaseEmulator.signInAs(OWNER_ALIAS)
        }
      }

  @Test
  fun aReadThatCannotReachTheServerGivesTheGenericReasonWithinTheBound() =
      runBlocking<Unit> {
        val id = item(ItemSharing.SHARED)
        await(firestore.disableNetwork())

        val reason =
            withTimeout(WAIT_MS) {
              RefusedWriteExplainer(repository, OFFLINE_BOUND_MS).explain(id, RefusedWrite.EDIT)
            }

        assertEquals(RefusalReason.EDIT_NOT_SYNCED, reason)
      }

  private fun rename(name: String = OTHER_NAME) = ItemEdit(name = FieldEdit.Changed(name))

  /** Adds an item owned by the signed-in owner, confirmed by the server, and returns its id. */
  private fun item(sharing: ItemSharing): String {
    val add =
        repository.addItem(
            Item(name = ITEM_NAME, ownerId = ownerId, householdId = householdId, sharing = sharing))
            as ItemAdd.Queued
    runBlocking { withTimeout(WAIT_MS) { add.confirmation.await() }.getOrThrow() }
    return add.itemId
  }

  private fun confirm(write: ItemWrite) {
    val queued = write as ItemWrite.Queued
    runBlocking { withTimeout(WAIT_MS) { queued.confirmation.await() }.getOrThrow() }
  }

  /** Returns why the server refused [write], or null when it was accepted. */
  private fun refusal(write: ItemWrite): Throwable? = runBlocking {
    withTimeout(WAIT_MS) { (write as ItemWrite.Queued).confirmation.await() }.exceptionOrNull()
  }

  private fun Throwable?.isPermissionDenied() =
      (this as? FirebaseFirestoreException)?.code ==
          FirebaseFirestoreException.Code.PERMISSION_DENIED

  private fun document(id: String) = firestore.collection(FirestoreCollections.ITEMS).document(id)

  private fun <T> await(task: Task<T>): T = Tasks.await(task, WAIT_MS, TimeUnit.MILLISECONDS)
}
