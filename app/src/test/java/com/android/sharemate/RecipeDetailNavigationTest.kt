// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate

import android.content.ComponentName
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStoreOwner
import com.android.sharemate.model.recipes.*
import com.android.sharemate.resources.C
import com.android.sharemate.ui.household.HouseholdGateViewModel
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.recipes.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

class RecipeDetailTestActivity : ImmediateStoreMainActivity() {
  override fun createRecipeRepository(userId: String, householdId: String) = RecipeRepository {
    DetailNavigationFixture.suggestions++
    RecipeRequestResult.Success(
        DetailNavigationFixture.ids.map { RecipeSuggestion(it, "Recipe $it", null, 1, 0) })
  }

  override fun createRecipeDetailRepository(userId: String, householdId: String) =
      RecipeDetailRepository { id ->
        val request = CompletableDeferred<RecipeDetailResult>()
        DetailNavigationFixture.requests += Triple(householdId, id, request)
        try {
          request.await()
        } catch (e: CancellationException) {
          DetailNavigationFixture.cancelled++
          throw e
        }
      }

  override fun createRecipeFavorites(userId: String, householdId: String) =
      DetailNavigationFixture.favorites
}

private object DetailNavigationFixture {
  val defaultIds = (1..10).map(Int::toString)
  var ids = defaultIds
  var suggestions = 0
  var cancelled = 0
  var favorites = FakeRecipeFavorites()
  val requests = mutableListOf<Triple<String, String, CompletableDeferred<RecipeDetailResult>>>()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipeDetailNavigationTest {
  @get:Rule(order = 0)
  val firebase = FirebaseAuthTestRule(startSignedIn = true, pendingHouseholdLookup = true)
  @get:Rule(order = 1)
  val fixture =
      object : ExternalResource() {
        override fun before() {
          DetailNavigationFixture.ids = DetailNavigationFixture.defaultIds
          DetailNavigationFixture.suggestions = 0
          DetailNavigationFixture.cancelled = 0
          DetailNavigationFixture.requests.clear()
          DetailNavigationFixture.favorites = FakeRecipeFavorites()
          val app = RuntimeEnvironment.getApplication()
          shadowOf(app.packageManager)
              .addActivityIfNotPresent(ComponentName(app, RecipeDetailTestActivity::class.java))
        }
      }
  @get:Rule(order = 2) val compose = createAndroidComposeRule<RecipeDetailTestActivity>()

  private fun suggestions() {
    compose.runOnIdle { firebase.resolveInitialHousehold() }
    compose.waitUntil(5000) {
      compose.onAllNodesWithTag(C.Tag.fridge_screen_container).fetchSemanticsNodes().size == 1
    }
    compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
    compose.onNodeWithTag(RecipesTestTags.SUGGEST).performClick()
    compose.onNodeWithTag(RecipesTestTags.LIST).assertExists()
  }

  @Test
  fun fridgeToDetailsRotationAndBackPreserveListScrollAndDoNotRefetch() {
    suggestions()
    compose.onNodeWithTag(RecipesTestTags.LIST).performScrollToIndex(7)
    val card = compose.onNodeWithTag(RecipesTestTags.card("8"))
    card.assertIsDisplayed()
    val activate = card.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
    compose.runOnIdle {
      activate()
      activate()
    }
    compose.onNodeWithTag(RecipeDetailTags.LOADING).assertExists()
    compose.runOnIdle {
      assertEquals(1, DetailNavigationFixture.requests.size)
      assertEquals("8", DetailNavigationFixture.requests.single().second)
      assertEquals("student-home", DetailNavigationFixture.requests.single().first)
    }
    compose.activityRule.scenario.recreate()
    compose.onNodeWithTag(RecipeDetailTags.LOADING).assertExists()
    compose.runOnIdle {
      assertEquals(1, DetailNavigationFixture.requests.size)
      DetailNavigationFixture.requests
          .single()
          .third
          .complete(RecipeDetailResult.Success(detailFixture("8")))
    }
    compose.onNodeWithTag(RecipeDetailTags.TITLE).assertTextEquals("Soup")
    compose.activityRule.scenario.recreate()
    compose.onNodeWithTag(RecipeDetailTags.TITLE).assertTextEquals("Soup")
    compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
    compose.onNodeWithTag(RecipesTestTags.card("8")).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.card("1")).assertIsNotDisplayed()
    compose.runOnIdle {
      assertEquals(1, DetailNavigationFixture.suggestions)
      assertEquals(1, DetailNavigationFixture.requests.size)
    }
  }

  @Test
  fun unsupportedProviderIdsNeverCreateADetailDestinationOrRequest() {
    val ids = listOf("", "12/34", "12%2F34", "12 34", "１２", "9007199254740992")
    DetailNavigationFixture.ids = ids
    suggestions()
    ids.forEachIndexed { index, id ->
      compose.onNodeWithTag(RecipesTestTags.LIST).performScrollToIndex(index)
      compose.onNodeWithTag(RecipesTestTags.card(id)).performClick()
      compose.onNodeWithTag(RecipeDetailTags.BACK).assertDoesNotExist()
    }
    assertTrue(DetailNavigationFixture.requests.isEmpty())
    assertEquals(1, DetailNavigationFixture.suggestions)
  }

  @Test
  fun detailViewModelKeysSeparateUsersAndHouseholds() {
    val scopes = listOf("a" to "b", "a" to "c", "b" to "b", "a:b" to "c", "a" to "b:c")
    assertEquals(
        scopes.size,
        scopes.map { (user, home) -> recipeDetailViewModelKey(user, home) }.toSet().size)
  }

  @Test
  fun detailRetryNeverRequestsSuggestionsAndDepartureCancelsThePendingDetail() {
    suggestions()
    compose.onNodeWithTag(RecipesTestTags.card("1")).performClick()
    compose.runOnIdle {
      DetailNavigationFixture.requests
          .single()
          .third
          .complete(RecipeDetailResult.Failure(RecipeDetailFailure.OFFLINE))
    }
    compose.onNodeWithTag(RecipeDetailTags.RETRY).performClick()
    compose.onNodeWithTag(RecipeDetailTags.LOADING).assertExists()
    compose.runOnIdle {
      assertEquals(2, DetailNavigationFixture.requests.size)
      assertEquals(1, DetailNavigationFixture.suggestions)
    }
    compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
    compose.runOnIdle {
      DetailNavigationFixture.requests
          .last()
          .third
          .complete(RecipeDetailResult.Success(detailFixture()))
    }
    compose.onNodeWithTag(RecipesTestTags.LIST).assertExists()
    compose.onNodeWithTag(RecipeDetailTags.TITLE).assertDoesNotExist()
    compose.runOnIdle { assertEquals(1, DetailNavigationFixture.suggestions) }
  }

  @Test
  fun signOutCancelsPendingDetailsAndSigningBackInDoesNotRestoreThem() {
    suggestions()
    compose.onNodeWithTag(RecipesTestTags.card("1")).performClick()
    compose.runOnIdle { firebase.setSession(null) }
    compose.onNodeWithTag(RecipeDetailTags.LOADING).assertDoesNotExist()
    compose.waitUntil(5000) { DetailNavigationFixture.cancelled == 1 }
    compose.runOnIdle {
      DetailNavigationFixture.requests
          .single()
          .third
          .complete(RecipeDetailResult.Success(detailFixture("1")))
      firebase.setHousehold("trusted-student-id", "student-home")
      firebase.setSession("trusted-student-id")
    }
    compose.waitUntil(5000) {
      compose.onAllNodesWithTag(C.Tag.fridge_screen_container).fetchSemanticsNodes().size == 1
    }
    compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
    compose.onNodeWithTag(RecipesTestTags.IDLE).assertExists()
    compose.onNodeWithTag(RecipeDetailTags.TITLE).assertDoesNotExist()
  }

  @Test
  fun sameUserHouseholdSwitchCancelsDetailsAndBindsNewRequestToNewHome() {
    suggestions()
    compose.onNodeWithTag(RecipesTestTags.card("1")).performClick()
    compose.runOnIdle {
      firebase.setHousehold("trusted-student-id", "other-home")
      val store = compose.activity.viewModelStore
      val householdStore =
          store
              .keys()
              .mapNotNull { store[it] }
              .filterIsInstance<ViewModelStoreOwner>()
              .single()
              .viewModelStore
      householdStore
          .keys()
          .mapNotNull { householdStore[it] }
          .filterIsInstance<HouseholdGateViewModel>()
          .single()
          .refresh()
    }
    compose.waitUntil(5000) {
      compose.onAllNodesWithTag(C.Tag.fridge_screen_container).fetchSemanticsNodes().size == 1
    }
    compose.waitUntil(5000) { DetailNavigationFixture.cancelled == 1 }
    compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
    compose.onNodeWithTag(RecipesTestTags.SUGGEST).performClick()
    compose.onNodeWithTag(RecipesTestTags.card("1")).performClick()
    compose.runOnIdle {
      assertEquals("other-home", DetailNavigationFixture.requests.last().first)
      DetailNavigationFixture.requests
          .last()
          .third
          .complete(RecipeDetailResult.Success(detailFixture("1").copy(title = "New household")))
      DetailNavigationFixture.requests
          .first()
          .third
          .complete(RecipeDetailResult.Success(detailFixture("1").copy(title = "Old household")))
    }
    compose.onNodeWithTag(RecipeDetailTags.TITLE).assertTextEquals("New household")
    compose.runOnIdle { assertEquals(2, DetailNavigationFixture.suggestions) }
  }

  @Test
  fun favoriteOpensItsDetailWithoutSuggestionsAndTheDetailStarUpdatesTheList() {
    DetailNavigationFixture.favorites =
        FakeRecipeFavorites(listOf(FavoriteRecipe("42", "Stored soup", listOf("Rice"))))
    compose.runOnIdle { firebase.resolveInitialHousehold() }
    compose.waitUntil(5000) {
      compose.onAllNodesWithTag(C.Tag.fridge_screen_container).fetchSemanticsNodes().size == 1
    }
    compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
    compose.onNodeWithTag(RecipesTestTags.FAVORITES_CHIP).performClick()
    compose.onNodeWithTag(RecipesTestTags.favoriteItem("42")).performClick()
    compose.runOnIdle {
      assertEquals("42", DetailNavigationFixture.requests.single().second)
      DetailNavigationFixture.requests
          .single()
          .third
          .complete(RecipeDetailResult.Success(detailFixture("42")))
    }
    compose.onNodeWithTag(RecipeDetailTags.FAVORITE).assertIsOn().performClick()
    compose.onNodeWithTag(RecipeDetailTags.FAVORITE).assertIsOff()
    compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
    compose.onNodeWithTag(RecipesTestTags.FAVORITES_EMPTY).assertIsDisplayed()
    compose.runOnIdle {
      assertEquals(0, DetailNavigationFixture.suggestions)
      assertTrue(DetailNavigationFixture.favorites.current.isEmpty())
    }
  }
}
