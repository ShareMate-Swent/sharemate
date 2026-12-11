// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate

import android.content.ComponentName
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelStoreOwner
import androidx.test.core.app.ActivityScenario
import com.android.sharemate.model.recipes.*
import com.android.sharemate.resources.C
import com.android.sharemate.ui.household.HouseholdGateViewModel
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.recipes.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private object RecoveryFixture {
  val online = MutableStateFlow<Boolean?>(true)
  val homes = MutableStateFlow(setOf("student-home", "other-home"))
  var suggestions = 0
  var details = 0
  var lastDetailId: String? = null
  var suggestionResult: RecipeRequestResult = RecipeRequestResult.Success(emptyList())
  var detailResult: RecipeDetailResult = RecipeDetailResult.Success(detailFixture("1"))

  fun reset() {
    online.value = true
    homes.value = setOf("student-home", "other-home")
    suggestions = 0
    details = 0
    lastDetailId = null
    suggestionResult =
        RecipeRequestResult.Success(
            (1..10).map { RecipeSuggestion("$it", "Recipe $it", null, 1, 0) })
    detailResult = RecipeDetailResult.Success(detailFixture("1"))
    val context = RuntimeEnvironment.getApplication()
    runBlocking { SharedPreferencesRecipePreviews(context).invalidate().join() }
    shadowOf(context.packageManager)
        .addActivityIfNotPresent(ComponentName(context, RecipeRecoveryTestActivity::class.java))
  }
}

class RecipeRecoveryTestActivity : ImmediateStoreMainActivity() {
  override fun recipeConnectivity() = RecoveryFixture.online

  override fun observeCacheMembership(userId: String) = RecoveryFixture.homes

  override fun createRecipePreviewStore(userId: String, householdId: String): RecipePreviewStore =
      SharedPreferencesRecipePreviews(applicationContext).bind(userId, householdId)

  override fun createRecipeRepository(userId: String, householdId: String) = RecipeRepository {
    RecoveryFixture.suggestions++
    RecoveryFixture.suggestionResult
  }

  override fun createRecipeDetailRepository(userId: String, householdId: String) =
      RecipeDetailRepository { id ->
        RecoveryFixture.details++
        RecoveryFixture.lastDetailId = id
        RecoveryFixture.detailResult
      }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipeRecoveryNavigationTest {
  @get:Rule(order = 0) val firebase = FirebaseAuthTestRule(startSignedIn = true)
  @get:Rule(order = 1)
  val fixture =
      object : ExternalResource() {
        override fun before() = RecoveryFixture.reset()
      }
  @get:Rule(order = 2) val compose = createAndroidComposeRule<RecipeRecoveryTestActivity>()

  private fun request() {
    compose.waitUntil(5000) {
      shadowOf(Looper.getMainLooper()).idle()
      firebase.observedHouseholds.isNotEmpty()
    }
    compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
    compose.onNodeWithTag(RecipesTestTags.SUGGEST).performClick()
  }

  @Test
  fun fridgeFailureExplicitRetryAndSuccessPreserveInventoryAndNeverLoop() {
    RecoveryFixture.suggestionResult =
        RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.SERVICE))
    request()
    compose.onNodeWithTag(RecipesTestTags.ERROR).assertIsDisplayed()
    assertEquals(1, RecoveryFixture.suggestions)
    RecoveryFixture.suggestionResult =
        RecipeRequestResult.Success(listOf(RecipeSuggestion("1", "Rice", null, 1, 0)))
    compose.onNodeWithTag(RecipesTestTags.RETRY).performScrollTo().performClick()
    compose.onNodeWithTag(RecipesTestTags.card("1")).assertIsDisplayed()
    assertEquals(2, RecoveryFixture.suggestions)
    compose.onNodeWithTag(RecipesTestTags.BACK_TO_FRIDGE).performClick()
    compose.onNodeWithTag(C.Tag.fridge_screen_container).assertIsDisplayed()
    assertEquals(2, RecoveryFixture.suggestions)
    assertEquals(0, RecoveryFixture.details)
  }

  @Test
  fun detailFailureRetrySuccessAndReturnRetainTheSameSuggestionListAndScroll() {
    request()
    compose.onNodeWithTag(RecipesTestTags.LIST).performScrollToIndex(7)
    RecoveryFixture.detailResult = RecipeDetailResult.Failure(RecipeFailureReason.TIMEOUT)
    compose.onNodeWithTag(RecipesTestTags.card("8")).performClick()
    compose.onNodeWithTag(RecipeDetailTags.ERROR).assertIsDisplayed()
    RecoveryFixture.detailResult = RecipeDetailResult.Success(detailFixture("8"))
    compose.onNodeWithTag(RecipeDetailTags.RETRY).performClick()
    compose.onNodeWithTag(RecipeDetailTags.TITLE).assertTextEquals("Soup")
    compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
    compose.onNodeWithTag(RecipesTestTags.card("8")).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.card("1")).assertIsNotDisplayed()
    assertEquals(1, RecoveryFixture.suggestions)
    assertEquals(2, RecoveryFixture.details)
  }

  @Test
  fun offlinePreviewsUncachedDetailsAndReconnectionOnlyRecoverAfterExplicitAction() {
    request()
    compose.onNodeWithTag(RecipesTestTags.card("1")).performClick()
    compose.onNodeWithTag(RecipeDetailTags.TITLE).assertExists()
    compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
    compose.runOnIdle { RecoveryFixture.online.value = false }
    compose.waitUntil(5000) {
      compose.onAllNodesWithTag(RecipesTestTags.PREVIEWS).fetchSemanticsNodes().size == 1
    }
    compose.onNodeWithTag(RecipesTestTags.RETRIEVED_AT).assertExists()
    compose.onNodeWithTag(RecipesTestTags.matching("1"), true).assertDoesNotExist()
    for ((index, id) in listOf("1", "2").withIndex()) {
      compose.onNodeWithTag(RecipesTestTags.LIST).performScrollToIndex(index)
      compose.onNodeWithTag(RecipesTestTags.card(id)).performClick()
      compose.onNodeWithTag(RecipeDetailTags.ERROR).assertExists()
      compose.onNodeWithTag(RecipeDetailTags.TITLE).assertDoesNotExist()
      compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
    }
    assertEquals(1, RecoveryFixture.suggestions)
    assertEquals(1, RecoveryFixture.details)
    compose.runOnIdle { RecoveryFixture.online.value = true }
    compose.waitUntil(5000) {
      compose.onAllNodesWithTag(RecipesTestTags.RETRY).fetchSemanticsNodes().size == 1
    }
    assertEquals(1, RecoveryFixture.suggestions)
    assertEquals(1, RecoveryFixture.details)
    compose.onNodeWithTag(RecipesTestTags.RETRY).performScrollTo().performClick()
    compose.onNodeWithTag(RecipesTestTags.LIST).performScrollToIndex(0)
    compose.onNodeWithTag(RecipesTestTags.matching("1"), true).assertExists()
    assertEquals(2, RecoveryFixture.suggestions)
  }

  @Test
  fun signOutClearsPersistedPreviewsBeforeShowingWelcome() {
    request()
    val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("recipe-previews", 0)
    compose.waitUntil(5000) { prefs.contains("snapshot") }
    compose.onNodeWithTag(NavigationTestTags.FRIDGE_TAB).performClick()
    compose.onNodeWithTag(NavigationTestTags.PROFILE_ENTRY).performClick()
    compose.onNodeWithText(compose.activity.getString(R.string.auth_sign_out)).performClick()
    compose.waitUntil(5000) {
      compose
          .onAllNodesWithTag(com.android.sharemate.ui.auth.AuthTestTags.WELCOME)
          .fetchSemanticsNodes()
          .size == 1
    }
    assertFalse(prefs.contains("snapshot"))
    assertEquals(1, RecoveryFixture.suggestions)
    assertEquals(0, RecoveryFixture.details)
  }

  @Test
  fun authoritativeMembershipLossEvictsPreviewsAndShowsAccessRecovery() {
    request()
    val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("recipe-previews", 0)
    compose.waitUntil(5000) { prefs.contains("snapshot") }
    compose.runOnIdle { RecoveryFixture.homes.value = emptySet() }
    compose.waitUntil(5000) { !prefs.contains("snapshot") }
    compose.onNodeWithTag(RecipesTestTags.PREVIEWS).assertDoesNotExist()
    compose.onNodeWithTag(RecipeDetailTags.RECOVER_ACCESS).assertIsDisplayed()
    assertEquals(1, RecoveryFixture.suggestions)
  }

  @Test
  fun authoritativeMembershipLossDeletesOnlyThatHouseholdsFavorites() {
    val app = RuntimeEnvironment.getApplication() as ShareMateApplication
    val user = FirebaseAuthTestRule.TEST_USER_ID
    val homes = listOf("student-home", "other-home")
    runBlocking {
      homes.forEach {
        app.recipeFavorites.bind(user, it).add(FavoriteRecipe("1", "Rice", listOf()))
      }
    }
    val prefs = app.getSharedPreferences("recipe_favorites", 0)
    val keys = homes.map { org.json.JSONArray(listOf(user, it)).toString() }
    compose.runOnIdle { RecoveryFixture.homes.value = setOf("student-home") }
    compose.waitUntil(5000) {
      shadowOf(Looper.getMainLooper()).idle()
      !prefs.contains(keys[1])
    }
    assertTrue(prefs.contains(keys[0]))
  }

  @Test
  fun refreshKeepsSameHouseholdPreviewsButSwitchClearsThem() {
    request()
    val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("recipe-previews", 0)
    compose.waitUntil(5000) { prefs.contains("snapshot") }
    val snapshot = prefs.getString("snapshot", null)
    compose.runOnIdle {
      RecoveryFixture.online.value = false
      householdGate().refresh()
    }
    compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
    compose.onNodeWithTag(RecipesTestTags.PREVIEWS).assertIsDisplayed()
    assertEquals(snapshot, prefs.getString("snapshot", null))
    compose.runOnIdle {
      firebase.setHousehold("trusted-student-id", "other-home")
      householdGate().refresh()
    }
    compose.waitUntil(5000) {
      shadowOf(Looper.getMainLooper()).idle()
      firebase.observedHouseholds.lastOrNull() == "other-home" && !prefs.contains("snapshot")
    }
    compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
    compose.onNodeWithTag(RecipesTestTags.PREVIEWS).assertDoesNotExist()
    assertEquals(1, RecoveryFixture.suggestions)
  }

  private fun householdGate(): HouseholdGateViewModel {
    val store = compose.activity.viewModelStore
    val household =
        store
            .keys()
            .mapNotNull { store[it] }
            .filterIsInstance<ViewModelStoreOwner>()
            .single()
            .viewModelStore
    return household
        .keys()
        .mapNotNull { household[it] }
        .filterIsInstance<HouseholdGateViewModel>()
        .single()
  }

  @Test
  fun knownDetailAccessLossInvalidatesBothTheListAndPersistentPreview() {
    request()
    RecoveryFixture.detailResult = RecipeDetailResult.Failure(RecipeFailureReason.ACCESS)
    compose.onNodeWithTag(RecipesTestTags.card("1")).performClick()
    compose.onNodeWithTag(RecipeDetailTags.RECOVER_ACCESS).assertExists()
    compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
    compose.onNodeWithTag(RecipesTestTags.LIST).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.PREVIEWS).assertDoesNotExist()
    compose.onNodeWithTag(RecipeDetailTags.RECOVER_ACCESS).assertExists()
    compose.waitUntil(5000) {
      RuntimeEnvironment.getApplication()
          .getSharedPreferences("recipe-previews", 0)
          .getString("snapshot", null) == null
    }
    assertEquals(1, RecoveryFixture.suggestions)
    assertEquals(1, RecoveryFixture.details)
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipePreviewRestartNavigationTest {
  @get:Rule(order = 0) val firebase = FirebaseAuthTestRule(startSignedIn = true)
  @get:Rule(order = 1)
  val fixture =
      object : ExternalResource() {
        override fun before() = RecoveryFixture.reset()
      }
  @get:Rule(order = 2) val compose = createEmptyComposeRule()

  /** A previously saved recipe with no server detail opens the existing unavailable screen. */
  @Test
  fun savedLegacyPreviewOpensUnavailableRecoveryAndCanReturnToRecipes() {
    val legacyId = "847261"
    runBlocking {
      SharedPreferencesRecipePreviews(RuntimeEnvironment.getApplication(), RecipePreviewIdentity())
          .bind("trusted-student-id", "student-home")
          .write(RecipePreviewSnapshot(listOf(RecipePreview(legacyId, "Rice", null)), 123456))
    }
    RecoveryFixture.detailResult = RecipeDetailResult.Failure(RecipeFailureReason.NOT_FOUND)
    ActivityScenario.launch(RecipeRecoveryTestActivity::class.java).use {
      compose.waitUntil(5000) {
        compose.onAllNodesWithTag(NavigationTestTags.RECIPES_TAB).fetchSemanticsNodes().size == 1
      }
      compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
      compose.waitUntil(5000) {
        compose.onAllNodesWithTag(RecipesTestTags.PREVIEWS).fetchSemanticsNodes().size == 1
      }
      compose.onNodeWithTag(RecipesTestTags.card(legacyId)).performClick()
      compose
          .onNodeWithTag(RecipeDetailTags.ERROR)
          .assertTextEquals(
              RuntimeEnvironment.getApplication().getString(R.string.recipe_detail_unavailable))
      compose.onNodeWithTag(RecipeDetailTags.RETRY).assertDoesNotExist()
      compose.onNodeWithTag(RecipeDetailTags.CONTENT).assertDoesNotExist()
      compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
      compose.onNodeWithTag(RecipesTestTags.card(legacyId)).assertIsDisplayed()
      assertEquals(legacyId, RecoveryFixture.lastDetailId)
      assertEquals(1, RecoveryFixture.details)
      assertEquals(0, RecoveryFixture.suggestions)
    }
  }

  @Test
  fun closingAndRelaunchingTheActivityOfflineReadsOnlyAuthenticatedPreviewsWithoutProviderCalls() {
    ActivityScenario.launch(RecipeRecoveryTestActivity::class.java).use {
      compose.waitUntil(5000) {
        compose.onAllNodesWithTag(C.Tag.fridge_screen_container).fetchSemanticsNodes().size == 1
      }
      compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
      compose.onNodeWithTag(RecipesTestTags.SUGGEST).performClick()
      compose.onNodeWithTag(RecipesTestTags.LIST).assertExists()
      compose.waitUntil(5000) {
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("recipe-previews", 0)
            .contains("snapshot")
      }
    }
    RecoveryFixture.online.value = false
    ActivityScenario.launch(RecipeRecoveryTestActivity::class.java).use {
      compose.waitUntil(5000) {
        compose.onAllNodesWithTag(NavigationTestTags.RECIPES_TAB).fetchSemanticsNodes().size == 1
      }
      compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
      compose.waitUntil(5000) {
        compose.onAllNodesWithTag(RecipesTestTags.PREVIEWS).fetchSemanticsNodes().size == 1
      }
      compose.onNodeWithTag(RecipesTestTags.card("1")).assertIsDisplayed()
      compose.onNodeWithTag(RecipesTestTags.matching("1"), true).assertDoesNotExist()
      assertEquals(1, RecoveryFixture.suggestions)
      assertEquals(0, RecoveryFixture.details)
      compose.onNodeWithTag(RecipesTestTags.card("1")).performClick()
      compose.onNodeWithTag(RecipeDetailTags.ERROR).assertExists()
      compose.onNodeWithTag(RecipeDetailTags.TITLE).assertDoesNotExist()
      compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
      compose.runOnIdle { RecoveryFixture.online.value = true }
      compose.waitUntil(5000) {
        compose.onAllNodesWithTag(RecipesTestTags.RETRY).fetchSemanticsNodes().size == 1
      }
      assertEquals(1, RecoveryFixture.suggestions)
      assertEquals(0, RecoveryFixture.details)
      compose.onNodeWithTag(RecipesTestTags.RETRY).performScrollTo().performClick()
      compose.onNodeWithTag(RecipesTestTags.LIST).performScrollToIndex(0)
      compose.onNodeWithTag(RecipesTestTags.matching("1"), true).assertExists()
      assertEquals(2, RecoveryFixture.suggestions)
      assertEquals(0, RecoveryFixture.details)
    }
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipePreviewOnboardingSignOutTest {
  @get:Rule(order = 0)
  val firebase = FirebaseAuthTestRule(startSignedIn = true, pendingHouseholdLookup = true)
  @get:Rule(order = 1)
  val fixture =
      object : ExternalResource() {
        override fun before() {
          RecoveryFixture.reset()
          runBlocking {
            SharedPreferencesRecipePreviews(RuntimeEnvironment.getApplication())
                .bind("trusted-student-id", "student-home")
                .write(RecipePreviewSnapshot(listOf(RecipePreview("1", "Rice", null)), 123456))
          }
        }
      }
  @get:Rule(order = 2) val compose = createAndroidComposeRule<RecipeRecoveryTestActivity>()

  @Test
  fun signOutBeforeHouseholdResolutionClearsPreviouslyPersistedPreview() {
    compose.runOnIdle { firebase.resolveInitialHousehold(null) }
    compose
        .onNodeWithTag(com.android.sharemate.ui.household.HouseholdGateTestTags.SIGN_OUT)
        .performClick()
    compose.waitUntil(5000) {
      compose
          .onAllNodesWithTag(com.android.sharemate.ui.auth.AuthTestTags.WELCOME)
          .fetchSemanticsNodes()
          .size == 1
    }
    assertFalse(
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("recipe-previews", 0)
            .contains("snapshot"))
    assertEquals(0, RecoveryFixture.suggestions)
    assertEquals(0, RecoveryFixture.details)
  }
}
