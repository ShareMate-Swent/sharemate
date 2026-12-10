// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Answers.RETURNS_SELF
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RecipePreviewStoreTest {
  private val context
    get() = RuntimeEnvironment.getApplication()

  private val saved =
      RecipePreviewSnapshot(
          listOf(RecipePreview("12", "Rice", "https://example.org/rice.jpg")), 123456L)

  @Test
  fun storesOnlyExemptFieldsAndSurvivesAProcessCoordinatorRestart() = runTest {
    val first =
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity()).bind("alice", "home")
    first.write(saved)
    val json =
        JSONObject(
            context
                .getSharedPreferences("recipe-previews", Context.MODE_PRIVATE)
                .getString("snapshot", null)!!)
    assertEquals(setOf("version", "retrievedAtMillis", "recipes"), json.keys().asSequence().toSet())
    assertEquals(
        setOf("id", "title", "imageUrl"),
        json.getJSONArray("recipes").getJSONObject(0).keys().asSequence().toSet())
    val restarted =
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity()).bind("alice", "home")
    assertEquals(saved, restarted.read())
  }

  @Test
  fun successfulEmptyResponseReplacesPreviousBatchAndKeepsItsTime() = runTest {
    val store =
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity()).bind("alice", "home")
    store.write(saved)
    val empty = RecipePreviewSnapshot(emptyList(), 223456L)
    store.write(empty)
    assertEquals(empty, store.read())
  }

  @Test
  fun userAndHouseholdSwitchesRejectOldReadersAndLateWriters() = runTest {
    val cache = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    val first = cache.bind("alice", "home")
    first.write(saved)
    val otherUser = cache.bind("bob", "home")
    assertNull(otherUser.read())
    first.write(saved)
    assertNull(first.read())
    assertNull(otherUser.read())
    otherUser.write(saved.copy(retrievedAtMillis = 333L))
    val otherHome = cache.bind("bob", "other-home")
    assertNull(otherHome.read())
    assertNull(cache.bind("alice", "home").read())
  }

  @Test
  fun signOutAndKnownAccessLossClearPersistentDataAndDoNotResurrectIt() = runTest {
    val cache = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    val store = cache.bind("alice", "home")
    store.write(saved)
    store.clear()
    assertNull(store.read())
    store.write(saved)
    cache.invalidate().join()
    store.write(saved)
    assertNull(
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
            .bind("alice", "home")
            .read())
  }

  @Test
  fun staleHouseholdDisposalCannotInvalidateTheNewIdentity() = runTest {
    val cache = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    cache.bind("alice", "home").write(saved)
    val current = cache.bind("alice", "other-home")
    current.write(saved.copy(retrievedAtMillis = 555L))
    cache.invalidate("alice", "home").join()
    assertEquals(555L, current.read()!!.retrievedAtMillis)
  }

  @Test
  fun corruptOrUnapprovedFieldsAreEvictedInsteadOfDisplayed() = runTest {
    val cache = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    val store = cache.bind("alice", "home")
    store.write(saved)
    val prefs = context.getSharedPreferences("recipe-previews", Context.MODE_PRIVATE)
    val valid = prefs.getString("snapshot", null)!!
    for (raw in
        listOf(
            "broken",
            JSONObject(valid).put("version", 1.5).toString(),
            JSONObject(valid).put("retrievedAtMillis", "123").toString(),
            JSONObject(valid).put("ingredients", "not permitted").toString(),
            "{\"version\":1}")) {
      prefs.edit().putString("snapshot", raw).commit()
      assertNull(store.read())
      assertFalse(prefs.contains("snapshot"))
    }
  }

  @Test
  fun corruptPreferenceTypesAreEvictedWithoutCrashingIdentityCleanup() = runTest {
    val cache = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    val store = cache.bind("alice", "home")
    store.write(saved)
    val prefs = context.getSharedPreferences("recipe-previews", Context.MODE_PRIVATE)
    prefs.edit().putInt("scope", 123).commit()
    assertNull(store.read())
    store.write(saved)
    prefs.edit().putInt("snapshot", 123).commit()
    assertNull(store.read())
    assertFalse(prefs.contains("snapshot"))
    store.write(saved)
    prefs.edit().putInt("scope", 123).commit()
    cache.sessionChanged("alice").join()
    assertFalse(prefs.contains("snapshot"))
  }

  @Test
  fun aFullResultBatchSurvivesARestart() = runTest {
    val full =
        saved.copy(
            recipes =
                List(RECIPE_RESULT_LIMIT) {
                  RecipePreview((1_000_000_000_000_000L + it).toString(), "Rice", null)
                })
    SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
        .bind("alice", "home")
        .write(full)
    assertEquals(
        full,
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
            .bind("alice", "home")
            .read())
  }

  @Test
  fun invalidWritesCannotReplaceAValidBoundedSnapshot() = runTest {
    val store =
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity()).bind("alice", "home")
    store.write(saved)
    val invalid =
        listOf(
            saved.copy(
                recipes =
                    List(RECIPE_RESULT_LIMIT + 1) {
                      RecipePreview((it + 1).toString(), "Rice", null)
                    }),
            saved.copy(recipes = listOf(saved.recipes[0], saved.recipes[0])),
            saved.copy(recipes = listOf(RecipePreview("../12", "Rice", null))),
            saved.copy(recipes = listOf(RecipePreview("12", "Rice", "file:///private"))),
            saved.copy(retrievedAtMillis = -1))
    for (snapshot in invalid) {
      store.write(snapshot)
      assertEquals(saved, store.read())
    }
  }

  @Test
  fun failedCommitsDoNotEscapeAndKeepPreviewHidden() = runTest {
    val app = Mockito.mock(Context::class.java)
    val prefs = Mockito.mock(SharedPreferences::class.java)
    val editor = Mockito.mock(SharedPreferences.Editor::class.java, RETURNS_SELF)
    Mockito.`when`(app.applicationContext).thenReturn(app)
    Mockito.`when`(app.getSharedPreferences("recipe-previews", Context.MODE_PRIVATE))
        .thenReturn(prefs)
    Mockito.`when`(prefs.all).thenReturn(mapOf("scope" to """["alice","home"]"""))
    Mockito.`when`(prefs.edit()).thenReturn(editor)
    Mockito.`when`(editor.commit()).thenReturn(false)
    val store = SharedPreferencesRecipePreviews(app, RecipePreviewIdentity()).bind("alice", "home")

    store.write(saved)
    store.clear()
    assertNull(store.read())
    Mockito.verify(editor, Mockito.times(4)).commit()
  }

  @Test
  fun noPreviewAccessIsBoundToAnUnknownIdentity() {
    val cache = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    for ((user, home) in listOf("" to "home", "alice" to "")) {
      try {
        cache.bind(user, home)
        fail("Unknown identity accepted")
      } catch (_: IllegalArgumentException) {}
    }
  }

  @Test
  fun newestQueuedWriteWinsEvenWhenTheOlderParentIsCancelled() = runTest {
    val identity = RecipePreviewIdentity()
    val store = SharedPreferencesRecipePreviews(context, identity).bind("alice", "home")
    identity.io.lock()
    val old = launch(start = CoroutineStart.UNDISPATCHED) { store.write(saved) }
    val latest =
        launch(start = CoroutineStart.UNDISPATCHED) {
          store.write(saved.copy(retrievedAtMillis = 777L))
        }
    old.cancel()
    identity.io.unlock()
    old.join()
    latest.join()
    assertEquals(777L, store.read()!!.retrievedAtMillis)
  }

  @Test
  fun identityBarrierDoesNotWaitForQueuedDiskWorkAndOldWritesCannotReappear() = runTest {
    val identity = RecipePreviewIdentity()
    val cache = SharedPreferencesRecipePreviews(context, identity)
    val old = cache.bind("alice", "home")
    old.write(saved)
    identity.io.lock()
    val writer = launch(start = CoroutineStart.UNDISPATCHED) { old.write(saved) }
    val removal = cache.invalidate()
    val current = cache.bind("bob", "other-home")
    identity.io.unlock()
    writer.join()
    removal.join()
    assertNull(current.read())
    assertNull(old.read())
  }

  @Test
  fun restoredSessionKeepsSameUserButClearsSwitchBeforeAnyHouseholdBind() = runTest {
    SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
        .bind("alice", "home")
        .write(saved)
    val restored = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    restored.sessionChanged("alice").join()
    assertEquals(saved, restored.bind("alice", "home").read())
    restored.sessionChanged("bob").join()
    assertNull(
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
            .bind("alice", "home")
            .read())
    val unbound = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    unbound.bind("alice", "home").write(saved)
    SharedPreferencesRecipePreviews(context, RecipePreviewIdentity()).sessionChanged(null).join()
    assertNull(
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
            .bind("alice", "home")
            .read())
  }

  @Test
  fun authoritativeMembershipRemovalInvalidatesLiveHandlesAndDiskBeforeAndAfterBind() = runTest {
    val cache = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    val store = cache.bind("alice", "home")
    store.write(saved)
    val invalidated = kotlinx.coroutines.CompletableDeferred<Unit>()
    val observer =
        launch(start = CoroutineStart.UNDISPATCHED) {
          store.invalidations.collect { invalidated.complete(Unit) }
        }
    cache.membershipChanged("alice", emptySet()).join()
    invalidated.await()
    assertNull(store.read())
    assertNull(cache.bind("alice", "home").read())
    assertNull(
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
            .bind("alice", "home")
            .read())
    cache.membershipChanged("alice", setOf("home")).join()
    val allowed = cache.bind("alice", "home")
    allowed.write(saved)
    assertEquals(saved, allowed.read())
    observer.cancel()
    SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
        .membershipChanged("alice", emptySet())
        .join()
    assertNull(
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
            .bind("alice", "home")
            .read())
  }

  @Test
  fun disabledStoreNeverPublishesOrPersistsPreview() = runTest {
    val store: RecipePreviewStore = NoRecipePreviewStore
    store.write(saved)
    assertNull(store.read())
    store.clear()
    assertEquals(emptyList<Unit>(), store.invalidations.toList())
    val prefs = context.getSharedPreferences("recipe-previews", Context.MODE_PRIVATE)
    assertFalse(prefs.contains("snapshot"))
  }

  @Test
  fun malformedDiskPayloadsAreEvictedAndNullImagesRoundTrip() = runTest {
    val store =
        SharedPreferencesRecipePreviews(context, RecipePreviewIdentity()).bind("alice", "home")
    val prefs = context.getSharedPreferences("recipe-previews", Context.MODE_PRIVATE)
    val withoutImage = saved.copy(recipes = listOf(RecipePreview("12", "Rice", null)))
    store.write(withoutImage)
    assertEquals(withoutImage, store.read())
    val valid = prefs.getString("snapshot", null)!!
    fun replaceField(key: String, value: Any): String {
      val json = JSONObject(valid)
      json.getJSONArray("recipes").getJSONObject(0).put(key, value)
      return json.toString()
    }
    val invalid =
        listOf(
            " "
                .repeat(
                    RECIPE_RESULT_LIMIT *
                        (16 + MAX_RECIPE_TEXT_LENGTH + MAX_RECIPE_URL_LENGTH) *
                        6 + 1024) + valid,
            JSONObject(valid).put("version", "1").toString(),
            valid.replace("123456", "1e309"),
            valid.replace("123456", "8640000000000001"),
            valid.replace("123456", "123456.5"),
            valid.replace("[{", "[" + List(RECIPE_RESULT_LIMIT) { "{}" }.joinToString(",") + ",{"),
            replaceField("id", 12),
            replaceField("title", 12),
            replaceField("title", ""),
            replaceField("title", "x".repeat(201)),
            replaceField("imageUrl", 12),
            replaceField("instructions", "private"),
        )
    for ((index, raw) in invalid.withIndex()) {
      check(prefs.edit().putString("snapshot", raw).commit())
      assertNull("Malformed payload $index", store.read())
      assertFalse(prefs.contains("snapshot"))
    }
  }

  @Test
  fun corruptStoredScopesAreClearedBeforeAnAuthenticatedSessionCanReuseThem() = runTest {
    val cache = SharedPreferencesRecipePreviews(context, RecipePreviewIdentity())
    val prefs = context.getSharedPreferences("recipe-previews", Context.MODE_PRIVATE)
    for (scope in listOf("broken", "[]", "[1,2]", "[\"alice\",2]", "x".repeat(4097))) {
      cache.bind("alice", "home").write(saved)
      check(prefs.edit().putString("scope", scope).commit())
      cache.sessionChanged("alice").join()
      assertFalse(prefs.contains("snapshot"))
    }
  }
}
