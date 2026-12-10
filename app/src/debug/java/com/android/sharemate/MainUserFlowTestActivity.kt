// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.FirebaseItemRepository
import com.android.sharemate.model.recipes.FirebaseRecipeDetailRepository
import com.android.sharemate.model.recipes.FirebaseRecipeRepository
import com.android.sharemate.model.recipes.RecipeDetailRepository
import com.android.sharemate.model.recipes.RecipeIngredientExpiryProvider
import com.android.sharemate.model.recipes.RecipeIngredientProvider
import com.android.sharemate.model.recipes.RecipeRepository
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FirebaseExpirationPreferencesRepository
import com.android.sharemate.notifications.push.CurrentUserIdProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

class MainUserFlowTestActivity : MainActivity() {
  companion object {
    /** A fixed external recipe response, while inventory and app navigation stay real. */
    var recipeSuggestionFixture: (suspend (List<String>) -> Any?)? = null

    /** A fixed external detail response for the selected provider ID. */
    var recipeDetailFixture: (suspend (String) -> Any?)? = null
  }

  // Each test controls only its activity; the default never contacts an external image service.
  var imageLookup: suspend (String) -> FoodImageSearchResult = { FoodImageSearchResult.NotFound }

  override fun createFoodImageSelector() =
      FoodImageSelector(
          object : FoodImageRepository {
            override suspend fun searchByTitle(title: String) = imageLookup(title)

            /** Uses the configured fixture lookup; [candidateLimit] does not change its result. */
            override suspend fun searchByTitle(title: String, candidateLimit: Int) =
                imageLookup(title)
          })

  override fun createRecipeRepository(userId: String, householdId: String): RecipeRepository {
    val fixture =
        recipeSuggestionFixture ?: return super.createRecipeRepository(userId, householdId)
    val firestore = FirebaseFirestore.getInstance()
    val items =
        FirebaseItemRepository(
            firestore, CurrentUserIdProvider { FirebaseAuth.getInstance().currentUser?.uid })
    val provider =
        RecipeIngredientExpiryProvider(
            RecipeIngredientProvider(items),
            ExpirationPreferencesProvider(FirebaseExpirationPreferencesRepository(firestore)))
    return FirebaseRecipeRepository({ provider.ingredients(householdId, userId) }, fixture)
  }

  override fun createRecipeDetailRepository(
      userId: String,
      householdId: String
  ): RecipeDetailRepository =
      recipeDetailFixture?.let(::FirebaseRecipeDetailRepository)
          ?: super.createRecipeDetailRepository(userId, householdId)
}
