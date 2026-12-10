// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import com.android.sharemate.model.recipes.FirebaseRecipeDetailRepository
import com.android.sharemate.model.recipes.FirebaseRecipeRepository
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exposes the production recipe factories without changing their dependency graph. */
class RecipeFactoryProbeActivity : ImmediateStoreMainActivity() {
  fun suggestion(userId: String, householdId: String) = createRecipeRepository(userId, householdId)

  fun detail(userId: String, householdId: String) =
      createRecipeDetailRepository(userId, householdId)

  fun suggestionTransport(householdId: String) = recipeSuggestionRequest(householdId)

  fun detailTransport(householdId: String) = recipeDetailRequest(householdId)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MainActivityRecipeFactoryTest {
  @get:Rule val firebase = FirebaseAuthTestRule()

  @Test
  fun productionFactoriesUseTheRecipeAdaptersAndCallableSeams() {
    Robolectric.buildActivity(RecipeFactoryProbeActivity::class.java).use { controller ->
      val activity = controller.get()
      assertTrue(activity.suggestion("alice", "home") is FirebaseRecipeRepository)
      assertTrue(activity.detail("alice", "home") is FirebaseRecipeDetailRepository)
      assertNotNull(activity.suggestionTransport("home"))
      assertNotNull(activity.detailTransport("home"))
    }
  }
}
