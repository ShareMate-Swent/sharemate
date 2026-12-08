package com.android.sharemate.model.finance

import com.android.sharemate.model.FirestoreCollections
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.*
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.*

class FirestoreReceiptExpenseRepositoryTest {
  private val firestore = mock(FirebaseFirestore::class.java)
  private val legacy = mock(ExpenseSubmissionRepository::class.java)
  private val record = mock(DocumentReference::class.java)
  private val marker = mock(DocumentReference::class.java)
  private val batch = mock(WriteBatch::class.java)
  private val expense =
      SharedExpense.fromParticipants("receipt", "home", "alice", 101, listOf("alice", "bob"))
  private var owner: String? = "alice"
  private val repository = FirestoreReceiptExpenseRepository(firestore, { owner }, legacy)

  @Before
  fun setUp() {
    stubPath(FirestoreCollections.HOUSEHOLDS, "home", FirestoreCollections.EXPENSES, record)
    stubPath(FirestoreCollections.USERS, "alice", FinanceFields.EXPENSE_SUBMISSIONS, marker)
    read(record, snapshot())
    read(marker, snapshot())
  }

  @Test
  fun missingRecordsAreSavedTogetherUnderTheOriginalId() = runTest {
    stubBatch()

    assertEquals(expense, repository.recordExpense(expense, "alice"))

    val ordered = inOrder(record, marker, batch)
    ordered.verify(record).get(Source.DEFAULT)
    ordered.verify(marker).get(Source.DEFAULT)
    ordered.verify(batch).set(record, expense.createPayload())
    ordered.verify(batch).set(marker, mapOf(FinanceFields.HOUSEHOLD_ID to expense.householdId))
    ordered.verify(batch).commit()
    verifyNoInteractions(legacy)
  }

  @Test
  fun existingExpenseAndMatchingMarkerCompleteRecoveryWithoutRewriting() = runTest {
    read(record, snapshot(exists = true))
    read(marker, snapshot(exists = true, householdId = expense.householdId))

    assertEquals(expense, repository.recordExpense(expense, "alice"))

    verify(firestore, never()).batch()
    verifyNoInteractions(legacy)
  }

  @Test
  fun expenseCommittedBetweenLookupsCompletesRecoveryWithoutRewriting() = runTest {
    `when`(marker.get(Source.DEFAULT)).thenAnswer {
      read(record, snapshot(exists = true), Source.SERVER)
      Tasks.forResult(snapshot(exists = true, householdId = expense.householdId))
    }

    assertEquals(expense, repository.recordExpense(expense, "alice"))

    val ordered = inOrder(record, marker)
    ordered.verify(record).get(Source.DEFAULT)
    ordered.verify(marker).get(Source.DEFAULT)
    ordered.verify(record).get(Source.SERVER)
    verify(firestore, never()).batch()
    verifyNoInteractions(legacy)
  }

  @Test
  fun pendingExpenseOnServerRereadKeepsRecoveryRetryable() = runTest {
    read(marker, snapshot(exists = true, householdId = expense.householdId))
    read(record, snapshot(exists = true, pending = true), Source.SERVER)

    assertEquals("Receipt expense outcome is pending", failure()?.message)
    verify(firestore, never()).batch()
    verifyNoInteractions(legacy)
  }

  @Test
  fun inconsistentOrInventoryOnlyRecordsCannotBeOverwritten() = runTest {
    read(record, snapshot(), Source.SERVER)
    val cases =
        listOf(
            snapshot(exists = true) to snapshot(),
            snapshot() to snapshot(exists = true, householdId = expense.householdId),
            snapshot(exists = true) to snapshot(exists = true, householdId = "other"),
            snapshot(exists = true) to
                snapshot(exists = true, householdId = expense.householdId, inventoryOnly = true))
    for ((recordSnapshot, markerSnapshot) in cases) {
      read(record, recordSnapshot)
      read(marker, markerSnapshot)
      assertRejected(ExpenseRejectionReason.Conflict)
    }
    verify(firestore, never()).batch()
    verifyNoInteractions(legacy)
  }

  @Test
  fun pendingOrCachedReadsCannotTriggerAnotherSubmission() = runTest {
    val cases =
        listOf(
            snapshot(pending = true) to snapshot(),
            snapshot() to snapshot(pending = true),
            snapshot(cached = true) to snapshot(),
            snapshot() to snapshot(cached = true))
    for ((recordSnapshot, markerSnapshot) in cases) {
      read(record, recordSnapshot)
      read(marker, markerSnapshot)
      assertEquals("Receipt expense outcome is pending", failure()?.message)
    }
    verify(firestore, never()).batch()
    verifyNoInteractions(legacy)
  }

  @Test
  fun queuedReceiptWithAnotherPayerUsesTheLegacySubmission() = runTest {
    val queued =
        SharedExpense.fromParticipants("receipt", "home", "bob", 101, listOf("alice", "bob"))
    `when`(legacy.recordExpense(queued, "alice")).thenReturn(queued)

    assertEquals(queued, repository.recordExpense(queued, "alice"))

    verify(legacy).recordExpense(queued, "alice")
    verify(firestore, never()).batch()
  }

  @Test
  fun migrationRejectsAnExpenseWhoseOriginalAllocationWouldChange() = runTest {
    val unevenExpense =
        SharedExpense("receipt", "home", "alice", 101, mapOf("alice" to 101L, "bob" to 0L))

    val result = runCatching { repository.recordExpense(unevenExpense, "alice") }

    assertEquals("Receipt allocation changed during migration", result.exceptionOrNull()?.message)
    verify(firestore, never()).batch()
  }

  @Test
  fun signedOutOrSwitchedAccountCannotWriteTheReceipt() = runTest {
    owner = null
    assertTrue(failure() is IllegalStateException)
    owner = "bob"
    assertTrue(failure() is IllegalStateException)
    verifyNoInteractions(firestore)

    owner = "alice"
    `when`(marker.get(Source.DEFAULT)).thenAnswer {
      owner = "bob"
      Tasks.forResult(snapshot())
    }
    assertTrue(failure() is IllegalStateException)
    verify(firestore, never()).batch()
  }

  @Test
  fun deniedCommitCanRecoverConcurrentSubmissionFromItsServerMarker() = runTest {
    stubBatch(Code.PERMISSION_DENIED)
    read(marker, snapshot(exists = true, householdId = expense.householdId), Source.SERVER)

    assertEquals(expense, repository.recordExpense(expense, "alice"))

    verify(batch).commit()
    verify(marker).get(Source.SERVER)
    verifyNoInteractions(legacy)
  }

  @Test
  fun deniedCommitAfterAccountSwitchStaysRetryableBySubmitter() = runTest {
    stubBatch()
    `when`(batch.commit()).thenAnswer {
      owner = "bob"
      Tasks.forException<Void>(error(Code.PERMISSION_DENIED))
    }

    assertTrue(failure() is IllegalStateException)
    verify(marker, never()).get(Source.SERVER)
  }

  @Test
  fun accountSwitchDuringServerMarkerReadStaysRetryableBySubmitter() = runTest {
    stubBatch(Code.PERMISSION_DENIED)
    `when`(marker.get(Source.SERVER)).thenAnswer {
      owner = "bob"
      Tasks.forException<DocumentSnapshot>(error(Code.PERMISSION_DENIED))
    }

    assertTrue(failure() is IllegalStateException)
    verify(marker).get(Source.SERVER)
  }

  @Test
  fun deniedCommitStaysRejectedWhenTheServerMarkerCannotConfirmIt() = runTest {
    stubBatch(Code.PERMISSION_DENIED)
    val unconfirmed =
        listOf(
            snapshot(exists = true, householdId = "other"),
            snapshot(exists = true, householdId = expense.householdId, pending = true),
            snapshot(exists = true, householdId = expense.householdId, inventoryOnly = true))
    for (candidate in unconfirmed) {
      read(marker, candidate, Source.SERVER)
      assertRejected(ExpenseRejectionReason.PermissionDenied)
    }
    `when`(marker.get(Source.SERVER)).thenReturn(Tasks.forException(error(Code.UNAVAILABLE)))
    assertRejected(ExpenseRejectionReason.PermissionDenied)
    verify(batch, times(unconfirmed.size + 1)).commit()
    verifyNoInteractions(legacy)
  }

  @Test
  fun cancellationDuringRecoveryRemainsCancellation() = runTest {
    stubBatch(Code.PERMISSION_DENIED)
    `when`(marker.get(Source.SERVER)).thenReturn(Tasks.forCanceled())

    assertTrue(failure() is CancellationException)
  }

  @Test
  fun otherCommitFailuresReachTheCallerWithoutRecovery() = runTest {
    stubBatch(Code.UNAUTHENTICATED)
    assertRejected(ExpenseRejectionReason.Unauthenticated)
    stubBatch(Code.INVALID_ARGUMENT)
    assertRejected(ExpenseRejectionReason.Invalid)
    val unavailable = error(Code.UNAVAILABLE)
    `when`(batch.commit()).thenReturn(Tasks.forException(unavailable))
    assertSame(unavailable, failure())
    verify(marker, never()).get(Source.SERVER)
  }

  private suspend fun failure(): Throwable? =
      runCatching { repository.recordExpense(expense, "alice") }.exceptionOrNull()

  private suspend fun assertRejected(reason: ExpenseRejectionReason) {
    val rejected = failure()
    assertTrue("Expected $reason, got $rejected", rejected is ExpenseRejectedException)
    assertEquals(reason, (rejected as ExpenseRejectedException).reason)
  }

  private fun stubBatch(code: Code? = null) {
    `when`(firestore.batch()).thenReturn(batch)
    `when`(batch.set(record, expense.createPayload())).thenReturn(batch)
    `when`(batch.set(marker, mapOf(FinanceFields.HOUSEHOLD_ID to expense.householdId)))
        .thenReturn(batch)
    `when`(batch.commit())
        .thenReturn(code?.let { Tasks.forException(error(it)) } ?: Tasks.forResult(null))
  }

  private fun error(code: Code) = FirebaseFirestoreException(code.name, code)

  private fun read(
      reference: DocumentReference,
      snapshot: DocumentSnapshot,
      source: Source = Source.DEFAULT
  ) {
    `when`(reference.get(source)).thenReturn(Tasks.forResult(snapshot))
  }

  private fun snapshot(
      exists: Boolean = false,
      householdId: String? = null,
      pending: Boolean = false,
      cached: Boolean = false,
      inventoryOnly: Boolean? = null,
  ): DocumentSnapshot {
    val metadata = mock(SnapshotMetadata::class.java)
    `when`(metadata.hasPendingWrites()).thenReturn(pending)
    `when`(metadata.isFromCache).thenReturn(cached)
    return mock(DocumentSnapshot::class.java).also {
      `when`(it.metadata).thenReturn(metadata)
      `when`(it.exists()).thenReturn(exists)
      `when`(it.getString(FinanceFields.HOUSEHOLD_ID)).thenReturn(householdId)
      `when`(it.getBoolean(FinanceFields.INVENTORY_ONLY)).thenReturn(inventoryOnly)
    }
  }

  private fun stubPath(
      collection: String,
      id: String,
      subcollection: String,
      target: DocumentReference
  ) {
    val root = mock(CollectionReference::class.java)
    val parent = mock(DocumentReference::class.java)
    val child = mock(CollectionReference::class.java)
    `when`(firestore.collection(collection)).thenReturn(root)
    `when`(root.document(id)).thenReturn(parent)
    `when`(parent.collection(subcollection)).thenReturn(child)
    `when`(child.document(expense.id)).thenReturn(target)
  }
}
