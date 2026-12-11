// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Most favourites kept per user and household; adding beyond it is refused. */
const val MAX_RECIPE_FAVORITES = 50

/** Most ingredient names kept per favourite; extra names are dropped. */
const val MAX_FAVORITE_INGREDIENTS = 30

/**
 * A recipe the user starred, with what the Favorites view shows without the network.
 *
 * @property id Provider recipe ID, valid per [isRecipeDetailId].
 * @property title Recipe title shown in the list.
 * @property ingredients Ingredient names shown in the list.
 */
data class FavoriteRecipe(val id: String, val title: String, val ingredients: List<String>)

/** The favourite recipes of one user in one household, kept only on this device. */
interface RecipeFavoritesRepository {
  /** Favourites, newest first; empty when there are none or they cannot be read. */
  val favorites: Flow<List<FavoriteRecipe>>

  /**
   * Adds [recipe] as the newest favourite.
   *
   * @return true when it is saved or already present; false when it is invalid, the limit of
   *   [MAX_RECIPE_FAVORITES] is reached or it cannot be saved.
   */
  suspend fun add(recipe: FavoriteRecipe): Boolean

  /** Removes the favourite [recipeId]; does nothing when it is absent or cannot be saved. */
  suspend fun remove(recipeId: String)
}

/** Disabled favourites for callers without a bound user and household. */
object NoRecipeFavorites : RecipeFavoritesRepository {
  override val favorites: Flow<List<FavoriteRecipe>> = flowOf(emptyList())

  override suspend fun add(recipe: FavoriteRecipe): Boolean = false

  override suspend fun remove(recipeId: String) = Unit
}

/**
 * App-scoped favourites kept in SharedPreferences, one key per (user, household).
 *
 * Disk access runs on [dispatcher] and is serialized with a [Mutex]. A user change is committed to
 * disk first and published only when the commit succeeds, so the visible state never shows a
 * favourite that was not saved. All bindings of the same scope share one in-memory state, so a
 * change from one screen shows at once on another.
 *
 * Once [retainHouseholds] confirms that a user left a household, that scope is hidden and every
 * binding refuses to write to it. Its deletion stays pending, and is retried with every later
 * commit, until a commit persists it.
 *
 * Known limitation, accepted for #784: the confirmed membership and the pending deletions live only
 * in memory. If the purge commit fails and the process dies before a later commit succeeds, the
 * favourites are still on disk after a restart. Until the next authoritative snapshot reaches
 * [retainHouseholds], they show again and the scope accepts adds and removals; that snapshot
 * deletes the whole scope, adds included, and closes it. Offline, the household gate shows the
 * household just left in the same interval (`LeftHouseholdFilter` remembers a leave only per
 * process), so the favourites show with the rest of that household. A guard that hid every scope
 * until that snapshot would hide all favourites offline, and a stored marker would sit in the same
 * storage whose commit just failed.
 *
 * @param dispatcher Runs the disk access.
 */
class SharedPreferencesRecipeFavorites(
    context: Context,
    private val dispatcher: CoroutineDispatcher,
) {
  private val applicationContext = context.applicationContext
  private val preferences
    get() = applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

  private val mutex = Mutex()
  private val state = MutableStateFlow<Map<String, List<FavoriteRecipe>>>(emptyMap())

  /** Latest server-confirmed households per user; a user without an entry is unconfirmed. */
  private val confirmed = mutableMapOf<String, Set<String>>()

  /** Scope keys whose deletion no commit has persisted yet. */
  private val pendingDeletes = mutableSetOf<String>()

  /** Returns the favourites of [userId] in [householdId]; both must be non-blank. */
  fun bind(userId: String, householdId: String): RecipeFavoritesRepository {
    require(userId.isNotBlank() && householdId.isNotBlank())
    return Binding(scopeKey(userId, householdId))
  }

  /**
   * Deletes the favourites of [userId] for every household not in [householdIds].
   *
   * Call it only with authoritative membership from the server: a cached or partial list would
   * delete favourites of households the user still belongs to. The deleted scopes disappear at once
   * and stay closed to writes; a failed commit leaves their deletion pending for the next one.
   * After a restart, the deletion of a failed purge is retried only by the next call.
   */
  suspend fun retainHouseholds(userId: String, householdIds: Set<String>) {
    withContext(dispatcher) {
      mutex.withLock {
        confirmed[userId] = householdIds.toSet()
        val stored = storedKeys().orEmpty().map { (user, home) -> scopeKey(user, home) }
        val stale = (stored + state.value.keys).filterNot(::isAllowedLocked).toSet()
        pendingDeletes += stale
        state.update { it - stale }
        if (pendingDeletes.isNotEmpty()) save {}
      }
    }
  }

  private inner class Binding(private val key: String) : RecipeFavoritesRepository {
    override val favorites: Flow<List<FavoriteRecipe>> = flow {
      withContext(dispatcher) { mutex.withLock { loadLocked(key) } }
      emitAll(state.map { it[key].orEmpty() }.distinctUntilChanged())
    }

    override suspend fun add(recipe: FavoriteRecipe): Boolean {
      val entry = sanitizeFavorite(recipe) ?: return false
      return withContext(dispatcher) {
        mutex.withLock {
          val current = loadLocked(key)
          when {
            !isAllowedLocked(key) -> false
            current.any { it.id == entry.id } -> true
            current.size >= MAX_RECIPE_FAVORITES -> false
            else -> writeLocked(key, listOf(entry) + current)
          }
        }
      }
    }

    override suspend fun remove(recipeId: String) {
      withContext(dispatcher) {
        mutex.withLock {
          val current = loadLocked(key)
          if (isAllowedLocked(key) && current.any { it.id == recipeId }) {
            writeLocked(key, current.filterNot { it.id == recipeId })
          }
        }
      }
    }
  }

  /** False once the server confirmed the scope's user is no longer in its household. */
  private fun isAllowedLocked(key: String): Boolean {
    if (key in pendingDeletes) return false
    val (user, home) = parseScopeKey(key) ?: return true
    return confirmed[user]?.contains(home) ?: true
  }

  /** Reads [key] from disk the first time it is used; callers hold [mutex]. */
  private fun loadLocked(key: String): List<FavoriteRecipe> {
    if (!isAllowedLocked(key)) return emptyList()
    state.value[key]?.let {
      return it
    }
    val loaded = readFavorites(key)
    state.update { it + (key to loaded) }
    return loaded
  }

  /** Commits [recipes] for [key], then publishes them; callers hold [mutex]. */
  private fun writeLocked(key: String, recipes: List<FavoriteRecipe>): Boolean {
    val previous = readRaw(key)
    val encoded = encodeFavorites(recipes)
    if (!save { it.putString(key, encoded) }) {
      // commit() changes the in-memory preferences before the disk write fails; undo that change
      // so a later successful commit cannot persist a favourite that was never published.
      restoreInMemory(key, previous)
      return false
    }
    state.update { it + (key to recipes) }
    return true
  }

  private fun readFavorites(key: String): List<FavoriteRecipe> =
      try {
        preferences.getString(key, null)?.let(::decodeFavorites).orEmpty()
      } catch (error: Exception) {
        if (error is CancellationException) throw error
        Log.w(TAG, "Recipe favourites could not be read")
        emptyList()
      }

  private fun readRaw(key: String): String? =
      try {
        preferences.getString(key, null)
      } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
      }

  @SuppressLint("ApplySharedPref")
  private fun restoreInMemory(key: String, previous: String?) {
    try {
      val editor = preferences.edit()
      if (previous == null) editor.remove(key) else editor.putString(key, previous)
      editor.commit()
    } catch (error: Exception) {
      if (error is CancellationException) throw error
      Log.w(TAG, "Recipe favourites could not be restored")
    }
  }

  /**
   * Commits [change] together with every pending deletion; callers hold [mutex]. The deletions stay
   * pending when the commit fails. `commit()` rather than `apply()`: a change is published only
   * once the disk write succeeded, and this always runs on [dispatcher].
   */
  @SuppressLint("ApplySharedPref")
  private fun save(change: (SharedPreferences.Editor) -> Unit): Boolean {
    val deletions = pendingDeletes.toList()
    val saved =
        try {
          preferences
              .edit()
              .also { editor -> deletions.forEach(editor::remove) }
              .also(change)
              .commit()
        } catch (error: Exception) {
          if (error is CancellationException) throw error
          false
        }
    if (saved) pendingDeletes -= deletions.toSet()
    else Log.w(TAG, "Recipe favourites could not be saved")
    return saved
  }

  /** Stored scopes, or null when they cannot be listed. */
  private fun storedKeys(): List<Pair<String, String>>? =
      try {
        preferences.all.keys.mapNotNull(::parseScopeKey)
      } catch (error: Exception) {
        if (error is CancellationException) throw error
        Log.w(TAG, "Recipe favourites could not be listed")
        null
      }

  private companion object {
    const val FILE_NAME = "recipe_favorites"
    const val TAG = "RecipeFavorites"
  }
}

private const val VERSION = "version"
private const val RECIPES = "recipes"
private const val ID = "id"
private const val TITLE = "title"
private const val INGREDIENTS = "ingredients"
private const val SCHEMA_VERSION = 1

/** Upper bound of a valid encoded list: every character may be escaped as six characters. */
private const val MAX_FAVORITES_CHARS =
    MAX_RECIPE_FAVORITES *
        (64 +
            16 +
            MAX_RECIPE_TEXT_LENGTH * (1 + MAX_FAVORITE_INGREDIENTS) +
            MAX_FAVORITE_INGREDIENTS * 3) *
        6 + 1024

private fun scopeKey(userId: String, householdId: String): String =
    JSONArray(listOf(userId, householdId)).toString()

private fun parseScopeKey(key: String): Pair<String, String>? =
    try {
      val parts = JSONArray(key)
      val user = parts.opt(0) as? String
      val home = parts.opt(1) as? String
      if (parts.length() == 2 && user != null && home != null) user to home else null
    } catch (_: org.json.JSONException) {
      null
    }

private fun isValidText(value: String): Boolean =
    value.isNotBlank() && value.length <= MAX_RECIPE_TEXT_LENGTH

/**
 * Returns a copy of [recipe] keeping its first [MAX_FAVORITE_INGREDIENTS] valid ingredient names,
 * or null when its id or title is invalid. Shared with the test fake so both apply the same rules.
 */
internal fun sanitizeFavorite(recipe: FavoriteRecipe): FavoriteRecipe? {
  if (!isRecipeDetailId(recipe.id) || !isValidText(recipe.title)) return null
  return FavoriteRecipe(
      recipe.id,
      recipe.title,
      recipe.ingredients.filter(::isValidText).take(MAX_FAVORITE_INGREDIENTS))
}

private fun encodeFavorites(recipes: List<FavoriteRecipe>): String {
  val rows = JSONArray()
  recipes.forEach {
    rows.put(
        JSONObject()
            .put(ID, it.id)
            .put(TITLE, it.title)
            .put(INGREDIENTS, JSONArray(it.ingredients)))
  }
  return JSONObject().put(VERSION, SCHEMA_VERSION).put(RECIPES, rows).toString()
}

/** Decodes stored favourites, skipping invalid entries; unusable data reads as empty. */
private fun decodeFavorites(raw: String): List<FavoriteRecipe> {
  if (raw.length > MAX_FAVORITES_CHARS) return emptyList()
  val json = JSONObject(raw)
  val version = json.opt(VERSION)
  if (version !is Number || version.toDouble() != SCHEMA_VERSION.toDouble()) return emptyList()
  val rows = json.optJSONArray(RECIPES) ?: return emptyList()
  val recipes = mutableListOf<FavoriteRecipe>()
  for (index in 0 until rows.length()) {
    val recipe =
        rows.optJSONObject(index)?.let(::decodeFavorite)?.let(::sanitizeFavorite) ?: continue
    if (recipes.none { it.id == recipe.id }) recipes += recipe
    if (recipes.size == MAX_RECIPE_FAVORITES) break
  }
  return recipes
}

private fun decodeFavorite(row: JSONObject): FavoriteRecipe? {
  val id = row.opt(ID) as? String ?: return null
  val title = row.opt(TITLE) as? String ?: return null
  val names = row.optJSONArray(INGREDIENTS) ?: return null
  val ingredients = (0 until names.length()).mapNotNull { names.opt(it) as? String }
  return FavoriteRecipe(id, title, ingredients)
}
