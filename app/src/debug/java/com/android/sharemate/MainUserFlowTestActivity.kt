// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import kotlinx.coroutines.flow.flowOf

class MainUserFlowTestActivity : MainActivity() {
  companion object {
    /** A fixed external recipe response, while inventory and app navigation stay real. */
    var recipeSuggestionFixture: (suspend (List<String>) -> Any?)? = null

    /** A fixed external detail response for the selected provider ID. */
    var recipeDetailFixture: (suspend (String) -> Any?)? = null
  }

  // Each test controls only its activity; the default never contacts an external image service.
  var imageLookup: suspend (String) -> FoodImageSearchResult = { FoodImageSearchResult.NotFound }

  // The emulator's public internet probe does not decide this local Firebase journey.
  override fun recipeConnectivity() = flowOf<Boolean?>(true)

  override fun createFoodImageSelector() =
      FoodImageSelector(
          object : FoodImageRepository {
            override suspend fun searchByTitle(title: String) = imageLookup(title)

            /** Uses the configured fixture lookup; [candidateLimit] does not change its result. */
            override suspend fun searchByTitle(title: String, candidateLimit: Int) =
                imageLookup(title)
          })

  override fun recipeSuggestionRequest(householdId: String): suspend (List<String>) -> Any? =
      recipeSuggestionFixture ?: super.recipeSuggestionRequest(householdId)

  override fun recipeDetailRequest(householdId: String): suspend (String) -> Any? =
      recipeDetailFixture ?: super.recipeDetailRequest(householdId)
}
