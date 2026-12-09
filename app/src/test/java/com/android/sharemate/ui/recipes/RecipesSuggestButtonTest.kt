// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.model.recipes.RecipePreview
import com.android.sharemate.model.recipes.RecipePreviewSnapshot
import com.android.sharemate.resources.C
import com.android.sharemate.ui.fridge.FridgeScreen
import com.android.sharemate.ui.fridge.FridgeUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Suggest Recipes action lives on the Recipes page, not on the fridge screen (#634). When it is
 * enabled is the ViewModel's rule, covered by [RecipesSuggestAvailabilityTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipesSuggestButtonTest {
  @get:Rule val compose = createComposeRule()
  private val state = mutableStateOf<RecipesUiState>(RecipesUiState.Idle)
  private val canSuggest = mutableStateOf(true)
  private var suggestions = 0
  private var retries = 0
  private val soup = RecipeCardData("soup", "Soup", null, 1, 0)
  private val previews =
      RecipesUiState.Previews(
          RecipePreviewSnapshot(listOf(RecipePreview("12", "Rice", null)), 1000L), offline = false)
  private val button
    get() = compose.onNodeWithTag(RecipesTestTags.SUGGEST)

  private fun render() {
    compose.setContent {
      MaterialTheme {
        RecipesContent(
            state.value,
            onRetry = { retries++ },
            selectedOption = null,
            onOptionSelected = {},
            onRecipeSelected = {},
            onBackToFridge = {},
            onSignIn = {},
            onAccess = {},
            onSuggestRecipes = { suggestions++ },
            canSuggestRecipes = canSuggest.value)
      }
    }
  }

  private fun failure(reason: RecipeFailureReason) = RecipesUiState.Error(RecipeFailure(reason))

  @Test
  fun idlePageOffersTheButtonAndNoLongerPointsToTheFridge() {
    render()
    button.assertIsDisplayed().assertIsEnabled().assertTextEquals("Suggest Recipes")
    compose
        .onNodeWithTag(RecipesTestTags.IDLE)
        .assertTextEquals("Tap Suggest Recipes to get started.")
    compose.runOnIdle { assertEquals(0, suggestions) }
    button.performClick()
    compose.runOnIdle {
      assertEquals(1, suggestions)
      assertEquals(0, retries)
    }
  }

  @Test
  fun buttonFollowsTheViewModelRuleInEveryState() {
    render()
    val states =
        listOf(
            RecipesUiState.Loading,
            RecipesUiState.EmptyInventory,
            RecipesUiState.Success(listOf(soup), 1L),
            RecipesUiState.Success(emptyList()),
            RecipesUiState.Refreshing(RecipesUiState.Success(listOf(soup), 1L)),
            previews,
            failure(RecipeFailureReason.OFFLINE),
            failure(RecipeFailureReason.SERVICE),
            failure(RecipeFailureReason.AUTHENTICATION),
            failure(RecipeFailureReason.ACCESS),
        )
    for (value in states) {
      compose.runOnIdle {
        state.value = value
        canSuggest.value = false
      }
      button.assertIsDisplayed().assertIsNotEnabled().performClick()
      compose.runOnIdle {
        assertEquals("disabled in $value", 0, suggestions)
        canSuggest.value = true
      }
      button.assertIsEnabled().performClick()
      compose.runOnIdle {
        assertEquals("enabled in $value", 1, suggestions)
        suggestions = 0
      }
    }
    compose.runOnIdle { assertEquals(0, retries) }
  }

  @Test
  fun authenticationAndAccessFailuresKeepTheirOwnWayOut() {
    canSuggest.value = false
    state.value = failure(RecipeFailureReason.AUTHENTICATION)
    render()
    button.assertIsNotEnabled()
    compose.onNodeWithTag(RecipeDetailTags.RECOVER_AUTH).performScrollTo().assertIsEnabled()
    compose.runOnIdle { state.value = failure(RecipeFailureReason.ACCESS) }
    button.assertIsNotEnabled()
    compose.onNodeWithTag(RecipeDetailTags.RECOVER_ACCESS).performScrollTo().assertIsEnabled()
  }

  @Test
  fun fridgeScreenNoLongerShowsTheButtonInAnyFridge() {
    val fridge = mutableStateOf(FridgeUiState(fridgeType = FridgeType.SHARED))
    compose.setContent {
      MaterialTheme { FridgeScreen(fridge.value, emptyMap(), onBarcodeDetected = {}) }
    }
    compose.onNodeWithTag(C.Tag.fridge_screen_container).assertIsDisplayed()
    compose.onNodeWithText("Suggest Recipes").assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.SUGGEST).assertDoesNotExist()
    compose.runOnIdle { fridge.value = FridgeUiState(fridgeType = FridgeType.PRIVATE) }
    compose.onNodeWithTag(C.Tag.fridge_screen_container).assertIsDisplayed()
    compose.onNodeWithText("Suggest Recipes").assertDoesNotExist()
  }
}
