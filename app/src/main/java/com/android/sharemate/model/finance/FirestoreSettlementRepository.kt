// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.finance.FinanceFields.AMOUNT_CENTS
import com.android.sharemate.model.finance.FinanceFields.CREATED_AT
import com.android.sharemate.model.finance.FinanceFields.HOUSEHOLD_ID
import com.android.sharemate.model.finance.FinanceFields.ID
import com.android.sharemate.model.finance.FinanceFields.PAYER_ID
import com.android.sharemate.model.finance.FinanceFields.RECIPIENT_ID
import com.android.sharemate.model.finance.FinanceFields.VOIDED_AT
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await

/** Queues settlements on the same Firestore instance that observes the household ledger. */
class FirestoreSettlementRepository(private val firestore: FirebaseFirestore) :
    SettlementRepository {
  override suspend fun recordSettlement(settlement: Settlement): Settlement {
    require(FinanceAmounts.isValidSettlementAmount(settlement.amountCents))
    val fields =
        mapOf(
            ID to settlement.id,
            HOUSEHOLD_ID to settlement.householdId,
            PAYER_ID to settlement.payerId,
            RECIPIENT_ID to settlement.recipientId,
            AMOUNT_CENTS to settlement.amountCents,
            CREATED_AT to FieldValue.serverTimestamp(),
        )
    // Rules allow this full write only as a creation. Existing documents are never overwritten.
    mapRefusal { document(settlement).set(fields).await() }
    return settlement
  }

  override suspend fun retrySettlement(settlement: Settlement): Settlement {
    val reference = document(settlement)
    val cached = cachedRecord(reference)
    if (cached?.metadata?.hasPendingWrites() == true && matchesExisting(cached, settlement))
        return settlement
    if (isAlreadyRecorded(reference, settlement)) return settlement
    return try {
      recordSettlement(settlement)
    } catch (refusal: SettlementRejectedException) {
      // A second device may have committed the same ID between the read and the create.
      val committed =
          try {
            isAlreadyRecorded(reference, settlement)
          } catch (check: FirebaseFirestoreException) {
            refusal.addSuppressed(check)
            false
          }
      if (committed) settlement else throw refusal
    }
  }

  override suspend fun setSettlementVoided(settlement: Settlement, voided: Boolean) {
    mapRefusal {
      document(settlement)
          .update(VOIDED_AT, if (voided) FieldValue.serverTimestamp() else FieldValue.delete())
          .await()
    }
  }

  private suspend fun isAlreadyRecorded(
      reference: DocumentReference,
      settlement: Settlement,
  ): Boolean = mapRefusal {
    // A cache miss cannot establish absence. SERVER also includes any pending local creation.
    matchesExisting(reference.get(Source.SERVER).await(), settlement)
  }

  private suspend fun cachedRecord(reference: DocumentReference): DocumentSnapshot? =
      try {
        reference.get(Source.CACHE).await()
      } catch (error: FirebaseFirestoreException) {
        if (error.code != FirebaseFirestoreException.Code.UNAVAILABLE) throw error
        null
      }

  private fun matchesExisting(snapshot: DocumentSnapshot, settlement: Settlement): Boolean {
    if (!snapshot.exists()) return false
    if (!snapshot.toLedgerSettlement(settlement.householdId).matchesOperation(settlement))
        throw SettlementRejectedException()
    return true
  }

  private fun document(settlement: Settlement): DocumentReference {
    require('/' !in settlement.householdId && '/' !in settlement.id)
    return firestore
        .collection(FirestoreCollections.HOUSEHOLDS)
        .document(settlement.householdId)
        .collection(FirestoreCollections.SETTLEMENTS)
        .document(settlement.id)
  }

  private suspend inline fun <T> mapRefusal(action: () -> T): T =
      try {
        action()
      } catch (error: FirebaseFirestoreException) {
        when (error.code) {
          FirebaseFirestoreException.Code.PERMISSION_DENIED,
          FirebaseFirestoreException.Code.UNAUTHENTICATED,
          FirebaseFirestoreException.Code.INVALID_ARGUMENT,
          FirebaseFirestoreException.Code.NOT_FOUND,
          FirebaseFirestoreException.Code.ALREADY_EXISTS,
          FirebaseFirestoreException.Code.FAILED_PRECONDITION ->
              throw SettlementRejectedException(error)
          else -> throw error
        }
      }
}
