// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.user

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow

/** In-memory [ExpirationPreferencesRepository] for tests. */
class FakeExpirationPreferencesRepository(
    initial: Map<String, ExpirationPreferences> = emptyMap(),
) : ExpirationPreferencesRepository {
  private val stored = MutableStateFlow(initial)

  /** When set, [save] and [update] are refused with it instead of storing anything. */
  var saveFailure: Exception? = null

  /** When set, [get] and [observe] throw it instead of reading anything. */
  var readFailure: Exception? = null

  /** Every [save] call, in order. */
  val saved = mutableListOf<Pair<String, ExpirationPreferences>>()

  override fun observe(userId: String): Flow<ExpirationPreferences> = flow {
    readFailure?.let { throw it }
    stored.collect { emit(it[userId] ?: ExpirationPreferences()) }
  }

  override suspend fun get(userId: String): ExpirationPreferences {
    readFailure?.let { throw it }
    return stored.value[userId] ?: ExpirationPreferences()
  }

  override fun save(userId: String, preferences: ExpirationPreferences): Deferred<Result<Unit>> {
    saveFailure?.let {
      return CompletableDeferred(Result.failure(it))
    }
    saved += userId to preferences
    stored.value = stored.value + (userId to preferences)
    return CompletableDeferred(Result.success(Unit))
  }

  /** Every [update] call that was accepted, in order. */
  val updates = mutableListOf<Pair<String, ExpirationChange>>()

  /** How many times [update] was called, refused ones included. */
  var updateAttempts = 0
    private set

  override fun update(userId: String, change: ExpirationChange): Deferred<Result<Unit>> {
    updateAttempts++
    saveFailure?.let {
      return CompletableDeferred(Result.failure(it))
    }
    updates += userId to change
    val current = stored.value[userId] ?: ExpirationPreferences()
    stored.value = stored.value + (userId to change.applyTo(current))
    return CompletableDeferred(Result.success(Unit))
  }
}
