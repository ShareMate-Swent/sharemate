// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/**
 * Suspends until every write the app has queued is acknowledged by the server. It covers writes
 * that no listener observes, such as writes kept from a previous run.
 */
fun interface PendingWritesWaiter {
  /**
   * Returns when no queued write is left, at once when there is none. It stays suspended while
   * offline. It fails when the SDK cancels the wait, for example when the signed-in user changes.
   */
  suspend fun awaitPendingWrites()
}

/**
 * [PendingWritesWaiter] backed by [FirebaseFirestore.waitForPendingWrites].
 *
 * @param firestore Gives the Firestore instance when a wait starts, so nothing touches Firebase
 *   when the waiter is built.
 */
class FirestorePendingWritesWaiter(private val firestore: () -> FirebaseFirestore) :
    PendingWritesWaiter {
  override suspend fun awaitPendingWrites() {
    firestore().waitForPendingWrites().await()
  }
}
