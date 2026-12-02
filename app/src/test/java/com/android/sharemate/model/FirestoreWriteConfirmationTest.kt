// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model

import com.google.android.gms.tasks.OnCompleteListener
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

class FirestoreWriteConfirmationTest {

  @Test
  fun anAcceptedWriteIsConfirmed() = runTest {
    assertTrue(Tasks.forResult<Void>(null).serverConfirmation().await().isSuccess)
  }

  @Test
  fun aRefusedWriteGivesTheServerError() = runTest {
    val refusal = IOException("denied")

    assertEquals(
        refusal, Tasks.forException<Void>(refusal).serverConfirmation().await().exceptionOrNull())
  }

  @Test
  fun aCancelledWriteGivesAnErrorInsteadOfStayingPending() = runTest {
    assertTrue(Tasks.forCanceled<Void>().serverConfirmation().await().isFailure)
  }

  /** A failed task that gives no exception, as the SDK may do for a cancelled write. */
  @Test
  fun aFailureWithoutAReasonGivesTheCancelledError() = runTest {
    val task =
        mock(Task::class.java) {
          if (it.method.name == "addOnCompleteListener") {
            @Suppress("UNCHECKED_CAST")
            (it.arguments[1] as OnCompleteListener<Any?>).onComplete(it.mock as Task<Any?>)
          }
          if (it.method.name == "isSuccessful") false else null
        }

    assertEquals(
        WRITE_CANCELLED_MESSAGE, task.serverConfirmation().await().exceptionOrNull()?.message)
  }

  @Test
  fun aWriteTheServerHasNotAnsweredStaysPending() {
    val server = TaskCompletionSource<Void>()

    val confirmation = server.task.serverConfirmation()

    assertFalse(confirmation.isCompleted)
    server.setResult(null)
    assertTrue(confirmation.isCompleted)
  }
}
