// Co-authored-by: Codex
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
package com.android.sharemate.model.auth

import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserInfo
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.*

class FirebaseAuthRepositoryUnitTest {
  private val auth = mock(FirebaseAuth::class.java)
  private val pseudoRepository = mock(PseudoRepository::class.java)
  private val repository = FirebaseAuthRepository(auth, pseudoRepository)

  @Test
  fun capturedSessionRemainsValidWhileTheOriginalUserIsSignedIn() {
    val originalUser = mock(FirebaseUser::class.java)
    `when`(originalUser.uid).thenReturn("receipt-owner")
    `when`(auth.currentUser).thenReturn(originalUser)

    val isCurrentSession = auth.captureSessionGuard("receipt-owner")

    assertTrue(isCurrentSession())
  }

  @Test
  fun capturedSessionBecomesInvalidAfterSignOutOrSameAccountSignIn() {
    val originalUser = mock(FirebaseUser::class.java)
    val replacementUser = mock(FirebaseUser::class.java)
    `when`(originalUser.uid).thenReturn("receipt-owner")
    `when`(replacementUser.uid).thenReturn("receipt-owner")
    `when`(auth.currentUser).thenReturn(originalUser)
    val isCurrentSession = auth.captureSessionGuard("receipt-owner")

    `when`(auth.currentUser).thenReturn(null)
    assertFalse(isCurrentSession())

    `when`(auth.currentUser).thenReturn(replacementUser)
    assertFalse(isCurrentSession())
  }

  @Test
  fun capturedSessionIsInvalidWhenAnotherAccountIsSignedIn() {
    val otherUser = mock(FirebaseUser::class.java)
    `when`(otherUser.uid).thenReturn("other-user")
    `when`(auth.currentUser).thenReturn(otherUser)

    assertFalse(auth.captureSessionGuard("receipt-owner")())
  }

  @Test
  fun capturedSessionIsInvalidWhenSignedOut() {
    `when`(auth.currentUser).thenReturn(null)

    assertFalse(auth.captureSessionGuard("receipt-owner")())
  }

  @Test
  fun forwardsCredentialsForLoginAndSignup() =
      runBlocking<Unit> {
        val result = Tasks.forResult(mock(AuthResult::class.java))
        val user = user(providers = listOf("firebase", "password"))
        val signupResult = mock(AuthResult::class.java)
        `when`(signupResult.user).thenReturn(user)
        `when`(auth.signInWithEmailAndPassword("student@example.org", " secret "))
            .thenReturn(result)
        `when`(auth.createUserWithEmailAndPassword("new@example.org", "new-secret"))
            .thenReturn(Tasks.forResult(signupResult))
        `when`(user.updateProfile(any(UserProfileChangeRequest::class.java)))
            .thenReturn(Tasks.forResult<Void>(null))
        repository.signIn("student@example.org", " secret ")
        repository.signUp("new@example.org", "new-secret", "Student")
        verify(pseudoRepository).claim("uid", "Student")
        verify(auth).signInWithEmailAndPassword("student@example.org", " secret ")
        verify(auth).createUserWithEmailAndPassword("new@example.org", "new-secret")
        val request = ArgumentCaptor.forClass(UserProfileChangeRequest::class.java)
        verify(user).updateProfile(request.capture())
        assertEquals("Student", request.value.displayName)
      }

  @Test
  fun duplicatePseudoStopsSignupBeforeUpdatingFirebaseProfile() =
      runBlocking<Unit> {
        val user = user(providers = listOf("firebase", "password"))
        val signupResult = mock(AuthResult::class.java)
        `when`(signupResult.user).thenReturn(user)
        `when`(auth.createUserWithEmailAndPassword("new@example.org", "secret"))
            .thenReturn(Tasks.forResult(signupResult))
        doAnswer { throw AuthException(AuthError.PSEUDO_TAKEN) }
            .`when`(pseudoRepository)
            .claim("uid", "Student")

        try {
          repository.signUp("new@example.org", "secret", "Student")
          fail("A duplicate pseudo must be rejected")
        } catch (failure: AuthException) {
          assertEquals(AuthError.PSEUDO_TAKEN, failure.error)
        }
        verify(user, never()).updateProfile(any(UserProfileChangeRequest::class.java))
      }

  @Test
  fun mapsFailedTasksWithoutExposingProviderMessages() =
      runBlocking<Unit> {
        val failures =
            listOf(
                FirebaseNetworkException("private response") to AuthError.NETWORK,
                FirebaseTooManyRequestsException("private response") to AuthError.TOO_MANY_REQUESTS,
                FirebaseAuthException("ERROR_WRONG_PASSWORD", "private response") to
                    AuthError.INVALID_CREDENTIALS,
                IllegalStateException("private response") to AuthError.UNKNOWN)
        for ((failure, expected) in failures) {
          `when`(auth.signInWithEmailAndPassword("student@example.org", "secret"))
              .thenReturn(Tasks.forException(failure))
          try {
            repository.signIn("student@example.org", "secret")
            fail("Failed task must become a domain failure")
          } catch (actual: AuthException) {
            assertEquals(expected, actual.error)
            assertEquals(expected.name, actual.message)
            assertNull(actual.cause)
          }
        }
      }

  @Test
  fun cancelledTaskPropagatesCancellation() =
      runBlocking<Unit> {
        `when`(auth.createUserWithEmailAndPassword("new@example.org", "secret"))
            .thenReturn(Tasks.forCanceled())
        try {
          repository.signUp("new@example.org", "secret", "Student")
          fail("Cancellation must propagate")
        } catch (expected: CancellationException) {
          assertEquals(CancellationException::class.java, expected.javaClass)
        }
      }

  @Test
  fun signupRequiresFirebaseUserAndMapsProfileUpdateFailures() =
      runBlocking<Unit> {
        val resultWithoutUser = mock(AuthResult::class.java)
        `when`(auth.createUserWithEmailAndPassword("new@example.org", "secret"))
            .thenReturn(Tasks.forResult(resultWithoutUser))
        try {
          repository.signUp("new@example.org", "secret", "Student")
          fail("Signup without a Firebase user must fail")
        } catch (failure: AuthException) {
          assertEquals(AuthError.UNKNOWN, failure.error)
          assertNull(failure.cause)
        }

        val user = user(providers = listOf("firebase", "password"))
        val signupResult = mock(AuthResult::class.java)
        `when`(signupResult.user).thenReturn(user)
        `when`(auth.createUserWithEmailAndPassword("new@example.org", "secret"))
            .thenReturn(Tasks.forResult(signupResult))
        `when`(user.updateProfile(any(UserProfileChangeRequest::class.java)))
            .thenReturn(Tasks.forException(FirebaseNetworkException("private response")))

        try {
          repository.signUp("new@example.org", "secret", "Student")
          fail("A failed profile update must fail signup")
        } catch (failure: AuthException) {
          assertEquals(AuthError.NETWORK, failure.error)
          assertNull(failure.cause)
        }
      }

  @Test
  fun retryingProfileUpdateChangesExistingUserWithoutCreatingAnotherAccount() =
      runBlocking<Unit> {
        val user = user(providers = listOf("firebase", "password"))
        `when`(auth.currentUser).thenReturn(user)
        `when`(user.updateProfile(any(UserProfileChangeRequest::class.java)))
            .thenReturn(Tasks.forResult<Void>(null))

        repository.updateCurrentUserDisplayName("uid", "Student")

        val request = ArgumentCaptor.forClass(UserProfileChangeRequest::class.java)
        verify(user).updateProfile(request.capture())
        assertEquals("Student", request.value.displayName)
        verify(auth, never()).createUserWithEmailAndPassword(anyString(), anyString())
      }

  @Test
  fun changingPseudoReleasesPreviousClaimAfterProfileUpdate() =
      runBlocking<Unit> {
        val user = user(providers = listOf("password"), name = "Old Name")
        `when`(auth.currentUser).thenReturn(user)
        `when`(user.updateProfile(any(UserProfileChangeRequest::class.java)))
            .thenReturn(Tasks.forResult<Void>(null))

        repository.updateCurrentUserDisplayName("uid", "New Name")

        val order = inOrder(pseudoRepository, user)
        order.verify(pseudoRepository).claim("uid", "New Name")
        order.verify(user).updateProfile(any(UserProfileChangeRequest::class.java))
        order.verify(pseudoRepository).release("uid", "Old Name")
      }

  @Test
  fun changingOnlyPseudoCaseKeepsExistingClaim() =
      runBlocking<Unit> {
        val user = user(providers = listOf("password"), name = "Student")
        `when`(auth.currentUser).thenReturn(user)
        `when`(user.updateProfile(any(UserProfileChangeRequest::class.java)))
            .thenReturn(Tasks.forResult<Void>(null))

        repository.updateCurrentUserDisplayName("uid", "student")

        verify(pseudoRepository).claim("uid", "student")
        verify(pseudoRepository, never()).release(anyString(), anyString())
      }

  @Test
  fun failedProfileUpdateKeepsPreviousPseudoClaim() =
      runBlocking<Unit> {
        val user = user(providers = listOf("password"), name = "Old Name")
        `when`(auth.currentUser).thenReturn(user)
        `when`(user.updateProfile(any(UserProfileChangeRequest::class.java)))
            .thenReturn(Tasks.forException(FirebaseNetworkException("private response")))

        try {
          repository.updateCurrentUserDisplayName("uid", "New Name")
          fail("A failed profile update must not release the previous claim")
        } catch (failure: AuthException) {
          assertEquals(AuthError.NETWORK, failure.error)
        }
        verify(pseudoRepository).claim("uid", "New Name")
        verify(pseudoRepository, never()).release(anyString(), anyString())
      }

  @Test
  fun retryingProfileUpdateMapsFailuresAndRequiresSignedInUser() =
      runBlocking<Unit> {
        val user = user(providers = listOf("firebase", "password"))
        `when`(auth.currentUser).thenReturn(user)
        `when`(user.updateProfile(any(UserProfileChangeRequest::class.java)))
            .thenReturn(Tasks.forException(FirebaseNetworkException("private response")))

        try {
          repository.updateCurrentUserDisplayName("uid", "Student")
          fail("A failed profile update must remain retryable")
        } catch (failure: AuthException) {
          assertEquals(AuthError.NETWORK, failure.error)
          assertNull(failure.cause)
        }
        verify(auth, never()).createUserWithEmailAndPassword(anyString(), anyString())

        `when`(auth.currentUser).thenReturn(null)
        try {
          repository.updateCurrentUserDisplayName("uid", "Student")
          fail("A profile update requires an existing signed-in user")
        } catch (failure: AuthException) {
          assertEquals(AuthError.UNKNOWN, failure.error)
        }
      }

  @Test
  fun retryingProfileUpdateRejectsAChangedSignedInUser() =
      runBlocking<Unit> {
        val user = user(providers = listOf("firebase", "password"))
        `when`(auth.currentUser).thenReturn(user)

        try {
          repository.updateCurrentUserDisplayName("different-user", "Student")
          fail("A profile update must not target a different signed-in user")
        } catch (failure: AuthException) {
          assertEquals(AuthError.UNKNOWN, failure.error)
        }
        verify(user, never()).updateProfile(any(UserProfileChangeRequest::class.java))
      }

  @Test
  fun blankGoogleTokenIsRejectedWithoutCallingFirebase() =
      runBlocking<Unit> {
        try {
          repository.signInWithGoogle("  ")
          fail("A blank Google token must be rejected")
        } catch (failure: AuthException) {
          assertEquals(AuthError.INVALID_CREDENTIALS, failure.error)
        }
        verifyNoInteractions(auth)
      }

  @Test
  fun sessionEmitsDistinctIdentityAndRemovesListenerAfterCollection() =
      runBlocking<Unit> {
        val user = mock(FirebaseUser::class.java)
        `when`(user.uid).thenReturn("trusted-uid")
        `when`(user.email).thenReturn("student@example.org")
        `when`(auth.currentUser).thenReturn(null, null, user)
        lateinit var listener: FirebaseAuth.AuthStateListener
        doAnswer {
              listener = it.getArgument(0)
              repeat(3) { listener.onAuthStateChanged(auth) }
              null
            }
            .`when`(auth)
            .addAuthStateListener(any(FirebaseAuth.AuthStateListener::class.java))
        assertEquals(
            listOf(null, AuthSession("trusted-uid", "student@example.org")),
            repository.session.take(2).toList())
        verify(auth).removeAuthStateListener(listener)
      }

  @Test
  fun refreshSessionEmitsTheUpdatedProfileOfTheCurrentUser() =
      runBlocking<Unit> {
        val photo = mock(Uri::class.java)
        `when`(photo.toString()).thenReturn("https://photos.example/new.jpg")
        val before = user(providers = listOf("password"))
        val after = user(providers = listOf("password"), photo = photo)
        `when`(auth.currentUser).thenReturn(before, after)
        doAnswer {
              it.getArgument<FirebaseAuth.AuthStateListener>(0).onAuthStateChanged(auth)
              null
            }
            .`when`(auth)
            .addAuthStateListener(any(FirebaseAuth.AuthStateListener::class.java))
        val sessions = async { repository.session.take(2).toList() }
        repeat(3) { yield() }
        repository.refreshSession()
        assertEquals(
            listOf(before.toAuthSession(), after.toAuthSession()),
            withTimeout(5_000) { sessions.await() })
      }

  @Test
  fun googleExchangesTheExactTokenAndReturnsSafeFailures() =
      runBlocking<Unit> {
        val credential = mock(com.google.firebase.auth.AuthCredential::class.java)
        mockStatic(com.google.firebase.auth.GoogleAuthProvider::class.java).use { provider ->
          provider
              .`when`<com.google.firebase.auth.AuthCredential> {
                com.google.firebase.auth.GoogleAuthProvider.getCredential(" exact-token ", null)
              }
              .thenReturn(credential)
          `when`(auth.signInWithCredential(credential))
              .thenReturn(Tasks.forResult(mock(AuthResult::class.java)))
          repository.signInWithGoogle(" exact-token ")
          provider.verify {
            com.google.firebase.auth.GoogleAuthProvider.getCredential(" exact-token ", null)
          }
          verify(auth).signInWithCredential(credential)
          for ((code, expected) in
              listOf(
                  "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" to AuthError.ACCOUNT_CONFLICT,
                  "ERROR_OPERATION_NOT_ALLOWED" to AuthError.PROVIDER_DISABLED)) {
            `when`(auth.signInWithCredential(credential))
                .thenReturn(Tasks.forException(FirebaseAuthException(code, "private response")))
            try {
              repository.signInWithGoogle(" exact-token ")
              fail("Failed Google exchange must be mapped")
            } catch (actual: AuthException) {
              assertEquals(expected, actual.error)
              assertEquals(expected.name, actual.message)
              assertNull(actual.cause)
            }
          }
          `when`(auth.signInWithCredential(credential)).thenReturn(Tasks.forCanceled())
          try {
            repository.signInWithGoogle(" exact-token ")
            fail("Google task cancellation must propagate")
          } catch (_: CancellationException) {}
        }
      }

  @Test
  fun googleUserExposesProfileAndGoogleProvider() {
    val photo = mock(Uri::class.java)
    `when`(photo.toString()).thenReturn("https://example.org/photo.png")
    val user = user(providers = listOf("firebase", "google.com"), name = "Inge", photo = photo)

    assertEquals(
        AuthSession(
            uid = "uid",
            email = "student@example.org",
            displayName = "Inge",
            photoUrl = "https://example.org/photo.png",
            provider = SignInProvider.GOOGLE),
        user.toAuthSession())
  }

  @Test
  fun emailUserHasEmailProviderAndNoProfile() {
    assertEquals(
        AuthSession("uid", "student@example.org", provider = SignInProvider.EMAIL),
        user(providers = listOf("firebase", "password")).toAuthSession())
  }

  @Test
  fun blankProfileValuesBecomeMissing() {
    val photo = mock(Uri::class.java)
    `when`(photo.toString()).thenReturn("")
    val session = user(providers = listOf("google.com"), name = "  ", photo = photo).toAuthSession()

    assertNull(session.displayName)
    assertNull(session.photoUrl)
  }

  @Test
  fun googleWinsWhenBothProvidersAreLinkedAndOthersAreUnknown() {
    assertEquals(
        SignInProvider.GOOGLE,
        user(providers = listOf("password", "google.com")).toAuthSession().provider)
    assertEquals(
        SignInProvider.UNKNOWN, user(providers = listOf("firebase")).toAuthSession().provider)
    assertEquals(SignInProvider.UNKNOWN, user(providers = emptyList()).toAuthSession().provider)
  }

  private fun user(providers: List<String>, name: String? = null, photo: Uri? = null) =
      mock(FirebaseUser::class.java).also { user ->
        val infos =
            providers.map { id ->
              mock(UserInfo::class.java).also { `when`(it.providerId).thenReturn(id) }
            }
        `when`(user.uid).thenReturn("uid")
        `when`(user.email).thenReturn("student@example.org")
        `when`(user.displayName).thenReturn(name)
        `when`(user.photoUrl).thenReturn(photo)
        doReturn(infos).`when`(user).providerData
      }

  @Test
  fun signOutDelegatesToFirebase() {
    repository.signOut()
    verify(auth).signOut()
  }
}
