// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RecipeFavoritesStoreTest {
  private val context: Context = RuntimeEnvironment.getApplication()
  private val raw
    get() = context.getSharedPreferences("recipe_favorites", Context.MODE_PRIVATE)

  private fun recipe(
      id: String,
      title: String = "Title $id",
      names: List<String> = listOf("rice")
  ) = FavoriteRecipe(id, title, names)

  private fun key(user: String, home: String) = JSONArray(listOf(user, home)).toString()

  private fun TestScope.store(base: Context = context) =
      SharedPreferencesRecipeFavorites(base, StandardTestDispatcher(testScheduler))

  private suspend fun RecipeFavoritesRepository.ids() = favorites.first().map { it.id }

  /** The rules shared by the real store and [FakeRecipeFavorites]. */
  private suspend fun assertFavoriteRules(repo: RecipeFavoritesRepository) {
    for (bad in
        listOf(
            recipe("0"),
            recipe("abc"),
            recipe("1", " "),
            recipe("1", "t".repeat(201)))) assertFalse(repo.add(bad))
    assertTrue(repo.ids().isEmpty())
    val long = "n".repeat(MAX_RECIPE_TEXT_LENGTH)
    val names = listOf(" ", "", "x".repeat(201), long) + (1..40).map { "item$it" }
    assertTrue(repo.add(recipe("1", "t".repeat(200), names)))
    assertEquals(listOf(long) + (1..29).map { "item$it" }, repo.favorites.first()[0].ingredients)
    (2..49).forEach { assertTrue(repo.add(recipe("$it"))) }
    assertEquals(49, repo.ids().size)
    assertTrue(repo.add(recipe("50")))
    assertFalse(repo.add(recipe("51")))
    assertTrue(repo.add(recipe("7", "Other title")))
    assertEquals((50 downTo 1).map { "$it" }, repo.ids())
    assertEquals("Title 7", repo.favorites.first().single { it.id == "7" }.title)
    repo.remove("999")
    repo.remove("1")
    assertTrue(repo.add(recipe("51")))
    assertEquals(listOf("51", "50"), repo.ids().take(2))
    assertEquals(50, repo.ids().size)
  }

  @Test
  fun storeAndFakeFollowTheSameRules() = runTest {
    assertFavoriteRules(store().bind("alice", "home"))
    assertFavoriteRules(FakeRecipeFavorites())
  }

  @Test
  fun favoritesSurviveANewInstanceAndAreSharedPerScopeOnly() = runTest {
    val favorites = store()
    val first = favorites.bind("alice", "home")
    val second = favorites.bind("alice", "home")
    val seen = mutableListOf<List<String>>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      first.favorites.collect { list -> seen += list.map { it.id } }
    }
    first.add(recipe("1"))
    second.add(recipe("2"))
    testScheduler.advanceUntilIdle()
    assertEquals(listOf("2", "1"), seen.last())
    second.remove("1")
    assertEquals(listOf("2"), first.ids())
    assertEquals(listOf("2"), store().bind("alice", "home").ids())
    assertTrue(favorites.bind("bob", "home").ids().isEmpty())
    assertTrue(favorites.bind("alice", "other").ids().isEmpty())
  }

  @Test
  fun blankBindArgumentsAreRejected() = runTest {
    for ((user, home) in listOf("" to "h", " " to "h", "u" to "", "u" to " ")) assertThrows(
        IllegalArgumentException::class.java) {
          store().bind(user, home)
        }
  }

  @Test
  fun refusedDuplicateAndAbsentChangesDoNotWrite() = runTest {
    val disk = FlakyContext(context)
    val repo = store(disk).bind("alice", "home")
    assertTrue(repo.add(recipe("1")))
    assertEquals(1, disk.commits)
    assertFalse(repo.add(recipe("x")))
    assertTrue(repo.add(recipe("1")))
    repo.remove("2")
    assertEquals(1, disk.commits)
  }

  @Test
  fun concurrentTogglesEndConsistentWithDisk() = runTest {
    val repo = SharedPreferencesRecipeFavorites(context, Dispatchers.IO).bind("alice", "home")
    val added = (1..60).map { async(Dispatchers.Default) { repo.add(recipe("$it")) } }.awaitAll()
    assertEquals(MAX_RECIPE_FAVORITES, added.count { it })
    (1..40)
        .map { i ->
          async(Dispatchers.Default) {
            if (i % 2 == 0) repo.remove("$i") else repo.add(recipe("$i"))
          }
        }
        .awaitAll()
    val ids = repo.ids()
    assertEquals(ids.distinct(), ids)
    assertTrue(ids.size <= MAX_RECIPE_FAVORITES)
    assertEquals(ids, store().bind("alice", "home").ids())
  }

  @Test
  fun retainHouseholdsDropsOnlyUnlistedHomesOfThatUser() = runTest {
    val favorites = store()
    for ((user, home) in
        listOf("alice" to "h1", "alice" to "h2", "alice" to "h3", "bob" to "h2")) favorites
        .bind(user, home)
        .add(recipe("1"))
    val malformed = listOf("not-json", "[\"alice\"]", "[\"alice\",2]")
    malformed.forEach { raw.edit().putString(it, "x").commit() }
    val seen = mutableListOf<List<FavoriteRecipe>>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      favorites.bind("alice", "h2").favorites.collect { seen += it }
    }
    favorites.retainHouseholds("alice", setOf("h1"))
    testScheduler.advanceUntilIdle()
    assertEquals(emptyList<FavoriteRecipe>(), seen.last())
    val reopened = store()
    assertEquals(listOf("1"), reopened.bind("alice", "h1").ids())
    assertTrue(reopened.bind("alice", "h3").ids().isEmpty())
    assertEquals(listOf("1"), reopened.bind("bob", "h2").ids())
    assertTrue(malformed.all(raw::contains))
    favorites.retainHouseholds("alice", emptySet())
    assertTrue(favorites.bind("alice", "h1").ids().isEmpty())
    assertEquals(listOf("1"), store().bind("bob", "h2").ids())
  }

  @Test
  fun corruptDataReadsAsEmptyOrValidOnlyAndIsReplacedByTheNextWrite() = runTest {
    val valid = """{"id":"1","title":"Rice","ingredients":["rice"]}"""
    val cap =
        MAX_RECIPE_FAVORITES *
            (80 +
                MAX_RECIPE_TEXT_LENGTH * (1 + MAX_FAVORITE_INGREDIENTS) +
                MAX_FAVORITE_INGREDIENTS * 3) *
            6 + 1024
    fun padded(length: Int): String {
      val head = """{"version":1,"recipes":[$valid],"pad":""""
      return head + "p".repeat(length - head.length - 2) + "\"}"
    }
    val mixed =
        """[$valid,{"id":"x","title":"A","ingredients":[]},"row",{"id":"2","title":"",""" +
            """"ingredients":[]},{"id":"3","title":"B","ingredients":"no"},""" +
            """{"id":"4","title":"C","ingredients":[1,"egg"]},$valid]"""
    val cases: List<Pair<String, List<String>>> =
        listOf(
            "not json" to emptyList(),
            "[$valid]" to emptyList(),
            """{"version":2,"recipes":[$valid]}""" to emptyList(),
            """{"version":"1","recipes":[$valid]}""" to emptyList(),
            """{"version":1}""" to emptyList(),
            """{"version":1,"recipes":$mixed}""" to listOf("1", "4"),
            padded(cap) to listOf("1"),
            padded(cap + 1) to emptyList(),
        )
    for ((stored, expected) in cases) {
      raw.edit().putString(key("alice", "home"), stored).commit()
      val repo = store().bind("alice", "home")
      assertEquals(stored.take(40), expected, repo.ids())
      assertEquals(stored, raw.getString(key("alice", "home"), null))
      assertTrue(repo.add(recipe("9")))
      assertEquals(listOf("9") + expected, store().bind("alice", "home").ids())
    }
    raw.edit().putInt(key("alice", "home"), 5).commit()
    val repo = store().bind("alice", "home")
    assertTrue(repo.ids().isEmpty())
    assertEquals(5, raw.getInt(key("alice", "home"), 0))
    assertTrue(repo.add(recipe("9")))
    assertEquals(listOf("9"), store().bind("alice", "home").ids())
  }

  @Test
  fun failedWritesKeepTheVisibleStateAndLogNoPersonalData() = runTest {
    val disk = FlakyContext(context)
    val favorites = store(disk)
    val repo = favorites.bind("secret-uid", "secret-home")
    assertTrue(repo.add(recipe("123456", "Secret title")))
    for (failure in listOf<() -> Boolean>({ false }, { error("disk full") })) {
      disk.onCommit = failure
      assertFalse(repo.add(recipe("654321", "Hidden title")))
      repo.remove("123456")
      assertEquals(listOf("123456"), repo.ids())
    }
    disk.failList = true
    disk.onCommit = { true }
    favorites.retainHouseholds("secret-uid", setOf("secret-home"))
    assertEquals(listOf("123456"), repo.ids())
    assertEquals(listOf("123456"), store().bind("secret-uid", "secret-home").ids())
    val logs = ShadowLog.getLogsForTag("RecipeFavorites").map { "${it.msg} ${it.throwable}" }
    assertTrue(logs.isNotEmpty())
    for (secret in
        listOf("123456", "654321", "Secret", "Hidden", "secret-uid", "secret-home")) assertTrue(
        logs.none { it.contains(secret) })
  }

  @Test
  fun aBindingCannotRecreateFavoritesAfterTheUserLeftTheHousehold() = runTest {
    val favorites = store()
    val open = favorites.bind("alice", "h1")
    assertTrue(open.add(recipe("1")))
    favorites.retainHouseholds("alice", setOf("h2"))
    assertFalse(open.add(recipe("2")))
    open.remove("1")
    assertTrue(open.ids().isEmpty())
    assertFalse(raw.contains(key("alice", "h1")))
    assertTrue(favorites.bind("bob", "h1").add(recipe("3")))
    favorites.retainHouseholds("alice", setOf("h1", "h2"))
    assertTrue(open.add(recipe("4")))
    assertEquals(listOf("4"), store().bind("alice", "h1").ids())
  }

  @Test
  fun aFailedPurgeStaysHiddenAndIsPersistedByTheNextCommitOrRestart() = runTest {
    val disk = mutableMapOf<String, Any?>()
    val favorites = store(AndroidLikeContext(context, disk))
    val left = favorites.bind("alice", "h1")
    val other = favorites.bind("bob", "h1")
    assertTrue(left.add(recipe("1")))
    assertTrue(other.add(recipe("1")))
    val seen = mutableListOf<List<String>>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      left.favorites.collect { list -> seen += list.map { it.id } }
    }
    AndroidLikeContext.failNextCommit = true
    favorites.retainHouseholds("alice", emptySet())
    testScheduler.advanceUntilIdle()
    assertEquals(emptyList<String>(), seen.last())
    assertTrue(key("alice", "h1") in disk)
    assertFalse(left.add(recipe("2")))
    assertTrue(other.add(recipe("2")))
    assertFalse(key("alice", "h1") in disk)

    assertTrue(store(AndroidLikeContext(context, disk)).bind("carol", "h1").add(recipe("1")))
    val crashed = store(AndroidLikeContext(context, disk))
    AndroidLikeContext.failNextCommit = true
    crashed.retainHouseholds("carol", emptySet())
    assertTrue(key("carol", "h1") in disk)
    val restarted = store(AndroidLikeContext(context, disk))
    restarted.retainHouseholds("carol", emptySet())
    assertFalse(key("carol", "h1") in disk)
  }

  /**
   * Pins the accepted limitation of #784: after a failed purge and a restart, the favourites show
   * again and accept adds until the next authoritative snapshot deletes them all and closes the
   * scope.
   */
  @Test
  fun afterAFailedPurgeAndARestartFavoritesShowAndAcceptAddsUntilTheNextSnapshot() = runTest {
    val disk = mutableMapOf<String, Any?>()
    val favorites = store(AndroidLikeContext(context, disk))
    assertTrue(favorites.bind("alice", "h1").add(recipe("1")))
    assertTrue(favorites.bind("alice", "h2").add(recipe("2")))
    AndroidLikeContext.failNextCommit = true
    favorites.retainHouseholds("alice", setOf("h2"))
    assertTrue(key("alice", "h1") in disk)

    val restarted = store(AndroidLikeContext(context, disk))
    val left = restarted.bind("alice", "h1")
    val seen = mutableListOf<List<String>>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      left.favorites.collect { list -> seen += list.map { it.id } }
    }
    testScheduler.runCurrent()
    assertEquals(listOf("1"), seen.last())
    assertTrue(left.add(recipe("4")))
    testScheduler.runCurrent()
    assertEquals(listOf("4", "1"), seen.last())
    assertTrue(key("alice", "h1") in disk)

    restarted.retainHouseholds("alice", setOf("h2"))
    testScheduler.runCurrent()
    assertEquals(emptyList<String>(), seen.last())
    assertFalse(key("alice", "h1") in disk)
    assertFalse(left.add(recipe("3")))
    assertFalse(key("alice", "h1") in disk)
    assertEquals(listOf("2"), restarted.bind("alice", "h2").ids())
  }

  @Test
  fun aFailedAddIsNeverPersistedByALaterCommit() = runTest {
    val disk = mutableMapOf<String, Any?>()
    val favorites = store(AndroidLikeContext(context, disk))
    val repo = favorites.bind("alice", "home")
    assertTrue(repo.add(recipe("1")))
    AndroidLikeContext.failNextCommit = true
    assertFalse(repo.add(recipe("2")))
    assertEquals(listOf("1"), repo.ids())
    assertTrue(favorites.bind("alice", "other").add(recipe("3")))
    assertEquals(listOf("1"), store(AndroidLikeContext(context, disk)).bind("alice", "home").ids())
  }

  @Test
  fun noRecipeFavoritesIsEmptyAndRefusesChanges() = runTest {
    assertFalse(NoRecipeFavorites.add(recipe("1")))
    NoRecipeFavorites.remove("1")
    assertTrue(NoRecipeFavorites.ids().isEmpty())
  }

  /**
   * Context whose SharedPreferences behave like Android's `SharedPreferencesImpl`: `commit()`
   * applies the change in memory first, then copies memory to [disk] unless [failNextCommit] is
   * set. A new instance over the same [disk] is a process restart.
   */
  private class AndroidLikeContext(base: Context, private val disk: MutableMap<String, Any?>) :
      ContextWrapper(base) {
    private val memory = disk.toMutableMap()
    private val unused = base.getSharedPreferences("android_like_unused", Context.MODE_PRIVATE)
    private val preferences =
        object : SharedPreferences by unused {
          override fun getString(key: String, defValue: String?) =
              memory[key] as? String ?: defValue

          override fun getAll(): Map<String, *> = memory.toMap()

          override fun contains(key: String) = key in memory

          override fun edit(): SharedPreferences.Editor = Editor()
        }

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = preferences

    private inner class Editor : SharedPreferences.Editor by unused.edit() {
      private val changes = mutableMapOf<String, String?>()

      override fun putString(key: String, value: String?) = apply { changes[key] = value }

      override fun remove(key: String) = apply { changes[key] = null }

      override fun commit(): Boolean {
        changes.forEach { (key, value) ->
          if (value == null) memory -= key else memory[key] = value
        }
        if (failNextCommit) {
          failNextCommit = false
          return false
        }
        disk.clear()
        disk.putAll(memory)
        return true
      }
    }

    companion object {
      var failNextCommit = false
    }
  }

  /** Context whose SharedPreferences count commits and can refuse them or fail to list keys. */
  private class FlakyContext(base: Context) : ContextWrapper(base) {
    var commits = 0
    var onCommit: () -> Boolean = { true }
    var failList = false

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
      val real = super.getSharedPreferences(name, mode)
      return object : SharedPreferences by real {
        override fun getAll(): Map<String, *> = if (failList) error("unreadable") else real.all

        override fun edit(): SharedPreferences.Editor {
          val editor = real.edit()
          return object : SharedPreferences.Editor by editor {
            override fun commit(): Boolean {
              commits++
              return onCommit() && editor.commit()
            }
          }
        }
      }
    }
  }
}
