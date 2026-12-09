// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.android.sharemate.model.recipes.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipeRecoveryContentTest {
  @get:Rule val compose = createComposeRule()
  private val state = mutableStateOf<RecipesUiState>(RecipesUiState.Idle)
  private val remaining = mutableStateOf(0L)
  private var retries = 0
  private var backs = 0
  private var auth = 0
  private var access = 0
  private var selected: String? = null

  private fun render(font: Float = 1f) {
    compose.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, font)) {
        MaterialTheme {
          RecipesContent(
              state.value,
              { retries++ },
              onRecipeSelected = { selected = it },
              selectedOption = null,
              onOptionSelected = {},
              remainingMillis = remaining.value,
              onBackToFridge = { backs++ },
              onSignIn = { auth++ },
              onAccess = { access++ },
              onSuggestRecipes = {},
              canSuggestRecipes = true)
        }
      }
    }
  }

  @Test
  fun emptyInventoryAndNoMatchesHaveDifferentMessagesAndUsefulFridgeRecovery() {
    state.value = RecipesUiState.EmptyInventory
    render(2f)
    compose.onNodeWithTag("recipes_empty_inventory").assertExists()
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertDoesNotExist()
    compose.onNodeWithTag("recipes_back_fridge").performScrollTo().performClick()
    assertEquals(1, backs)
    compose.runOnIdle { state.value = RecipesUiState.Success(emptyList(), 123456) }
    compose.onNodeWithTag("recipes_empty_inventory").assertDoesNotExist()
    compose
        .onNodeWithTag(RecipesTestTags.EMPTY)
        .assertTextContains("No matching recipes", substring = true)
    assertEquals(0, retries)
  }

  @Test
  fun cooldownIsExplainedAndDisabledUntilExplicitRetryBecomesAvailable() {
    state.value = RecipesUiState.Error(RecipeFailure(RecipeFailureReason.COOLDOWN, 30000))
    remaining.value = 30000
    render()
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertIsNotEnabled()
    compose.onNodeWithTag("recipe_retry_wait").assertTextContains("30", substring = true)
    compose.runOnIdle { remaining.value = 0 }
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertIsEnabled()
    assertEquals(0, retries)
    compose.onNodeWithTag(RecipesTestTags.RETRY).performClick()
    assertEquals(1, retries)
  }

  @Test
  fun authAndAccessOfferTheirOwnRecoveryInsteadOfProviderRetry() {
    render()
    compose.runOnIdle { state.value = RecipesUiState.Error(RecipeFailureReason.AUTHENTICATION) }
    compose.onNodeWithTag("recipe_recover_auth").performClick()
    assertEquals(1, auth)
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertDoesNotExist()
    compose.runOnIdle { state.value = RecipesUiState.Error(RecipeFailureReason.ACCESS) }
    compose.onNodeWithTag("recipe_recover_access").performClick()
    assertEquals(1, access)
    assertEquals(0, retries)
  }

  @Test
  fun providerQuotaHasNoInventedResetOrImmediateRetryWhileDailyQuotaShowsKnownTime() {
    state.value = RecipesUiState.Error(RecipeFailureReason.PROVIDER_QUOTA)
    render()
    compose.onNodeWithTag(RecipesTestTags.ERROR).assertTextContains("not known", substring = true)
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertDoesNotExist()
    compose.onAllNodesWithText("Daily allowance resets", substring = true).assertCountEquals(0)
    compose.runOnIdle {
      state.value =
          RecipesUiState.Error(RecipeFailure(RecipeFailureReason.DAILY_QUOTA, 1000, 123456))
      remaining.value = 1000
    }
    compose.onAllNodesWithText("Daily allowance resets", substring = true).assertCountEquals(1)
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertIsNotEnabled()
  }

  @Test
  fun refreshFailureKeepsScrollAndCardsButErrorIsVisibleAboveTheList() {
    val previous =
        RecipesUiState.Success(
            (1..10).map { RecipeCardData("$it", "Recipe $it", null, 1, 0) }, 123456)
    state.value = previous
    render()
    compose.onNodeWithTag(RecipesTestTags.LIST).performScrollToIndex(7)
    compose.runOnIdle {
      state.value = RecipesUiState.Error(RecipeFailure(RecipeFailureReason.SERVICE), previous)
    }
    compose.onNodeWithTag(RecipesTestTags.ERROR).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.card("8")).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.card("1")).assertIsNotDisplayed()
  }

  @Test
  fun datedOfflinePreviewsWithoutAnImageKeepIdBasedActivationAndNeverInventCounts() {
    state.value =
        RecipesUiState.Previews(
            RecipePreviewSnapshot(listOf(RecipePreview("12", "Rice", null)), 123456), true)
    render()
    compose
        .onNodeWithTag("recipes_retrieved_at")
        .assertTextContains(recipeDisplayTime(123456), substring = true)
    compose.onNodeWithTag(RecipesTestTags.matching("12"), true).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.image("12"), true).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.placeholder("12"), true).assertExists()
    compose.onNodeWithTag(RecipesTestTags.card("12")).assertHasClickAction().performClick()
    assertEquals("12", selected)
    assertEquals(0, retries)
  }

  @Test
  fun savedPreviewRefreshExplainsAndDisablesAnyRetainedApplicationCooldown() {
    state.value = RecipesUiState.Previews(RecipePreviewSnapshot(emptyList(), 123456), false)
    remaining.value = 30000
    render()
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertIsNotEnabled()
    compose.onNodeWithText("Retry available in 30 s.").assertExists()
    compose.runOnIdle { remaining.value = 0 }
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertIsEnabled()
    assertEquals(0, retries)
  }
}
