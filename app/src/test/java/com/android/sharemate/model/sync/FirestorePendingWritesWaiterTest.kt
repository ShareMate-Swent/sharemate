// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** [FirestorePendingWritesWaiter] hands the SDK's wait to the caller and keeps its failure. */
class FirestorePendingWritesWaiterTest {
  private val firestore = mock(FirebaseFirestore::class.java)
  private var requested = 0

  private fun waiter() = FirestorePendingWritesWaiter {
    requested++
    firestore
  }

  @Test
  fun doesNotTouchFirestoreUntilAWaitStarts() {
    waiter()
    assertEquals(0, requested)
  }

  @Test
  fun returnsWhenTheSdkReportsNoQueuedWriteLeft() = runTest {
    `when`(firestore.waitForPendingWrites()).thenReturn(Tasks.forResult(null))
    waiter().awaitPendingWrites()
    verify(firestore).waitForPendingWrites()
    assertEquals(1, requested)
  }

  @Test
  fun failsWithTheErrorOfTheSdkWhenTheWaitIsCancelled() = runTest {
    val cancelled =
        FirebaseFirestoreException(
            "cancelled by a user change", FirebaseFirestoreException.Code.CANCELLED)
    `when`(firestore.waitForPendingWrites()).thenReturn(Tasks.forException(cancelled))
    val failure = runCatching { waiter().awaitPendingWrites() }.exceptionOrNull()
    assertTrue(failure is FirebaseFirestoreException)
    assertSame(cancelled, failure)
  }
}
