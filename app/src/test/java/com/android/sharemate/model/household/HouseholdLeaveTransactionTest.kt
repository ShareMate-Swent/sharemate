// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import com.android.sharemate.model.FirestoreCollections
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.argThat
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests of [HouseholdRepositoryFirestore.leaveHousehold]: it reads from the server and writes in a
 * transaction, which queues nothing, so a lost connection is a failure and not a pending write.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HouseholdLeaveTransactionTest {
  private val firestore = mock(FirebaseFirestore::class.java)
  private val transaction = mock(Transaction::class.java)
  private val households = mock(CollectionReference::class.java)
  private val users = mock(CollectionReference::class.java)
  private val query = mock(Query::class.java)
  private val memberships = mock(QuerySnapshot::class.java)
  private val userReference = mock(DocumentReference::class.java)
  private val userSnapshot = mock(DocumentSnapshot::class.java)
  private val repository = HouseholdRepositoryFirestore(firestore)

  private val sharedReference = mock(DocumentReference::class.java)
  private val shared = mock(DocumentSnapshot::class.java)
  private val privateReference = mock(DocumentReference::class.java)
  private val privateFridge = mock(DocumentSnapshot::class.java)

  init {
    `when`(firestore.collection(FirestoreCollections.HOUSEHOLDS)).thenReturn(households)
    `when`(firestore.collection(FirestoreCollections.USERS)).thenReturn(users)
    `when`(households.whereArrayContains("memberIds", USER)).thenReturn(query)
    `when`(query.get(Source.SERVER)).thenReturn(Tasks.forResult(memberships))
    `when`(users.document(USER)).thenReturn(userReference)
    `when`(transaction.get(userReference)).thenReturn(userSnapshot)
    describe(shared, sharedReference, "SHARED", listOf(USER, "other"))
    describe(privateFridge, privateReference, "PRIVATE", listOf(USER))
    `when`(firestore.runTransaction(any<Transaction.Function<Unit>>())).thenAnswer {
      @Suppress("UNCHECKED_CAST") val body = it.arguments[0] as Transaction.Function<Unit>
      runCatching { body.apply(transaction) }
          .fold(
              { Tasks.forResult(Unit) },
              { failure -> Tasks.forException<Unit>(failure as Exception) })
    }
  }

  @Test
  fun leavingRemovesTheUserFromTheHouseholdAndUnlinksTheProfileInOneTransaction() {
    member(shared, sharedReference)

    leave()

    verify(transaction)
        .update(eq(sharedReference), eq("memberIds"), argThat<Any> { it is FieldValue })
    verify(transaction)
        .set(
            any(DocumentReference::class.java),
            any<Map<String, Any>>(),
            any(SetOptions::class.java))
    verify(firestore, never()).batch()
  }

  @Test
  fun leavingAgainAfterItSucceededWritesNothing() {
    `when`(memberships.documents).thenReturn(emptyList())
    `when`(userSnapshot.contains("householdId")).thenReturn(false)

    leave()

    verify(transaction, never()).update(any(), any<String>(), any())
    verify(transaction, never())
        .set(
            any(DocumentReference::class.java),
            any<Map<String, Any>>(),
            any(SetOptions::class.java))
  }

  @Test
  fun aStaleProfileLinkIsClearedWithoutTouchingAnyHousehold() {
    `when`(memberships.documents).thenReturn(emptyList())
    `when`(userSnapshot.contains("householdId")).thenReturn(true)

    leave()

    verify(transaction, never()).update(any(), any<String>(), any())
    verify(transaction)
        .set(
            any(DocumentReference::class.java),
            any<Map<String, Any>>(),
            any(SetOptions::class.java))
  }

  @Test
  fun aHouseholdThatNoLongerListsTheUserIsLeftUntouched() {
    `when`(memberships.documents).thenReturn(listOf(shared))
    `when`(transaction.get(sharedReference)).thenReturn(shared)
    `when`(shared.get("memberIds")).thenReturn(listOf("other"))
    `when`(userSnapshot.contains("householdId")).thenReturn(false)

    leave()

    verify(transaction, never()).update(any(), any<String>(), any())
  }

  @Test
  fun offlineTheServerReadFailsAndNothingIsWrittenOrQueued() {
    val offline = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    `when`(query.get(Source.SERVER)).thenReturn(Tasks.forException(offline))

    val failure = assertThrows(FirebaseFirestoreException::class.java) { leave() }

    assertSame(offline, failure)
    verify(firestore, never()).runTransaction(any<Transaction.Function<Unit>>())
    verify(firestore, never()).batch()
  }

  @Test
  fun aTransactionThatCannotReachTheServerFailsWithoutQueueingAWrite() {
    member(shared, sharedReference)
    val offline = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    failTransactionWith(offline)

    val failure = assertThrows(FirebaseFirestoreException::class.java) { leave() }

    assertEquals(Code.UNAVAILABLE, failure.code)
    verify(firestore, never()).batch()
  }

  @Test
  fun aServerRefusalIsPassedOn() {
    member(shared, sharedReference)
    val refused = FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)
    failTransactionWith(refused)

    val failure = assertThrows(FirebaseFirestoreException::class.java) { leave() }

    assertEquals(Code.PERMISSION_DENIED, failure.code)
  }

  @Test
  fun aHouseholdThatTurnedPrivateInsideTheTransactionIsRefusedAndNothingIsWritten() {
    `when`(memberships.documents).thenReturn(listOf(shared))
    `when`(transaction.get(sharedReference)).thenReturn(privateFridge)

    assertThrows(PrivateHouseholdLeaveException::class.java) { leave() }

    verify(transaction, never()).update(any(), any<String>(), any())
  }

  @Test
  fun aRefusalWrappedByTheSdkStillReachesTheCallerAsThePrivateRefusal() {
    member(shared, sharedReference)
    val wrapped =
        FirebaseFirestoreException("wrapped", Code.UNKNOWN, PrivateHouseholdLeaveException())
    failTransactionWith(wrapped)

    assertThrows(PrivateHouseholdLeaveException::class.java) { leave() }
  }

  private fun member(snapshot: DocumentSnapshot, reference: DocumentReference) {
    `when`(memberships.documents).thenReturn(listOf(snapshot))
    `when`(transaction.get(reference)).thenReturn(snapshot)
    `when`(userSnapshot.contains("householdId")).thenReturn(true)
  }

  private fun describe(
      snapshot: DocumentSnapshot,
      reference: DocumentReference,
      type: String,
      memberIds: List<String>
  ) {
    `when`(snapshot.reference).thenReturn(reference)
    `when`(snapshot.getString("type")).thenReturn(type)
    `when`(snapshot.get("memberIds")).thenReturn(memberIds)
  }

  private fun failTransactionWith(failure: FirebaseFirestoreException) {
    doReturn(Tasks.forException<Unit>(failure))
        .`when`(firestore)
        .runTransaction(any<Transaction.Function<Unit>>())
  }

  private fun leave() = runBlocking { repository.leaveHousehold(USER) }

  private companion object {
    const val USER = "user-1"
  }
}
