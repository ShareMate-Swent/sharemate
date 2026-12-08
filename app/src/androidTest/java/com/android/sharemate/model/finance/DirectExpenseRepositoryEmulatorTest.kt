package com.android.sharemate.model.finance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.utils.FirebaseEmulator
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DirectExpenseRepositoryEmulatorTest {
  private val firestore = FirebaseEmulator.firestore
  private val repository = FirestoreDirectExpenseRepository(firestore)
  private val households = HouseholdRepositoryFirestore(firestore)

  @Before fun setUp() = FirebaseEmulator.clear()

  @After fun tearDown() = FirebaseEmulator.clear()

  @Test
  fun offlineCreateIsPendingAndReconnectCreatesOneRecord() = runBlocking {
    withTimeout(TIMEOUT_MS) {
      val expense = newExpense()
      val document = reference(expense)
      firestore.disableNetwork().await()
      val queued =
          try {
            repository.queueNewExpense(expense).also {
              val local = document.get(Source.CACHE).await()
              assertTrue(local.exists())
              assertTrue(local.metadata.hasPendingWrites())
              assertFalse(it.confirmation.isCompleted)
              val recreatedRepository = FirestoreDirectExpenseRepository(firestore)
              assertEquals(ExpenseCreation.Pending, recreatedRepository.recoverExpense(expense))
            }
          } finally {
            firestore.enableNetwork().await()
          }

      queued.confirmation.await().getOrThrow()
      val committed = document.get(Source.SERVER).await()
      assertNotNull(committed.getTimestamp(FinanceFields.CREATED_AT))
      assertEquals(ExpenseCreation.Confirmed, repository.recoverExpense(expense))
      assertEquals(
          listOf(expense.id), document.parent.get(Source.SERVER).await().documents.map { it.id })
    }
  }

  @Test
  fun recoveryPreservesAnExpenseThatWasEditedAndVoidedAfterCreation() = runBlocking {
    withTimeout(TIMEOUT_MS) {
      val expense = newExpense()
      val document = reference(expense)
      repository.queueNewExpense(expense).confirmation.await().getOrThrow()
      val createdAt = document.get(Source.SERVER).await().getTimestamp(FinanceFields.CREATED_AT)
      assertNotNull(createdAt)
      document.update(FinanceFields.TOTAL_AMOUNT_CENTS, EDITED_TOTAL_CENTS).await()
      document.update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()).await()

      assertEquals(ExpenseCreation.Confirmed, repository.recoverExpense(expense))
      val recovered = document.get(Source.SERVER).await()
      assertEquals(createdAt, recovered.getTimestamp(FinanceFields.CREATED_AT))
      assertEquals(EDITED_TOTAL_CENTS, recovered.getLong(FinanceFields.TOTAL_AMOUNT_CENTS))
      assertNotNull(recovered.getTimestamp(FinanceFields.VOIDED_AT))
    }
  }

  @Test
  fun restartingFirestoreReplaysThePersistedCreateWithoutAnotherSubmission() = runBlocking {
    withTimeout(TIMEOUT_MS) {
      val client = FirebaseEmulator.secondClientAs(OWNER)
      var activeFirestore = client.firestore
      try {
        val payer = checkNotNull(FirebaseAuth.getInstance(client.app).currentUser).uid
        val household =
            HouseholdRepositoryFirestore(activeFirestore).createHousehold(HOUSEHOLD_NAME, payer)
        val expense =
            SharedExpense.fromParticipants(
                UUID.randomUUID().toString(), household.id, payer, TOTAL_CENTS, listOf(payer))
        activeFirestore.disableNetwork().await()
        val queued = FirestoreDirectExpenseRepository(activeFirestore).queueNewExpense(expense)
        assertTrue(
            reference(expense, activeFirestore)
                .get(Source.CACHE)
                .await()
                .metadata
                .hasPendingWrites())
        assertFalse(queued.confirmation.isCompleted)

        activeFirestore.terminate().await()
        activeFirestore =
            FirebaseFirestore.getInstance(client.app).apply {
              useEmulator(FirebaseEmulator.HOST, FirebaseEmulator.FIRESTORE_PORT)
            }
        val document = reference(expense, activeFirestore)
        assertTrue(document.get(Source.CACHE).await().exists())
        activeFirestore.waitForPendingWrites().await()

        assertEquals(
            ExpenseCreation.Confirmed,
            FirestoreDirectExpenseRepository(activeFirestore).recoverExpense(expense))
        assertEquals(
            listOf(expense.id), document.parent.get(Source.SERVER).await().documents.map { it.id })
      } finally {
        activeFirestore.terminate().await()
        client.app.delete()
      }
    }
  }

  @Test
  fun serverRefusalOfAnExpenseOutsideTheHouseholdReachesCaller() = runBlocking {
    withTimeout(TIMEOUT_MS) {
      val expense = newExpense()
      val outsider = FirebaseEmulator.signInAs(OUTSIDER)
      val forged =
          SharedExpense.fromParticipants(
              expense.id, expense.householdId, outsider, TOTAL_CENTS, listOf(outsider))

      val rejection = repository.queueNewExpense(forged).confirmation.await().exceptionOrNull()
      assertEquals(
          FirebaseFirestoreException.Code.PERMISSION_DENIED,
          (rejection as? FirebaseFirestoreException)?.code)
      FirebaseEmulator.signInAs(OWNER)
      assertFalse(reference(expense).get(Source.SERVER).await().exists())
    }
  }

  private suspend fun newExpense(): SharedExpense {
    val payer = FirebaseEmulator.signInAs(OWNER)
    val household = households.createHousehold(HOUSEHOLD_NAME, payer)
    return SharedExpense.fromParticipants(
        UUID.randomUUID().toString(), household.id, payer, TOTAL_CENTS, listOf(payer))
  }

  private fun reference(
      expense: SharedExpense,
      client: FirebaseFirestore = firestore,
  ): DocumentReference =
      client
          .collection(FirestoreCollections.HOUSEHOLDS)
          .document(expense.householdId)
          .collection(FirestoreCollections.EXPENSES)
          .document(expense.id)

  private companion object {
    const val OWNER = "owner"
    const val OUTSIDER = "outsider"
    const val HOUSEHOLD_NAME = "Home"
    const val TOTAL_CENTS = 100L
    const val EDITED_TOTAL_CENTS = 200L
    const val TIMEOUT_MS = 20_000L
  }
}
