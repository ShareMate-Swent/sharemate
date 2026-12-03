// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** Checks that the Application configures Firestore during startup. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ShareMateApplicationTest {
  @Test
  fun applicationConfiguresFirestoreAtStartup() {
    val firebaseApp = mock(FirebaseApp::class.java)
    val firestore = mock(FirebaseFirestore::class.java)
    mockStatic(FirebaseApp::class.java).use { firebaseAppStatic ->
      firebaseAppStatic
          .`when`<FirebaseApp> { FirebaseApp.initializeApp(any()) }
          .thenReturn(firebaseApp)
      mockStatic(FirebaseFirestore::class.java).use { firestoreStatic ->
        firestoreStatic
            .`when`<FirebaseFirestore> { FirebaseFirestore.getInstance() }
            .thenReturn(firestore)

        ShareMateApplication().onCreate()

        verify(firestore).firestoreSettings = any()
      }
    }
  }

  @Test
  fun skipsFirestoreWhenFirebaseIsUnavailable() {
    mockStatic(FirebaseApp::class.java).use { firebaseAppStatic ->
      firebaseAppStatic.`when`<FirebaseApp> { FirebaseApp.initializeApp(any()) }.thenReturn(null)
      mockStatic(FirebaseFirestore::class.java).use { firestoreStatic ->
        ShareMateApplication().onCreate()

        firestoreStatic.verifyNoInteractions()
      }
    }
  }

  @Test
  fun logsLateConfigurationFailureAndKeepsStartupRunning() {
    val firebaseApp = mock(FirebaseApp::class.java)
    val firestore = mock(FirebaseFirestore::class.java)
    val failure = IllegalStateException("Firestore already started")
    doThrow(failure).`when`(firestore).firestoreSettings = any()
    mockStatic(FirebaseApp::class.java).use { firebaseAppStatic ->
      firebaseAppStatic
          .`when`<FirebaseApp> { FirebaseApp.initializeApp(any()) }
          .thenReturn(firebaseApp)
      mockStatic(FirebaseFirestore::class.java).use { firestoreStatic ->
        firestoreStatic
            .`when`<FirebaseFirestore> { FirebaseFirestore.getInstance() }
            .thenReturn(firestore)

        ShareMateApplication().onCreate()
      }
    }

    val error = ShadowLog.getLogs().last { it.tag == "FirestoreCache" }
    assertEquals(android.util.Log.ERROR, error.type)
    assertEquals(
        "Could not configure persistent cache; keeping existing Firestore settings", error.msg)
    assertSame(failure, error.throwable)
  }
}
