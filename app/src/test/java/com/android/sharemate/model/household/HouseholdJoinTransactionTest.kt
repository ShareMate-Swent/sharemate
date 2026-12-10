// Co-authored-by: Claude <noreply@anthropic.com>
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
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import java.util.Date
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.argThat
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests of [HouseholdRepositoryFirestore.joinHousehold]: one transaction reads the code on the
 * server and adds the member, so joining needs the server, queues nothing and can be repeated
 * without listing the member twice. The household is never read before joining: the rules refuse a
 * non-member that read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HouseholdJoinTransactionTest {
  private val firestore = mock(FirebaseFirestore::class.java)
  private val transaction = mock(Transaction::class.java)
  private val codes = mock(CollectionReference::class.java)
  private val households = mock(CollectionReference::class.java)
  private val users = mock(CollectionReference::class.java)
  private val codeReference = mock(DocumentReference::class.java)
  private val householdReference = mock(DocumentReference::class.java)
  private val userReference = mock(DocumentReference::class.java)
  private val codeSnapshot = mock(DocumentSnapshot::class.java)
  private val householdSnapshot = mock(DocumentSnapshot::class.java)
  private val repository = HouseholdRepositoryFirestore(firestore)

  init {
    `when`(firestore.collection(FirestoreCollections.INVITE_CODES)).thenReturn(codes)
    `when`(firestore.collection(FirestoreCollections.HOUSEHOLDS)).thenReturn(households)
    `when`(firestore.collection(FirestoreCollections.USERS)).thenReturn(users)
    `when`(codes.document(CODE)).thenReturn(codeReference)
    `when`(households.document(HOUSEHOLD_ID)).thenReturn(householdReference)
    `when`(users.document(USER)).thenReturn(userReference)
    `when`(transaction.get(codeReference)).thenReturn(codeSnapshot)
    `when`(householdReference.get(Source.SERVER)).thenReturn(Tasks.forResult(householdSnapshot))
    `when`(codeSnapshot.exists()).thenReturn(true)
    `when`(codeSnapshot.getString("householdId")).thenReturn(HOUSEHOLD_ID)
    describeHousehold(listOf(OWNER, USER))
    `when`(firestore.runTransaction(any<Transaction.Function<Any?>>())).thenAnswer {
      @Suppress("UNCHECKED_CAST") val body = it.arguments[0] as Transaction.Function<Any?>
      runCatching { body.apply(transaction) }
          .fold({ Tasks.forResult(it) }, { failure -> Tasks.forException(failure as Exception) })
    }
  }

  @Test
  fun joiningReadsTheCodeThenAddsTheMemberAndLinksTheProfileInOneTransaction() {
    val joined = join()

    assertEquals(listOf(OWNER, USER), joined.memberIds)
    assertEquals(HOUSEHOLD_ID, joined.id)
    val order = inOrder(transaction)
    order.verify(transaction).get(codeReference)
    order
        .verify(transaction)
        .update(eq(householdReference), eq("memberIds"), argThat<Any> { it is FieldValue })
    order
        .verify(transaction)
        .set(
            userReference,
            mapOf("householdId" to HOUSEHOLD_ID, "joinCode" to CODE),
            SetOptions.merge())
  }

  @Test
  fun theHouseholdIsNeverReadInsideTheTransactionButReadFromTheServerAfterwards() {
    join()

    verify(transaction, never()).get(householdReference)
    verify(householdReference).get(Source.SERVER)
  }

  @Test
  fun joiningNeverQueuesAWriteOutsideTheTransaction() {
    join()

    verify(firestore, never()).batch()
    verify(firestore, times(1)).runTransaction(any<Transaction.Function<Any?>>())
  }

  @Test
  fun theCodeIsTrimmedAndUppercased() {
    join(code = "  abc234 ")

    verify(codes).document(CODE)
  }

  @Test
  fun aHouseholdThatCannotBeReadAfterJoiningIsAFailureNotAnInvalidCode() {
    `when`(householdSnapshot.toObject(Household::class.java)).thenReturn(null)

    assertThrows(IllegalStateException::class.java) { join() }
  }

  @Test
  fun theReadAfterJoiningFailingOfflinePropagates() {
    val offline = FirebaseFirestoreException("client is offline", Code.UNAVAILABLE)
    `when`(householdReference.get(Source.SERVER)).thenReturn(Tasks.forException(offline))

    assertSame(offline, assertThrows(FirebaseFirestoreException::class.java) { join() })
  }

  @Test
  fun anUnknownCodeIsRefusedWithoutAnyWrite() {
    `when`(codeSnapshot.exists()).thenReturn(false)

    assertInvalidCode()
  }

  @Test
  fun aCodeWithoutAHouseholdIdIsRefusedWithoutAnyWrite() {
    `when`(codeSnapshot.getString("householdId")).thenReturn(null)

    assertInvalidCode()
  }

  @Test
  fun offlineFailureOfTheTransactionPropagatesWithoutRetryOrWrite() {
    val offline = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    doReturn(Tasks.forException<Any?>(offline))
        .`when`(firestore)
        .runTransaction(any<Transaction.Function<Any?>>())

    assertSame(offline, assertThrows(FirebaseFirestoreException::class.java) { join() })

    verify(firestore, times(1)).runTransaction(any<Transaction.Function<Any?>>())
    verify(firestore, never()).batch()
  }

  @Test
  fun aFailedReadInsideTheTransactionPropagatesAndWritesNothing() {
    val unavailable = FirebaseFirestoreException("client is offline", Code.UNAVAILABLE)
    `when`(transaction.get(codeReference)).thenThrow(unavailable)

    assertSame(unavailable, assertThrows(FirebaseFirestoreException::class.java) { join() })

    verifyNothingWritten()
  }

  @Test
  fun aRefusalByTheServerPropagatesWithoutRetry() {
    val denied = FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)
    doReturn(Tasks.forException<Any?>(denied))
        .`when`(firestore)
        .runTransaction(any<Transaction.Function<Any?>>())

    assertSame(denied, assertThrows(FirebaseFirestoreException::class.java) { join() })

    verify(firestore, times(1)).runTransaction(any<Transaction.Function<Any?>>())
  }

  @Test
  fun blankInputIsRefusedBeforeAnyFirestoreAccess() {
    assertThrows(IllegalArgumentException::class.java) { join(code = " ") }
    assertThrows(IllegalArgumentException::class.java) { join(user = " ") }
    verifyNoInteractions(firestore)
  }

  private fun assertInvalidCode() {
    val failure = assertThrows(IllegalArgumentException::class.java) { join() }
    assertEquals("Invalid invite code", failure.message)
    verifyNothingWritten()
  }

  private fun verifyNothingWritten() {
    verify(transaction, never()).update(any(DocumentReference::class.java), anyString(), any())
    verify(transaction, never()).set(any(DocumentReference::class.java), any(), any())
  }

  private fun join(code: String = CODE, user: String = USER): Household = runBlocking {
    repository.joinHousehold(code, user)
  }

  private fun describeHousehold(memberIds: List<String>) {
    `when`(householdSnapshot.toObject(Household::class.java))
        .thenReturn(
            Household(
                id = HOUSEHOLD_ID,
                name = "Home",
                inviteCode = CODE,
                memberIds = memberIds,
                createdBy = OWNER,
                createdAt = Date(0),
                type = FridgeType.SHARED))
  }

  private companion object {
    const val CODE = "ABC234"
    const val USER = "member"
    const val OWNER = "owner"
    const val HOUSEHOLD_ID = "owner:operation-1"
  }
}
