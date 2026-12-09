// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.resources.C
import com.android.sharemate.ui.fridge.FridgeScreen
import com.android.sharemate.ui.fridge.FridgeUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Suggest Recipes action lives on the Recipes page, not on the fridge screen (#634). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipesSuggestButtonTest {
  @get:Rule val compose = createComposeRule()
  private val state = mutableStateOf<RecipesUiState>(RecipesUiState.Idle)
  private val remaining = mutableStateOf(0L)
  private var suggestions = 0
  private var retries = 0
  private val soup = RecipeCardData("soup", "Soup", null, 1, 0)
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
            remainingMillis = remaining.value,
            onBackToFridge = {},
            onSignIn = {},
            onAccess = {},
            onSuggestRecipes = { suggestions++ })
      }
    }
  }

  private fun show(value: RecipesUiState) = compose.runOnIdle { state.value = value }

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
  fun buttonAsksAgainFromEveryFinishedState() {
    render()
    val finished =
        listOf(
            RecipesUiState.EmptyInventory,
            RecipesUiState.Success(listOf(soup), 1L),
            RecipesUiState.Success(emptyList()),
            RecipesUiState.Error(RecipesErrorReason.OFFLINE),
            RecipesUiState.Error(RecipesErrorReason.SERVICE),
        )
    for ((index, value) in finished.withIndex()) {
      show(value)
      button.assertIsDisplayed().assertIsEnabled().performClick()
      compose.runOnIdle { assertEquals("after $value", index + 1, suggestions) }
    }
    compose.runOnIdle { assertEquals(0, retries) }
  }

  @Test
  fun buttonIsDisabledWhileARequestRunsSoADoubleTapSendsNothingMore() {
    render()
    for (running in
        listOf(
            RecipesUiState.Loading,
            RecipesUiState.Refreshing(RecipesUiState.Success(listOf(soup), 1L)))) {
      show(running)
      button.assertIsDisplayed().assertIsNotEnabled()
      button.performClick()
      button.performClick()
    }
    compose.runOnIdle { assertEquals(0, suggestions) }
    show(RecipesUiState.Success(listOf(soup), 1L))
    button.assertIsEnabled().performClick()
    compose.runOnIdle { assertEquals(1, suggestions) }
  }

  @Test
  fun buttonWaitsForTheRetryCooldownAndUnlocksAtZero() {
    state.value = RecipesUiState.Error(RecipesErrorReason.SERVICE)
    remaining.value = 1L
    render()
    button.assertIsNotEnabled().performClick()
    compose.runOnIdle {
      assertEquals(0, suggestions)
      remaining.value = 0L
    }
    button.assertIsEnabled().performClick()
    compose.runOnIdle { assertEquals(1, suggestions) }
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
