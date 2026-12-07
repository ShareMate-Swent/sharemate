package com.android.sharemate.model.finance

import com.android.sharemate.model.FirestoreCollections
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import java.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.*

class FirestoreDirectExpenseRepositoryTest {
  private val firestore = mock(FirebaseFirestore::class.java)
  private val document = mock(DocumentReference::class.java)
  private val repository = FirestoreDirectExpenseRepository(firestore)
  private val queuedWrite = TaskCompletionSource<Void>()
  private val expense = newExpense()
  private val expectedPayload =
      mapOf(
          FinanceFields.ID to EXPENSE_ID,
          FinanceFields.HOUSEHOLD_ID to HOUSEHOLD_ID,
          FinanceFields.PAID_BY to PAYER_ID,
          FinanceFields.AUTHOR_ID to PAYER_ID,
          FinanceFields.TOTAL_AMOUNT_CENTS to TOTAL_CENTS,
          FinanceFields.PARTICIPANTS to listOf(PAYER_ID, OTHER_MEMBER_ID),
          FinanceFields.CREATED_AT to FieldValue.serverTimestamp(),
      )

  @Before
  fun setUp() {
    val households = mock(CollectionReference::class.java)
    val household = mock(DocumentReference::class.java)
    val expenses = mock(CollectionReference::class.java)
    `when`(firestore.collection(FirestoreCollections.HOUSEHOLDS)).thenReturn(households)
    `when`(households.document(HOUSEHOLD_ID)).thenReturn(household)
    `when`(household.collection(FirestoreCollections.EXPENSES)).thenReturn(expenses)
    `when`(expenses.document(EXPENSE_ID)).thenReturn(document)
    `when`(document.set(expectedPayload)).thenReturn(queuedWrite.task)
  }

  @Test
  fun newExpenseQueuesExactPayloadWithoutWaitingForConfirmation() = runTest {
    val result = repository.queueNewExpense(expense)

    verify(document).set(expectedPayload)
    verifyNoMoreInteractions(document)
    assertFalse(result.confirmation.isCompleted)

    queuedWrite.setResult(null)
    assertTrue(result.confirmation.await().isSuccess)
  }

  @Test
  fun expenseChangesWriteOnlyTheFieldsTheyOwnAndReportServerRejection() = runTest {
    val active = newExpense(createdAt = Instant.EPOCH)
    val voided = newExpense(createdAt = Instant.EPOCH, voidedAt = Instant.ofEpochSecond(1))
    val edits =
        listOf(
            Triple(
                active,
                ExpenseChange.Edit(200, setOf(PAYER_ID, OTHER_MEMBER_ID)),
                mapOf(FinanceFields.TOTAL_AMOUNT_CENTS to 200L)),
            Triple(
                active,
                ExpenseChange.Edit(TOTAL_CENTS, setOf(PAYER_ID)),
                mapOf(FinanceFields.PARTICIPANTS to listOf(PAYER_ID))),
            Triple(
                active,
                ExpenseChange.SetVoided(true),
                mapOf(FinanceFields.VOIDED_AT to FieldValue.serverTimestamp())),
            Triple(
                voided,
                ExpenseChange.SetVoided(false),
                mapOf(FinanceFields.VOIDED_AT to FieldValue.delete())))
    val denied =
        FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
    for ((record, change, fields) in edits) {
      val write = TaskCompletionSource<Void>()
      `when`(document.update(fields)).thenReturn(write.task)
      val confirmation = repository.queueChange(record, change)
      assertFalse(confirmation.isCompleted)
      write.setException(denied)
      assertSame(denied, confirmation.await().exceptionOrNull())
      verify(document).update(fields)
    }
  }

  @Test
  fun invalidExpenseChangesNeverReachFirestoreUpdate() {
    val active = newExpense(createdAt = Instant.EPOCH)
    val voided = newExpense(createdAt = Instant.EPOCH, voidedAt = Instant.ofEpochSecond(1))
    val participants = setOf(PAYER_ID, OTHER_MEMBER_ID)
    val cases =
        listOf(
            newExpense() to ExpenseChange.SetVoided(true),
            voided to ExpenseChange.SetVoided(true),
            active to ExpenseChange.SetVoided(false),
            voided to ExpenseChange.Edit(200, participants),
            active to ExpenseChange.Edit(TOTAL_CENTS, participants),
            active to ExpenseChange.Edit(0, participants),
            active to ExpenseChange.Edit(FinanceAmounts.MAX_EXPENSE_CENTS + 1, participants))
    for ((record, change) in cases) {
      assertThrows(IllegalArgumentException::class.java) { repository.queueChange(record, change) }
    }
    verify(document, never()).update(anyMap<String, Any>())
  }

  @Test
  fun debtorAuthoredExpenseKeepsAuthorSeparateFromPayer() {
    val debt =
        SharedExpense.fromParticipants(
            EXPENSE_ID,
            HOUSEHOLD_ID,
            PAYER_ID,
            TOTAL_CENTS,
            listOf(OTHER_MEMBER_ID),
            authorId = OTHER_MEMBER_ID)
    val payload =
        expectedPayload +
            mapOf(
                FinanceFields.AUTHOR_ID to OTHER_MEMBER_ID,
                FinanceFields.PARTICIPANTS to listOf(OTHER_MEMBER_ID))
    `when`(document.set(payload)).thenReturn(queuedWrite.task)

    repository.queueNewExpense(debt)

    verify(document).set(payload)
  }

  @Test
  fun explicitRefusalReachesCallerWithoutReadOrRetry() = runTest {
    val attempt = repository.queueNewExpense(expense)
    val denied =
        FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)

    queuedWrite.setException(denied)

    assertSame(denied, attempt.confirmation.await().exceptionOrNull())
    verify(document).set(expectedPayload)
    verifyNoMoreInteractions(document)
  }

  @Test
  fun existingServerDocumentCountsAsSuccessWithoutReadingOrReplacingItsFields() = runTest {
    val existing = stubSnapshot(exists = true)

    assertEquals(ExpenseCreation.Confirmed, repository.recoverExpense(expense))

    verify(existing, never()).getData()
    verify(document).get(Source.DEFAULT)
    verifyNoMoreInteractions(document)
  }

  @Test
  fun missingServerDocumentIsQueuedOnceUnderOriginalIdAndPayload() = runTest {
    stubSnapshot(exists = false)

    val result = repository.recoverExpense(expense) as ExpenseCreation.Queued
    assertFalse(result.confirmation.isCompleted)
    queuedWrite.setResult(null)
    assertTrue(result.confirmation.await().isSuccess)

    val order = inOrder(document)
    order.verify(document).get(Source.DEFAULT)
    order.verify(document).set(expectedPayload)
    order.verifyNoMoreInteractions()
  }

  @Test
  fun sdkPendingWriteWinsOverExistenceAndCacheMetadataOnRecovery() = runTest {
    stubSnapshot(exists = true, pending = true, fromCache = true)
    assertEquals(ExpenseCreation.Pending, repository.recoverExpense(expense))
    stubSnapshot(exists = true, pending = true, fromCache = false)
    assertEquals(ExpenseCreation.Pending, repository.recoverExpense(expense))
    verify(document, never()).set(expectedPayload)
  }

  @Test
  fun overlappingRecoveriesDoNotBothQueueAnExpense() = runTest {
    val missing = stubSnapshot(exists = false)
    val pending = stubSnapshot(exists = true, pending = true)
    val firstRead = TaskCompletionSource<DocumentSnapshot>()
    `when`(document.get(Source.DEFAULT)).thenReturn(firstRead.task, Tasks.forResult(pending))

    val first = async(start = CoroutineStart.UNDISPATCHED) { repository.recoverExpense(expense) }
    val second = async(start = CoroutineStart.UNDISPATCHED) { repository.recoverExpense(expense) }
    verify(document).get(Source.DEFAULT)

    firstRead.setResult(missing)
    assertTrue(first.await() is ExpenseCreation.Queued)
    assertEquals(ExpenseCreation.Pending, second.await())
    verify(document).set(expectedPayload)
  }

  @Test
  fun cachedPresenceOrAbsenceCannotFinishOrRetryRecovery() = runTest {
    for (exists in listOf(false, true)) {
      stubSnapshot(exists = exists, fromCache = true)
      assertEquals(ExpenseCreation.Unconfirmed, repository.recoverExpense(expense))
    }
    verify(document, never()).set(expectedPayload)
  }

  @Test
  fun inconclusiveReadErrorIsPropagatedWithoutQueuingAnotherWrite() = runTest {
    val error =
        FirebaseFirestoreException("unavailable", FirebaseFirestoreException.Code.UNAVAILABLE)
    `when`(document.get(Source.DEFAULT)).thenReturn(Tasks.forException(error))

    assertSame(error, runCatching { repository.recoverExpense(expense) }.exceptionOrNull())
    verify(document).get(Source.DEFAULT)
    verifyNoMoreInteractions(document)
  }

  @Test
  fun invalidCreateInputsFailBeforeFirestoreAccess() = runTest {
    val legacy =
        SharedExpense(
            EXPENSE_ID, HOUSEHOLD_ID, PAYER_ID, TOTAL_CENTS, mapOf(PAYER_ID to TOTAL_CENTS))
    val invalidExpenses =
        listOf(
            legacy,
            newExpense(id = "$EXPENSE_ID/extra"),
            newExpense(householdId = "$HOUSEHOLD_ID/extra"),
            newExpense(createdAt = Instant.EPOCH),
            newExpense(voidedAt = Instant.EPOCH),
        )

    for (invalid in invalidExpenses) {
      assertThrows(IllegalArgumentException::class.java) { repository.queueNewExpense(invalid) }
      assertTrue(
          runCatching { repository.recoverExpense(invalid) }.exceptionOrNull()
              is IllegalArgumentException)
    }
    verifyNoInteractions(firestore)
  }

  private fun stubSnapshot(
      exists: Boolean,
      pending: Boolean = false,
      fromCache: Boolean = false,
  ): DocumentSnapshot {
    val snapshot = mock(DocumentSnapshot::class.java)
    val metadata = mock(SnapshotMetadata::class.java)
    `when`(snapshot.metadata).thenReturn(metadata)
    `when`(metadata.hasPendingWrites()).thenReturn(pending)
    `when`(metadata.isFromCache).thenReturn(fromCache)
    `when`(snapshot.exists()).thenReturn(exists)
    `when`(document.get(Source.DEFAULT)).thenReturn(Tasks.forResult(snapshot))
    return snapshot
  }

  private fun newExpense(
      id: String = EXPENSE_ID,
      householdId: String = HOUSEHOLD_ID,
      createdAt: Instant? = null,
      voidedAt: Instant? = null,
  ): SharedExpense =
      SharedExpense.fromParticipants(
          id,
          householdId,
          PAYER_ID,
          TOTAL_CENTS,
          listOf(OTHER_MEMBER_ID, PAYER_ID),
          createdAt = createdAt,
          voidedAt = voidedAt,
      )

  private companion object {
    const val EXPENSE_ID = "expense"
    const val HOUSEHOLD_ID = "home"
    const val PAYER_ID = "alice"
    const val OTHER_MEMBER_ID = "bob"
    const val TOTAL_CENTS = 101L
  }
}
