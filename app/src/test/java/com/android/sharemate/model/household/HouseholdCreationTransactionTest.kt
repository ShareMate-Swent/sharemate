// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.household

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.text.TextLimits
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Transaction
import java.util.Date
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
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
 * Tests of [HouseholdRepositoryFirestore.createHousehold]: one transaction reads, then writes, so
 * creating needs the server, queues nothing and can be repeated without a second household.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HouseholdCreationTransactionTest {
  private val firestore = mock(FirebaseFirestore::class.java)
  private val transaction = mock(Transaction::class.java)
  private val households = mock(CollectionReference::class.java)
  private val users = mock(CollectionReference::class.java)
  private val codes = mock(CollectionReference::class.java)
  private val householdReference = mock(DocumentReference::class.java)
  private val userReference = mock(DocumentReference::class.java)
  private val householdSnapshot = mock(DocumentSnapshot::class.java)
  private val generator = mock(InviteCodeGenerator::class.java)
  private val codeReferences = mutableMapOf<String, DocumentReference>()
  private val repository = HouseholdRepositoryFirestore(firestore, generator)

  init {
    `when`(firestore.collection(FirestoreCollections.HOUSEHOLDS)).thenReturn(households)
    `when`(firestore.collection(FirestoreCollections.USERS)).thenReturn(users)
    `when`(firestore.collection(FirestoreCollections.INVITE_CODES)).thenReturn(codes)
    `when`(households.document(anyString())).thenReturn(householdReference)
    `when`(householdReference.id).thenReturn(HOUSEHOLD_ID)
    `when`(users.document(CREATOR)).thenReturn(userReference)
    `when`(codes.document(anyString())).thenAnswer { codeReference(it.getArgument(0)) }
    `when`(transaction.get(householdReference)).thenReturn(householdSnapshot)
    `when`(householdSnapshot.exists()).thenReturn(false)
    `when`(generator.generate()).thenReturn("FREE22")
    `when`(firestore.runTransaction(any<Transaction.Function<Any>>())).thenAnswer {
      @Suppress("UNCHECKED_CAST") val body = it.arguments[0] as Transaction.Function<Any>
      runCatching { body.apply(transaction) }
          .fold({ Tasks.forResult(it) }, { failure -> Tasks.forException(failure as Exception) })
    }
  }

  @Test
  fun privateCreationWritesHouseholdAndProfileAndNeverTouchesInvites() {
    val created = create(type = FridgeType.PRIVATE)

    assertEquals(FridgeType.PRIVATE, created.type)
    assertEquals("", created.inviteCode)
    assertEquals(listOf(CREATOR), created.memberIds)
    assertEquals(CREATOR, created.createdBy)
    verify(generator, never()).generate()
    verifyNoInteractions(codes)
    verify(transaction).set(eq(householdReference), any(Household::class.java))
    verify(transaction).set(userReference, profileLink(), SetOptions.merge())
  }

  @Test
  fun sharedCreationChecksTheCodeThenWritesHouseholdCodeAndProfileTogether() {
    val free = codeSnapshot("FREE22", exists = false)

    val created = create()

    assertEquals("FREE22", created.inviteCode)
    assertEquals(HOUSEHOLD_ID, created.id)
    val order = inOrder(transaction)
    order.verify(transaction).get(householdReference)
    order.verify(transaction).get(codeReference("FREE22"))
    order.verify(transaction).set(eq(householdReference), any(Household::class.java))
    order.verify(transaction).set(codeReference("FREE22"), mapOf("householdId" to HOUSEHOLD_ID))
    order.verify(transaction).set(userReference, profileLink(), SetOptions.merge())
    assertTrue(free.exists().not())
  }

  @Test
  fun creationNeverQueuesAWriteOutsideTheTransaction() {
    codeSnapshot("FREE22", exists = false)

    create()

    verify(firestore, never()).batch()
    verify(firestore, times(1)).runTransaction(any<Transaction.Function<Any>>())
  }

  @Test
  fun aTakenCodeWritesNothingAndTheNextCodeIsTried() {
    `when`(generator.generate()).thenReturn("TAKEN1", "FREE22")
    codeSnapshot("TAKEN1", exists = true)
    codeSnapshot("FREE22", exists = false)

    val created = create()

    assertEquals("FREE22", created.inviteCode)
    verify(firestore, times(2)).runTransaction(any<Transaction.Function<Any>>())
    verify(transaction, times(1)).set(eq(householdReference), any(Household::class.java))
    verify(transaction, never()).set(codeReference("TAKEN1"), mapOf("householdId" to HOUSEHOLD_ID))
  }

  @Test
  fun tenTakenCodesEndWithoutAnyWrite() {
    `when`(generator.generate()).thenReturn("TAKEN1")
    codeSnapshot("TAKEN1", exists = true)

    assertThrows(IllegalStateException::class.java) { create() }

    verify(firestore, times(MAX_ATTEMPTS)).runTransaction(any<Transaction.Function<Any>>())
    verify(transaction, never()).set(any(DocumentReference::class.java), any())
  }

  @Test
  fun repeatingACompletedOperationReturnsTheHouseholdAndWritesNothing() {
    for (type in FridgeType.entries) {
      val original = household(type)
      existing(original)

      assertEquals(original, create(type = type))
    }
    verify(transaction, never()).set(any(DocumentReference::class.java), any())
    verify(transaction, never()).set(any(DocumentReference::class.java), any(), any())
    verify(generator, times(1)).generate()
  }

  @Test
  fun anOperationRepeatedWithAnotherNameTypeOrCreatorIsRefused() {
    existing(household(FridgeType.SHARED))

    assertThrows(IllegalArgumentException::class.java) { create(name = "Other") }
    assertThrows(IllegalArgumentException::class.java) { create(type = FridgeType.PRIVATE) }
    existing(household(FridgeType.SHARED, createdBy = "someone-else"))
    assertThrows(IllegalArgumentException::class.java) { create() }
    verify(transaction, never()).set(any(DocumentReference::class.java), any())
  }

  @Test
  fun offlineFailureOfTheTransactionPropagatesWithoutRetryOrWrite() {
    val offline = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    doReturn(Tasks.forException<Any>(offline))
        .`when`(firestore)
        .runTransaction(any<Transaction.Function<Any>>())

    val failure = assertThrows(FirebaseFirestoreException::class.java) { create() }

    assertSame(offline, failure)
    verify(firestore, times(1)).runTransaction(any<Transaction.Function<Any>>())
    verify(firestore, never()).batch()
  }

  @Test
  fun aRefusalByTheServerPropagatesWithoutRetry() {
    val denied = FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)
    doReturn(Tasks.forException<Any>(denied))
        .`when`(firestore)
        .runTransaction(any<Transaction.Function<Any>>())

    assertSame(denied, assertThrows(FirebaseFirestoreException::class.java) { create() })

    verify(firestore, times(1)).runTransaction(any<Transaction.Function<Any>>())
  }

  @Test
  fun aFailedReadInsideTheTransactionPropagatesAndWritesNothing() {
    val unavailable = FirebaseFirestoreException("client is offline", Code.UNAVAILABLE)
    `when`(transaction.get(householdReference)).thenThrow(unavailable)

    assertSame(unavailable, assertThrows(FirebaseFirestoreException::class.java) { create() })

    verify(transaction, never()).set(any(DocumentReference::class.java), any())
  }

  @Test
  fun invalidInputIsRefusedBeforeAnyFirestoreAccess() {
    assertThrows(IllegalArgumentException::class.java) { create(name = " ") }
    assertThrows(IllegalArgumentException::class.java) { create(creator = " ") }
    assertThrows(IllegalArgumentException::class.java) { create(operationId = "bad id") }
    assertThrows(IllegalArgumentException::class.java) { create(operationId = "") }
    assertThrows(IllegalArgumentException::class.java) {
      create(operationId = "a".repeat(MAX_OPERATION_ID + 1))
    }
    verifyNoInteractions(firestore)
  }

  @Test
  fun anOperationIdAtTheLengthLimitAndANameAtTheNameLimitAreAccepted() {
    codeSnapshot("FREE22", exists = false)

    val created =
        create(
            name = "n".repeat(TextLimits.HOUSEHOLD_NAME),
            operationId = "a".repeat(MAX_OPERATION_ID))

    assertEquals("n".repeat(TextLimits.HOUSEHOLD_NAME), created.name)
    assertThrows(IllegalArgumentException::class.java) {
      create(name = "n".repeat(TextLimits.HOUSEHOLD_NAME + 1))
    }
  }

  private fun create(
      name: String = NAME,
      creator: String = CREATOR,
      type: FridgeType = FridgeType.SHARED,
      operationId: String = "operation-1"
  ): Household = runBlocking { repository.createHousehold(name, creator, type, operationId) }

  private fun household(type: FridgeType, createdBy: String = CREATOR) =
      Household(
          id = HOUSEHOLD_ID,
          name = NAME,
          inviteCode = if (type == FridgeType.SHARED) "OLD123" else "",
          memberIds = listOf(createdBy),
          createdBy = createdBy,
          createdAt = Date(0),
          type = type)

  private fun existing(household: Household) {
    `when`(householdSnapshot.exists()).thenReturn(true)
    `when`(householdSnapshot.toObject(Household::class.java)).thenReturn(household)
  }

  private fun codeSnapshot(code: String, exists: Boolean): DocumentSnapshot {
    val snapshot = mock(DocumentSnapshot::class.java)
    `when`(snapshot.exists()).thenReturn(exists)
    `when`(transaction.get(codeReference(code))).thenReturn(snapshot)
    return snapshot
  }

  private fun codeReference(code: String) =
      codeReferences.getOrPut(code) { mock(DocumentReference::class.java) }

  private fun profileLink() = mapOf("householdId" to HOUSEHOLD_ID)

  private companion object {
    const val CREATOR = "creator"
    const val NAME = "Home"
    const val HOUSEHOLD_ID = "creator:operation-1"
    const val MAX_ATTEMPTS = 10
    const val MAX_OPERATION_ID = 128
  }
}
