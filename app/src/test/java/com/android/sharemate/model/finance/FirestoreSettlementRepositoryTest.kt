// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.firestore.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class FirestoreSettlementRepositoryTest {
  private val firestore = mock(FirebaseFirestore::class.java, RETURNS_DEEP_STUBS)
  private val document =
      firestore.collection("households").document("home").collection("settlements").document("a")
  private val repository = FirestoreSettlementRepository(firestore)
  private val payment = Settlement("a", "home", "payer", "recipient", 1)
  private val fields =
      mapOf(
          "id" to "a",
          "householdId" to "home",
          "payerId" to "payer",
          "recipientId" to "recipient",
          "amountCents" to 1L,
      )
  private val writeFields = fields + ("createdAt" to FieldValue.serverTimestamp())

  init {
    val cacheMiss =
        FirebaseFirestoreException("cache miss", FirebaseFirestoreException.Code.UNAVAILABLE)
    `when`(document.get(Source.CACHE)).thenReturn(Tasks.forException(cacheMiss))
  }

  @Test
  fun createsWithServerTimeAndExactCentAmountsIncludingTheMaximum() = runTest {
    for (amount in listOf(1L, FinanceAmounts.MAX_EXPENSE_CENTS)) {
      val payload = writeFields + ("amountCents" to amount)
      val value = payment.copy(amountCents = amount)
      `when`(document.set(payload)).thenReturn(Tasks.forResult(null))
      assertEquals(value, repository.recordSettlement(value))
      verify(document).set(payload)
    }
    verify(document, never()).get(Source.SERVER)
  }

  @Test
  fun validatesAmountsAndPathBeforeWriting() = runTest {
    for (invalid in
        listOf(
            payment.copy(amountCents = FinanceAmounts.MAX_EXPENSE_CENTS + 1),
            payment.copy(id = "other/doc"),
            payment.copy(householdId = "another/home"),
        )) {
      assertTrue(
          runCatching { repository.recordSettlement(invalid) }.exceptionOrNull()
              is IllegalArgumentException)
    }
    verifyNoInteractions(document)
  }

  @Test
  fun retryLeavesAnExistingVoidedOrPendingPaymentUntouched() = runTest {
    for (pending in listOf(true, false)) {
      val existing = snapshot(pending = pending, stored = fields + ("voidedAt" to Timestamp(42, 0)))
      `when`(document.get(Source.SERVER)).thenReturn(Tasks.forResult(existing))
      assertEquals(payment, repository.retrySettlement(payment))
    }
    verify(document, never()).set(any())
  }

  @Test
  fun retryWithAPendingCachedCreationDoesNotRequireTheServer() = runTest {
    val queued = snapshot(pending = true)
    `when`(document.get(Source.CACHE)).thenReturn(Tasks.forResult(queued))
    assertEquals(payment, repository.retrySettlement(payment))
    verify(document, never()).get(Source.SERVER)
    verify(document, never()).set(any())
  }

  @Test
  fun retryWritesOnlyAfterTheServerConfirmsAbsence() = runTest {
    val cached = snapshot()
    val absent = snapshot(exists = false)
    `when`(document.get(Source.CACHE)).thenReturn(Tasks.forResult(cached))
    `when`(document.get(Source.SERVER)).thenReturn(Tasks.forResult(absent))
    `when`(document.set(writeFields)).thenReturn(Tasks.forResult(null))
    assertEquals(payment, repository.retrySettlement(payment))
    val order = inOrder(document)
    order.verify(document).get(Source.CACHE)
    order.verify(document).get(Source.SERVER)
    order.verify(document).set(writeFields)
  }

  @Test
  fun sameIdWithADifferentAmountIsRejectedAndAnUnavailableReadDoesNotWrite() = runTest {
    val other = snapshot(stored = fields + ("amountCents" to 2L))
    val offline = FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE)
    `when`(document.get(Source.SERVER))
        .thenReturn(Tasks.forResult(other), Tasks.forException(offline))
    assertTrue(
        runCatching { repository.retrySettlement(payment) }.exceptionOrNull()
            is SettlementRejectedException)
    assertSame(offline, runCatching { repository.retrySettlement(payment) }.exceptionOrNull())
    verify(document, never()).set(any())
  }

  @Test
  fun reconcilesAPaymentConfirmedByAnotherClientDuringRetry() = runTest {
    val missing = snapshot(exists = false)
    val committed = snapshot()
    `when`(document.get(Source.SERVER))
        .thenReturn(
            Tasks.forResult(missing),
            Tasks.forResult(committed),
            Tasks.forResult(missing),
            Tasks.forResult(missing),
        )
    val denied =
        FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
    `when`(document.set(writeFields)).thenReturn(Tasks.forException(denied))
    assertEquals(payment, repository.retrySettlement(payment))
    assertSame(denied, runCatching { repository.retrySettlement(payment) }.exceptionOrNull()?.cause)
    verify(document, times(2)).set(writeFields)
  }

  @Test
  fun voidAndRestoreOnlyTouchTheVoidMarker() = runTest {
    val voiding = FieldValue.serverTimestamp()
    val restoring = FieldValue.delete()
    `when`(document.update("voidedAt", voiding)).thenReturn(Tasks.forResult(null))
    `when`(document.update("voidedAt", restoring)).thenReturn(Tasks.forResult(null))
    repository.setSettlementVoided(payment, true)
    repository.setSettlementVoided(payment, false)
    verify(document).update("voidedAt", voiding)
    verify(document).update("voidedAt", restoring)
    verifyNoMoreInteractions(document)
  }

  @Test
  fun propagatesPermissionRefusalsAndDoesNotReplayEdits() = runTest {
    for (code in
        listOf(
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
            FirebaseFirestoreException.Code.UNAUTHENTICATED,
            FirebaseFirestoreException.Code.UNAVAILABLE,
        )) {
      val reason = FirebaseFirestoreException("failed", code)
      `when`(document.update("voidedAt", FieldValue.serverTimestamp()))
          .thenReturn(Tasks.forException(reason))
      val failure = runCatching { repository.setSettlementVoided(payment, true) }.exceptionOrNull()
      if (code == FirebaseFirestoreException.Code.UNAVAILABLE) assertSame(reason, failure)
      else assertSame(reason, (failure as SettlementRejectedException).cause)
    }
    verify(document, times(3)).update("voidedAt", FieldValue.serverTimestamp())
    verify(document, never()).get(Source.SERVER)
  }

  private fun snapshot(
      exists: Boolean = true,
      pending: Boolean = false,
      stored: Map<String, Any> = fields,
  ): DocumentSnapshot {
    val metadata = mock(SnapshotMetadata::class.java)
    `when`(metadata.hasPendingWrites()).thenReturn(pending)
    return mock(DocumentSnapshot::class.java).also {
      `when`(it.exists()).thenReturn(exists)
      `when`(it.metadata).thenReturn(metadata)
      `when`(it.id).thenReturn("a")
      `when`(it.data).thenReturn(stored)
    }
  }
}
