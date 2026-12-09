// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.finance.FinanceFields.HOUSEHOLD_ID
import com.google.firebase.firestore.*
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*

/**
 * Publishes ledger snapshots after all affected Firestore listeners have fired. Cached or pending
 * data is provisional ([HouseholdFinanceSnapshot.isSynced] is false). Direct writes reach these
 * same listeners before the server responds.
 */
class FirestoreHouseholdFinanceRepository(
    private val firestore: FirebaseFirestore,
    private val settlements: SettlementRepository,
) : HouseholdFinanceRepository, SettlementRepository by settlements {
  override fun observeExpenseSubmissions(householdId: String, userId: String): Flow<Set<String>> =
      firestore
          .collection(FirestoreCollections.USERS)
          .document(userId)
          .collection(FirestoreCollections.EXPENSE_SUBMISSIONS)
          .whereEqualTo(HOUSEHOLD_ID, householdId)
          .snapshots()
          .map { snapshot -> snapshot.documents.map { it.id }.toSet() }
          .distinctUntilChanged()

  override fun observeHouseholdFinances(householdId: String): Flow<HouseholdFinanceSnapshot> {
    require(householdId.isNotBlank() && '/' !in householdId)
    return callbackFlow {
          val collector = FinanceSnapshotCollector(householdId, { trySend(it) }, { close(it) })
          val registrations = mutableListOf<ListenerRegistration>()
          val household =
              firestore.collection(FirestoreCollections.HOUSEHOLDS).document(householdId)
          try {
            registrations +=
                household.addSnapshotListener(MetadataChanges.INCLUDE, collector::onParent)
            registrations +=
                household
                    .collection(FirestoreCollections.EXPENSES)
                    .addSnapshotListener(MetadataChanges.INCLUDE, collector::onExpenses)
            registrations +=
                household
                    .collection(FirestoreCollections.SETTLEMENTS)
                    .addSnapshotListener(MetadataChanges.INCLUDE, collector::onPayments)
            registrations += firestore.addSnapshotsInSyncListener(collector::onSync)
            awaitClose {}
          } finally {
            registrations.forEach { it.remove() }
          }
        }
        .buffer(Channel.CONFLATED)
        .distinctUntilChanged()
  }
}

/** Holds one subscription's latest sources; publication happens only at the SDK sync boundary. */
private class FinanceSnapshotCollector(
    private val householdId: String,
    private val publish: (HouseholdFinanceSnapshot) -> Unit,
    private val fail: (Throwable) -> Unit,
) {
  private var parent: DocumentSnapshot? = null
  private var expenses: QuerySnapshot? = null
  private var payments: QuerySnapshot? = null
  private var failed = false

  fun onParent(value: DocumentSnapshot?, error: FirebaseFirestoreException?) = receive {
    if (error != null) throw error
    parent =
        checkNotNull(value) { "Missing household snapshot" }.also { it.requireSharedHousehold() }
  }

  fun onExpenses(value: QuerySnapshot?, error: FirebaseFirestoreException?) = receive {
    if (error != null) throw error
    expenses = checkNotNull(value) { "Missing expenses snapshot" }
  }

  fun onPayments(value: QuerySnapshot?, error: FirebaseFirestoreException?) = receive {
    if (error != null) throw error
    payments = checkNotNull(value) { "Missing settlements snapshot" }
  }

  fun onSync() = receive {
    val currentParent = parent ?: return@receive
    val currentExpenses = expenses ?: return@receive
    val currentPayments = payments ?: return@receive
    val invalid = mutableListOf<String>()
    publish(
        HouseholdFinanceSnapshot(
            householdId,
            parseRecords(currentExpenses.documents, FirestoreCollections.EXPENSES, invalid) {
              it.toLedgerExpense(householdId)
            },
            parseRecords(currentPayments.documents, FirestoreCollections.SETTLEMENTS, invalid) {
              it.toLedgerSettlement(householdId)
            },
            isSynced =
                currentParent.metadata.isServerConfirmed() &&
                    currentExpenses.metadata.isServerConfirmed() &&
                    currentPayments.metadata.isServerConfirmed(),
            invalidRecordPaths = invalid,
            pendingSettlementIds =
                if (currentPayments.metadata.hasPendingWrites()) {
                  currentPayments.documents
                      .filter { it.metadata.hasPendingWrites() }
                      .map { it.id }
                      .toSet()
                } else emptySet(),
            pendingExpenseIds =
                currentExpenses.documents
                    .filter { it.metadata.hasPendingWrites() }
                    .mapTo(mutableSetOf()) { it.id },
            hasPendingWrites =
                currentExpenses.metadata.hasPendingWrites() ||
                    currentPayments.metadata.hasPendingWrites(),
        ))
  }

  private fun <T> parseRecords(
      documents: List<DocumentSnapshot>,
      collection: String,
      invalid: MutableList<String>,
      parse: (DocumentSnapshot) -> T,
  ): List<T> =
      documents.mapNotNull { document ->
        try {
          parse(document)
        } catch (error: Exception) {
          val path = "$collection/${document.id}"
          invalid += path
          logger.log(Level.WARNING, "Skipping invalid ledger record at $path", error)
          null
        }
      }

  private inline fun receive(action: () -> Unit) {
    if (failed) return
    try {
      action()
    } catch (error: Exception) {
      failed = true
      logger.warning("Finance ledger observation failed: ${error.javaClass.simpleName}")
      fail(error)
    }
  }

  private companion object {
    val logger = Logger.getLogger(FinanceSnapshotCollector::class.java.name)
  }
}
