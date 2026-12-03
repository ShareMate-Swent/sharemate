// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import android.content.Context
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class RecipePreview(val id: String, val title: String, val imageUrl: String?)

data class RecipePreviewSnapshot(val recipes: List<RecipePreview>, val retrievedAtMillis: Long)

/** Only the provider's explicitly exempted fields and our retrieval time may reach this store. */
interface RecipePreviewStore {
  val invalidations: Flow<Unit>
    get() = emptyFlow()

  suspend fun read(): RecipePreviewSnapshot?

  suspend fun write(snapshot: RecipePreviewSnapshot)

  suspend fun clear()
}

object NoRecipePreviewStore : RecipePreviewStore {
  override suspend fun read(): RecipePreviewSnapshot? = null

  override suspend fun write(snapshot: RecipePreviewSnapshot) = Unit

  override suspend fun clear() = Unit
}

/** One latest batch (max 10), bound only after the authenticated household context is known. */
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

/** Disk/JSON operations use a separate suspending mutex; identity changes never wait on disk. */
class SharedPreferencesRecipePreviews
internal constructor(context: Context, private val identity: RecipePreviewIdentity) {
  constructor(context: Context) : this(context, processPreviewIdentity)

  private val app = context.applicationContext
  private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val preferences
    get() = app.getSharedPreferences("recipe-previews", Context.MODE_PRIVATE)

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
        if (synchronized(identity.lock) { identity.invalidated } ||
            (preferences.all["scope"] as? String) != scope) {
          check(preferences.edit().clear().putString("scope", scope).commit())
          synchronized(identity.lock) { if (current()) identity.invalidated = false }
        }
      }

      override suspend fun read(): RecipePreviewSnapshot? =
          withContext(Dispatchers.IO) {
            identity.io.withLock {
              if (!current()) return@withLock null
              try {
                activate()
                val raw = preferences.getString("snapshot", null) ?: return@withLock null
                decodePreview(raw).takeIf { current() }
              } catch (_: Exception) {
                if ((preferences.all["scope"] as? String) == scope)
                    preferences.edit().remove("snapshot").commit()
                null
              }
            }
          }

      override suspend fun write(snapshot: RecipePreviewSnapshot) {
        coroutineContext.ensureActive()
        validatePreview(snapshot) // Bounded value validation only; no disk access or JSON on Main.
        val version =
            synchronized(identity.lock) {
              if (!current()) return
              ++identity.writeVersion
            }
        withContext(NonCancellable + Dispatchers.IO) {
          identity.io.withLock {
            if (!current() || synchronized(identity.lock) { version != identity.writeVersion })
                return@withLock
            val raw = encodePreview(snapshot)
            activate()
            if (current() && synchronized(identity.lock) { version == identity.writeVersion }) {
              check(preferences.edit().putString("snapshot", raw).commit())
            }
          }
        }
      }

      override suspend fun clear() {
        synchronized(identity.lock) { if (current()) identity.writeVersion++ }
        withContext(NonCancellable + Dispatchers.IO) {
          identity.io.withLock {
            if (current()) {
              check(preferences.edit().clear().putString("scope", scope).commit())
              synchronized(identity.lock) { if (current()) identity.invalidated = false }
            }
          }
        }
      }
    }
  }
  /** Feed only authoritative server membership (the existing observer filters cached snapshots). */
  fun membershipChanged(userId: String, householdIds: Set<String>): kotlinx.coroutines.Job {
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
    return cleanup.launch {
      identity.io.withLock {
        val stored = scopeParts((preferences.all["scope"] as? String))
        val denied =
            synchronized(identity.lock) {
              identity.knownMembership?.let { (user, homes) ->
                stored?.first == user && user == userId && stored.second !in homes
              } == true
            }
        if (denied) {
          preferences.edit().clear().commit()
        }
      }
    }
  }

  /** Also covers auth changes before a household graph exists, including restored disk data. */
  fun sessionChanged(userId: String?): kotlinx.coroutines.Job {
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
    return cleanup.launch {
      identity.io.withLock {
        if (synchronized(identity.lock) { identity.sessionUser != userId }) return@withLock
        val storedUser = scopeUser((preferences.all["scope"] as? String))
        if (userId == null || storedUser != userId) {
          preferences.edit().clear().commit()
        }
      }
    }
  }

  /** Synchronous in-memory barrier, then ordered disk cleanup independent of an Activity. */
  fun invalidate(userId: String? = null, householdId: String? = null): kotlinx.coroutines.Job {
    val expected =
        if (userId != null && householdId != null) JSONArray(listOf(userId, householdId)).toString()
        else null
    val token =
        synchronized(identity.lock) {
          if (expected != null && identity.activeScope != expected) return cleanup.launch {}
          identity.activeScope = null
          identity.invalidated = true
          identity.writeVersion++
          ++identity.generation
        }
    return cleanup.launch {
      identity.io.withLock {
        if (synchronized(identity.lock) { identity.generation == token }) {
          val removed = preferences.edit().clear().commit()
          synchronized(identity.lock) {
            if (removed && identity.generation == token) identity.invalidated = false
          }
        }
      }
    }
  }
}

private const val MAX_PREVIEW_CHARS = 10 * (16 + 200 + 2048) * 6 + 1024

private fun validatePreview(snapshot: RecipePreviewSnapshot) {
  require(snapshot.recipes.size <= 10 && snapshot.retrievedAtMillis in 0..8640000000000000L)
  require(snapshot.recipes.map { it.id }.distinct().size == snapshot.recipes.size)
  snapshot.recipes.forEach {
    require(isRecipeDetailId(it.id) && it.title.isNotBlank() && it.title.length <= 200)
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
      .put("version", 1)
      .put("retrievedAtMillis", snapshot.retrievedAtMillis)
      .put("recipes", rows)
      .toString()
}

private fun decodePreview(raw: String): RecipePreviewSnapshot {
  require(raw.length <= MAX_PREVIEW_CHARS)
  val json = JSONObject(raw)
  require(json.get("version") is Number && (json.get("version") as Number).toDouble() == 1.0)
  require(json.keys().asSequence().toSet() == setOf("version", "retrievedAtMillis", "recipes"))
  val time = json.get("retrievedAtMillis")
  require(
      time is Number &&
          time.toDouble().isFinite() &&
          time.toDouble() in 0.0..8640000000000000.0 &&
          time.toDouble() == time.toLong().toDouble())
  val rows = json.getJSONArray("recipes")
  require(rows.length() <= 10)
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
