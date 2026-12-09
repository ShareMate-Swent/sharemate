// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import android.content.Context
import android.util.Log
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Provider ID, title and optional HTTPS image, the only persisted recipe fields. */
data class RecipePreview(val id: String, val title: String, val imageUrl: String?)

/** The latest successful batch, including empty batches, and its retrieval time. */
data class RecipePreviewSnapshot(val recipes: List<RecipePreview>, val retrievedAtMillis: Long)

/** Only the provider's explicitly exempted fields and our retrieval time may reach this store. */
interface RecipePreviewStore {
  /** Emits when this store's bound identity loses access. */
  val invalidations: Flow<Unit>
    get() = emptyFlow()

  /** Returns null when the snapshot is absent, invalid, inaccessible or unreadable. */
  suspend fun read(): RecipePreviewSnapshot?

  /** Best-effort replacement. Invalid snapshots and storage failures stay local. */
  suspend fun write(snapshot: RecipePreviewSnapshot)

  /** Invalidates the current snapshot even when disk removal fails. */
  suspend fun clear()
}

/** Keeps preview storage disabled for callers that do not have a bound cache. */
object NoRecipePreviewStore : RecipePreviewStore {
  override suspend fun read(): RecipePreviewSnapshot? = null

  override suspend fun write(snapshot: RecipePreviewSnapshot) = Unit

  override suspend fun clear() = Unit
}

/**
 * [generation] fences old bindings, [writeVersion] orders mutations within a binding, and
 * [invalidated] forces a disk reset before reads resume. The lock guards all identity state.
 */
internal class RecipePreviewIdentity {
  val lock = Any()
  val io = Mutex()
  var activeScope: String? = null
  val changes = MutableStateFlow(0L)
  var observedSession = false
  var sessionUser: String? = null
  var knownMembership: Pair<String, Set<String>>? = null
  var generation = 0L
    set(value) {
      field = value
      changes.value = value
    }

  var writeVersion = 0L
  var invalidated = false
}

private val processPreviewIdentity = RecipePreviewIdentity()
// Cleanup can outlive an Activity. One scope serves all wrappers for the process lifetime.
private val previewCleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private const val PREFERENCES = "recipe-previews"
private const val SCOPE = "scope"
private const val SNAPSHOT = "snapshot"
private const val VERSION = "version"
private const val SCHEMA_VERSION = 1
private const val MAX_RETRIEVED_AT_MILLIS = 8640000000000000L

/** Disk/JSON operations use a separate suspending mutex; identity changes never wait on disk. */
class SharedPreferencesRecipePreviews
internal constructor(context: Context, private val identity: RecipePreviewIdentity) {
  constructor(context: Context) : this(context, processPreviewIdentity)

  private val app = context.applicationContext
  private val preferences
    get() = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

  /** Binds a known identity. Throws [IllegalArgumentException] for a blank identifier. */
  fun bind(userId: String, householdId: String): RecipePreviewStore {
    require(userId.isNotBlank() && householdId.isNotBlank())
    val scope = JSONArray(listOf(userId, householdId)).toString()
    val token =
        synchronized(identity.lock) {
          if (identity.activeScope != scope) {
            if (identity.activeScope != null) identity.invalidated = true
            identity.activeScope = scope
            identity.generation++
          }
          identity.generation
        }
    return object : RecipePreviewStore {
      private fun current() =
          synchronized(identity.lock) {
            identity.activeScope == scope &&
                identity.generation == token &&
                (!identity.observedSession || identity.sessionUser == userId) &&
                (identity.knownMembership?.let { (user, homes) ->
                  user != userId || householdId in homes
                } != false)
          }

      override val invalidations: Flow<Unit> =
          identity.changes.map { !current() }.filter { it }.map {}

      private fun activate() {
        val (invalidated, version) =
            synchronized(identity.lock) { identity.invalidated to identity.writeVersion }
        if (invalidated || preferences.all[SCOPE] != scope) {
          check(preferences.edit().clear().putString(SCOPE, scope).commit())
          synchronized(identity.lock) {
            if (current() && version == identity.writeVersion) identity.invalidated = false
          }
        }
      }

      override suspend fun read(): RecipePreviewSnapshot? =
          withContext(Dispatchers.IO) {
            identity.io.withLock {
              if (!current()) return@withLock null
              try {
                activate()
                val raw = preferences.getString(SNAPSHOT, null) ?: return@withLock null
                decodePreview(raw).takeIf {
                  synchronized(identity.lock) { current() && !identity.invalidated }
                }
              } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.w("RecipePreviews", "Preview cache read failed")
                bestEffortPreview {
                  if (preferences.all[SCOPE] == scope)
                      check(preferences.edit().remove(SNAPSHOT).commit())
                }
                null
              }
            }
          }

      override suspend fun write(snapshot: RecipePreviewSnapshot) {
        coroutineContext.ensureActive()
        if (bestEffortPreview { validatePreview(snapshot) } == null) return
        val version =
            synchronized(identity.lock) {
              if (!current()) return
              ++identity.writeVersion
            }
        withContext(NonCancellable + Dispatchers.IO) {
          identity.io.withLock {
            if (!current() || synchronized(identity.lock) { version != identity.writeVersion })
                return@withLock
            val persisted = bestEffortPreview {
              val raw = encodePreview(snapshot)
              activate()
              if (current() && synchronized(identity.lock) { version == identity.writeVersion }) {
                check(preferences.edit().putString(SNAPSHOT, raw).commit())
              }
            }
            if (persisted == null)
                synchronized(identity.lock) { if (current()) identity.invalidated = true }
          }
        }
      }

      override suspend fun clear() {
        val version =
            synchronized(identity.lock) {
              if (!current()) return
              identity.invalidated = true
              ++identity.writeVersion
            }
        withContext(NonCancellable + Dispatchers.IO) {
          identity.io.withLock {
            if (!current() || synchronized(identity.lock) { version != identity.writeVersion })
                return@withLock
            val cleared = bestEffortPreview {
              check(preferences.edit().clear().putString(SCOPE, scope).commit())
            }
            if (cleared != null)
                synchronized(identity.lock) {
                  if (current() && version == identity.writeVersion) identity.invalidated = false
                }
          }
        }
      }
    }
  }
  /** Feed only authoritative server membership (the existing observer filters cached snapshots). */
  fun membershipChanged(userId: String, householdIds: Set<String>): Job {
    synchronized(identity.lock) {
      identity.knownMembership = userId to householdIds.toSet()
      val active = scopeParts(identity.activeScope)
      if (active?.first == userId && active.second !in householdIds) {
        identity.activeScope = null
        identity.invalidated = true
        identity.writeVersion++
        identity.generation++
      }
      identity.generation
    }
    return previewCleanup.launch {
      identity.io.withLock {
        bestEffortPreview {
          val stored = scopeParts((preferences.all[SCOPE] as? String))
          val denied =
              synchronized(identity.lock) {
                identity.knownMembership?.let { (user, homes) ->
                  stored?.first == user && user == userId && stored.second !in homes
                } == true
              }
          if (denied) check(preferences.edit().clear().commit())
        }
      }
    }
  }

  /** Also covers auth changes before a household graph exists, including restored disk data. */
  fun sessionChanged(userId: String?): Job {
    synchronized(identity.lock) {
      identity.observedSession = true
      identity.sessionUser = userId
      if (userId == null || identity.knownMembership?.first != userId)
          identity.knownMembership = null
      val activeUser = scopeUser(identity.activeScope)
      if (userId == null || (activeUser != null && activeUser != userId)) {
        identity.activeScope = null
        identity.invalidated = true
        identity.writeVersion++
        identity.generation++
      }
      identity.generation
    }
    return previewCleanup.launch {
      identity.io.withLock {
        if (synchronized(identity.lock) { identity.sessionUser != userId }) return@withLock
        bestEffortPreview {
          val storedUser = scopeUser(preferences.all[SCOPE] as? String)
          if (userId == null || storedUser != userId) check(preferences.edit().clear().commit())
        }
      }
    }
  }

  /** Synchronous in-memory barrier, then ordered disk cleanup independent of an Activity. */
  fun invalidate(userId: String? = null, householdId: String? = null): Job {
    val expected =
        if (userId != null && householdId != null) JSONArray(listOf(userId, householdId)).toString()
        else null
    val token =
        synchronized(identity.lock) {
          if (expected != null && identity.activeScope != expected) return previewCleanup.launch {}
          identity.activeScope = null
          identity.invalidated = true
          identity.writeVersion++
          ++identity.generation
        }
    return previewCleanup.launch {
      identity.io.withLock {
        if (synchronized(identity.lock) { identity.generation == token }) {
          val removed = bestEffortPreview { check(preferences.edit().clear().commit()) } != null
          synchronized(identity.lock) {
            if (removed && identity.generation == token) identity.invalidated = false
          }
        }
      }
    }
  }
}

private const val MAX_PREVIEW_CHARS =
    RECIPE_RESULT_LIMIT * (16 + MAX_RECIPE_TEXT_LENGTH + MAX_RECIPE_URL_LENGTH) * 6 + 1024

private inline fun <T> bestEffortPreview(operation: () -> T): T? =
    try {
      operation()
    } catch (error: Exception) {
      if (error is CancellationException) throw error
      Log.w("RecipePreviews", "Recipe preview storage or validation failed")
      null
    }

private fun validatePreview(snapshot: RecipePreviewSnapshot) {
  require(
      snapshot.recipes.size <= RECIPE_RESULT_LIMIT &&
          snapshot.retrievedAtMillis in 0..MAX_RETRIEVED_AT_MILLIS)
  require(snapshot.recipes.map { it.id }.distinct().size == snapshot.recipes.size)
  snapshot.recipes.forEach {
    require(
        isRecipeDetailId(it.id) &&
            it.title.isNotBlank() &&
            it.title.length <= MAX_RECIPE_TEXT_LENGTH)
    require(it.imageUrl == null || recipeHttpsUrl(it.imageUrl) != null)
  }
}

private fun encodePreview(snapshot: RecipePreviewSnapshot): String {
  val rows = JSONArray()
  snapshot.recipes.forEach {
    rows.put(
        JSONObject()
            .put("id", it.id)
            .put("title", it.title)
            .put("imageUrl", it.imageUrl ?: JSONObject.NULL))
  }
  return JSONObject()
      .put(VERSION, SCHEMA_VERSION)
      .put("retrievedAtMillis", snapshot.retrievedAtMillis)
      .put("recipes", rows)
      .toString()
}

private fun decodePreview(raw: String): RecipePreviewSnapshot {
  require(raw.length <= MAX_PREVIEW_CHARS)
  val json = JSONObject(raw)
  require(
      json.get(VERSION) is Number &&
          (json.get(VERSION) as Number).toDouble() == SCHEMA_VERSION.toDouble())
  require(json.keys().asSequence().toSet() == setOf(VERSION, "retrievedAtMillis", "recipes"))
  val time = json.get("retrievedAtMillis")
  require(
      time is Number &&
          time.toDouble().isFinite() &&
          time.toDouble() in 0.0..MAX_RETRIEVED_AT_MILLIS.toDouble() &&
          time.toDouble() == time.toLong().toDouble())
  val rows = json.getJSONArray("recipes")
  require(rows.length() <= RECIPE_RESULT_LIMIT)
  return RecipePreviewSnapshot(
          (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            require(row.keys().asSequence().toSet() == setOf("id", "title", "imageUrl"))
            RecipePreview(
                row.get("id") as? String ?: error("Invalid ID"),
                row.get("title") as? String ?: error("Invalid title"),
                if (row.isNull("imageUrl")) null
                else row.get("imageUrl") as? String ?: error("Invalid image"))
          },
          time.toLong())
      .also { validatePreview(it) }
}

private fun scopeUser(scope: String?): String? = scopeParts(scope)?.first

private fun scopeParts(scope: String?): Pair<String, String>? =
    try {
      scope
          ?.takeIf { it.length <= 4096 }
          ?.let {
            val row = JSONArray(it)
            if (row.length() == 2 && row.get(0) is String && row.get(1) is String)
                row.getString(0) to row.getString(1)
            else null
          }
    } catch (_: Exception) {
      null
    }
