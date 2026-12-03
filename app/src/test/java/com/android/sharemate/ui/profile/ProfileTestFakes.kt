// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.profile

import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.auth.AuthSession
import com.android.sharemate.model.auth.SignInProvider
import com.android.sharemate.model.image.PersonalPhotoFiles
import com.android.sharemate.model.profile.ProfilePhotoRepository
import com.android.sharemate.model.user.PseudoRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * Personal photo files kept in memory by the tests of the pseudo and photo editing.
 *
 * @param events Receives "delete <name>" for each deleted copy, in order with the other fakes.
 */
internal class FakePersonalPhotoFiles(private val events: MutableList<String>) :
    PersonalPhotoFiles {
  val copies = mutableListOf<Pair<String, Boolean>>()
  val deleted = mutableListOf<File>()
  var failure: Exception? = null
  var copyGate: CompletableDeferred<Unit>? = null

  override suspend fun copy(uri: String, fromCamera: Boolean): File {
    copies += uri to fromCamera
    copyGate?.await()
    failure?.let { throw it }
    return File("copy-" + uri.substringAfter("://"))
  }

  override suspend fun delete(file: File) {
    events += "delete ${file.name}"
    deleted += file
  }
}

/**
 * Profile photo repository that records the uploads of the tests of the pseudo and photo editing.
 *
 * @param events Receives "upload cancelled" when an upload is cancelled.
 */
internal class FakeProfilePhotoRepository(private val events: MutableList<String>) :
    ProfilePhotoRepository {
  val uploads = mutableListOf<Pair<String, File>>()
  var next: suspend () -> Result<String> = { Result.success("url") }

  override suspend fun upload(expectedUid: String, source: File): Result<String> {
    uploads += expectedUid to source
    try {
      return next()
    } catch (cancelled: CancellationException) {
      events += "upload cancelled"
      throw cancelled
    }
  }
}

/** Auth repository whose session the tests change, and which counts the session refreshes. */
internal class FakeAuthRepository(session: AuthSession?) : AuthRepository {
  val sessionState = MutableStateFlow(session)
  override val session: Flow<AuthSession?> = sessionState
  var refreshes = 0
  val googleTokens = mutableListOf<String>()
  var googleFailure: Exception? = null
  var googleGate: CompletableDeferred<Unit>? = null

  override fun refreshSession() {
    refreshes++
  }

  override suspend fun signIn(email: String, password: String) = Unit

  override suspend fun signUp(email: String, password: String, displayName: String) = Unit

  /** Like Firebase, a successful Google sign-in replaces the current user. */
  override suspend fun signInWithGoogle(idToken: String) {
    googleTokens += idToken
    googleGate?.await()
    googleFailure?.let { throw it }
    sessionState.value = AuthSession("user-2", "new@example.com", provider = SignInProvider.GOOGLE)
  }

  override fun signOut() {
    sessionState.value = null
  }
}

/** Pseudo repository that records the requests and lets the tests fail or hold them. */
internal class RecordingPseudoRepository(var stored: String? = null) : PseudoRepository {
  var getFailure: Exception? = null
  var setFailure: Exception? = null
  var saveCount = 0
  val cancelledUserIds = mutableListOf<String>()
  val pseudosByUser = mutableMapOf<String, String?>()
  val getGates = mutableMapOf<String, CompletableDeferred<Unit>>()
  val requestedUserIds = mutableListOf<String>()
  var setGate: CompletableDeferred<Unit>? = null

  /**
   * The pseudos the listener reports, by user id; change it to simulate an update of the profile.
   */
  val observed = MutableStateFlow<Map<String, String>>(emptyMap())

  /** When set, the observation fails with it. */
  var observeFailure: Exception? = null
  val observedUserIds = mutableListOf<Set<String>>()

  override fun observePseudos(userIds: Set<String>): Flow<Map<String, String>> {
    observedUserIds += userIds
    observeFailure?.let { failure ->
      return flow { throw failure }
    }
    return observed.map { all -> all.filterKeys { it in userIds } }
  }

  override suspend fun getPseudo(userId: String): String? {
    requestedUserIds += userId
    try {
      getGates[userId]?.await()
    } catch (cancelled: CancellationException) {
      cancelledUserIds += userId
      throw cancelled
    }
    getFailure?.let { throw it }
    return if (pseudosByUser.containsKey(userId)) pseudosByUser[userId] else stored
  }

  override suspend fun setPseudo(userId: String, pseudo: String) {
    saveCount++
    setGate?.await()
    setFailure?.let { throw it }
    stored = pseudo.trim()
    pseudosByUser[userId] = stored
  }
}
