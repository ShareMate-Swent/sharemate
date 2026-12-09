package com.android.sharemate.model.finance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.utils.FirebaseEmulator
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.Source
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExpenseChangesRulesTest {
  @Test
  fun editVoidAndRestoreUseTheLocalLedgerAndKeepTheCreationTimestamp() = runBlocking {
    withTimeout(TIMEOUT) {
      val db = FirebaseEmulator.firestore
      val payer = FirebaseEmulator.signInAs("expense-edits-${UUID.randomUUID()}")
      val home = HouseholdRepositoryFirestore(db).createHousehold("Expense edits", payer)
      val member = joinMember(home.inviteCode)
      val expense =
          SharedExpense.fromParticipants(
              UUID.randomUUID().toString(), home.id, payer, 100, listOf(member))
      val repository = FirestoreDirectExpenseRepository(db)
      repository.queueNewExpense(expense).confirmation.await().getOrThrow()
      val ref = db.document("households/${home.id}/expenses/${expense.id}")
      suspend fun read(source: Source) = ref.get(source).await().toLedgerExpense(home.id)
      val original = read(Source.SERVER)

      db.disableNetwork().await()
      val edit =
          try {
            repository.queueChange(original, ExpenseChange.Edit(150, setOf(member))).also {
              assertTrue(ref.get(Source.CACHE).await().metadata.hasPendingWrites())
              assertEquals(150L, read(Source.CACHE).totalAmountCents)
              assertFalse(it.isCompleted)
            }
          } finally {
            db.enableNetwork().await()
          }
      edit.await().getOrThrow()
      repository
          .queueChange(read(Source.SERVER), ExpenseChange.SetVoided(true))
          .await()
          .getOrThrow()
      val voided = read(Source.SERVER)
      assertNotNull(voided.voidedAt)
      assertTrue(summary(voided, payer, member).netBalancesCents.values.all { it == 0L })
      repository.queueChange(voided, ExpenseChange.SetVoided(false)).await().getOrThrow()
      val restored = read(Source.SERVER)
      assertEquals(original.createdAt, restored.createdAt)
      assertEquals(150L, restored.totalAmountCents)
      assertNull(restored.voidedAt)
      assertEquals(150L, summary(restored, payer, member).netBalancesCents[payer])
    }
  }

  @Test
  fun deniedEditRollsBackAndNonPayerCannotChangeLedger() = runBlocking {
    withTimeout(TIMEOUT) {
      val db = FirebaseEmulator.firestore
      val payer = FirebaseEmulator.signInAs("expense-rollback-${UUID.randomUUID()}")
      val home = HouseholdRepositoryFirestore(db).createHousehold("Rollback", payer)
      val expense =
          SharedExpense.fromParticipants(
              UUID.randomUUID().toString(), home.id, payer, 100, listOf(payer))
      val repository = FirestoreDirectExpenseRepository(db)
      repository.queueNewExpense(expense).confirmation.await().getOrThrow()
      val path = "households/${home.id}/expenses/${expense.id}"
      val original = db.document(path).get(Source.SERVER).await().toLedgerExpense(home.id)
      db.disableNetwork().await()
      val rejected =
          try {
            repository.queueChange(original, ExpenseChange.Edit(220, setOf("outside"))).also {
              assertEquals(
                  220L,
                  db.document(path)
                      .get(Source.CACHE)
                      .await()
                      .getLong(FinanceFields.TOTAL_AMOUNT_CENTS))
            }
          } finally {
            db.enableNetwork().await()
          }
      assertTrue(rejected.await().isFailure)
      assertEquals(original, db.document(path).get(Source.SERVER).await().toLedgerExpense(home.id))
      val member = joinMember(home.inviteCode)
      val other = FirebaseEmulator.secondClientAs("expense-member-${UUID.randomUUID()}")
      try {
        val member = checkNotNull(FirebaseAuth.getInstance(other.app).currentUser).uid
        HouseholdRepositoryFirestore(other.firestore).joinHousehold(home.inviteCode, member)
        val denied =
            FirestoreDirectExpenseRepository(other.firestore)
                .queueChange(original, ExpenseChange.SetVoided(true))
                .await()
        assertTrue(denied.isFailure)
      } finally {
        other.close()
      }

      val reserved =
          SharedExpense.fromParticipants(
              "manual-debt-${UUID.randomUUID()}", home.id, payer, 100, listOf(payer))
      assertTrue(repository.queueNewExpense(reserved).confirmation.await().isFailure)

      val forgedPayer =
          SharedExpense.fromParticipants(
              UUID.randomUUID().toString(), home.id, member, 100, listOf(payer), authorId = payer)
      assertTrue(repository.queueNewExpense(forgedPayer).confirmation.await().isFailure)
    }
  }

  private suspend fun joinMember(inviteCode: String): String =
      FirebaseEmulator.secondClientAs("expense-participant-${UUID.randomUUID()}").use { client ->
        val member = checkNotNull(FirebaseAuth.getInstance(client.app).currentUser).uid
        HouseholdRepositoryFirestore(client.firestore).joinHousehold(inviteCode, member)
        member
      }

  private fun summary(expense: SharedExpense, payer: String, member: String) =
      BalanceCalculator.calculate(
          HouseholdFinanceSnapshot(expense.householdId, listOf(expense), emptyList()),
          listOf(payer, member))

  private companion object {
    const val TIMEOUT = 30_000L
  }
}
