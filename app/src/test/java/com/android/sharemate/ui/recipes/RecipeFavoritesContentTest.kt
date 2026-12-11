// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.android.sharemate.model.recipes.*
import com.android.sharemate.ui.theme.Dimens
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Favorites chip, stars on cards and details, and the Favorites view. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipeFavoritesContentTest {
  @get:Rule val compose = createComposeRule()
  private val card = RecipeCardData("12", "Soup", null, 2, 1, listOf("Salt"))
  private val state = mutableStateOf<RecipesUiState>(RecipesUiState.Success(listOf(card)))
  private val favorites = mutableStateOf(RecipeFavoritesUiState())
  private val detail = mutableStateOf<RecipeDetailUiState>(RecipeDetailUiState.Loading)
  private val detailFavorite = mutableStateOf(RecipeDetailFavorite())
  private val toggled = mutableListOf<String>()
  private val shown = mutableListOf<Boolean>()
  private var selected: String? = null
  private var requests = 0
  private val newer = FavoriteRecipe("2", "Newer", listOf("Rice", "Salt"))
  private val older = FavoriteRecipe("1", "Older", emptyList())

  private fun render() =
      compose.setContent {
        MaterialTheme {
          RecipesContent(
              state.value,
              { requests++ },
              onRecipeSelected = { selected = it },
              selectedOption = null,
              onOptionSelected = {},
              remainingMillis = 0,
              onBackToFridge = {},
              onSignIn = {},
              onAccess = {},
              onSuggestRecipes = { requests++ },
              canSuggestRecipes = true,
              favorites = favorites.value,
              onToggleFavorite = { id, favorite -> toggled += "$id:$favorite" },
              onShowFavorites = { shown += it })
        }
      }

  private fun renderDetail() =
      compose.setContent {
        MaterialTheme {
          RecipeDetailContent(
              detail.value,
              {},
              {},
              favorite = detailFavorite.value,
              onToggleFavorite = { toggled += "detail:$it" })
        }
      }

  private fun star(id: String) = compose.onNodeWithTag(RecipesTestTags.favorite(id))

  @Test
  fun chipIsVisibleInEverySuggestionStateAndNeverRequests() {
    render()
    val preview = RecipePreview("7", "Old soup", null)
    val states =
        listOf(
            RecipesUiState.Idle,
            RecipesUiState.Loading,
            RecipesUiState.Error(RecipeFailureReason.NETWORK),
            RecipesUiState.Previews(RecipePreviewSnapshot(listOf(preview), 1L), offline = true),
            RecipesUiState.EmptyInventory,
            RecipesUiState.Success(listOf(card)))
    for (value in states) {
      compose.runOnIdle { state.value = value }
      compose
          .onNodeWithTag(RecipesTestTags.FAVORITES_CHIP)
          .assertIsDisplayed()
          .assertIsNotSelected()
    }
    compose.onNodeWithTag(RecipesTestTags.FAVORITES_CHIP).performClick()
    assertEquals(listOf(true), shown)
    assertEquals(0, requests)
  }

  @Test
  fun offlinePreviewCardsHaveNoStar() {
    state.value =
        RecipesUiState.Previews(
            RecipePreviewSnapshot(listOf(RecipePreview("7", "Old soup", null)), 1L), offline = true)
    render()
    compose.onNodeWithTag(RecipesTestTags.card("7")).assertExists()
    star("7").assertDoesNotExist()
  }

  @Test
  fun cardStarShowsStateNamesTheRecipeAndTogglesWithoutOpeningDetails() {
    render()
    star("12")
        .assertIsOff()
        .assertContentDescriptionEquals("Favorite: Soup")
        .assertWidthIsAtLeast(Dimens.minTouchTarget)
        .assertHeightIsAtLeast(Dimens.minTouchTarget)
        .performClick()
    assertEquals(listOf("12:true"), toggled)
    assertNull(selected)
    compose.runOnIdle { favorites.value = RecipeFavoritesUiState(listOf(older.copy(id = "12"))) }
    star("12").assertIsOn().performClick()
    assertEquals(listOf("12:true", "12:false"), toggled)
    compose.onNodeWithTag(RecipesTestTags.card("12")).performClick()
    assertEquals("12", selected)
  }

  @Test
  fun favoritesViewListsNewestFirstWithIngredientsAndNoCounts() {
    favorites.value = RecipeFavoritesUiState(listOf(newer, older), showing = true)
    render()
    compose.onNodeWithTag(RecipesTestTags.FAVORITES_CHIP).assertIsSelected()
    compose.onNodeWithTag(RecipesTestTags.SUGGEST).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.card("12")).assertDoesNotExist()
    val top = { id: String ->
      compose.onNodeWithTag(RecipesTestTags.favoriteItem(id)).getUnclippedBoundsInRoot().top
    }
    assertTrue(top("2") < top("1"))
    compose.onNodeWithText("Ingredients: Rice, Salt").assertIsDisplayed()
    compose.onAllNodesWithText("Ingredients", substring = true).assertCountEquals(1)
    compose.onAllNodesWithText("Missing", substring = true).assertCountEquals(0)
    compose.onAllNodesWithText("matching", substring = true).assertCountEquals(0)
    compose.onNodeWithTag(RecipesTestTags.FAVORITES_EMPTY).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.favoriteItem("2")).performClick()
    assertEquals("2", selected)
    star("1").assertIsOn().assertContentDescriptionEquals("Favorite: Older").performClick()
    assertEquals(listOf("1:false"), toggled)
    assertEquals("2", selected)
    compose.onNodeWithTag(RecipesTestTags.FAVORITES_CHIP).performClick()
    assertEquals(listOf(false), shown)
    assertEquals(0, requests)
  }

  @Test
  fun emptyFavoritesShowAMessage() {
    favorites.value = RecipeFavoritesUiState(showing = true)
    render()
    compose.onNodeWithTag(RecipesTestTags.FAVORITES_EMPTY).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.FAVORITES_FULL).assertDoesNotExist()
  }

  @Test
  fun limitMessageIsShownInBothViews() {
    render()
    for (showing in listOf(false, true)) {
      compose.runOnIdle { favorites.value = RecipeFavoritesUiState(showing = showing) }
      compose.onNodeWithTag(RecipesTestTags.FAVORITES_FULL).assertDoesNotExist()
      compose.runOnIdle {
        favorites.value = RecipeFavoritesUiState(showing = showing, limitReached = true)
      }
      compose
          .onNodeWithTag(RecipesTestTags.FAVORITES_FULL)
          .assertTextContains("up to $MAX_RECIPE_FAVORITES", substring = true)
    }
  }

  @Test
  fun detailStarAppearsOnlyOnSuccess() {
    renderDetail()
    val failures =
        listOf(
            RecipeDetailUiState.Loading,
            RecipeDetailUiState.NotLoaded,
            RecipeDetailUiState.Error(RecipeDetailFailure.NETWORK))
    for (value in failures) {
      compose.runOnIdle { detail.value = value }
      compose.onNodeWithTag(RecipeDetailTags.FAVORITE).assertDoesNotExist()
    }
    compose.runOnIdle { detail.value = RecipeDetailUiState.Success(detailFixture()) }
    compose
        .onNodeWithTag(RecipeDetailTags.FAVORITE)
        .assertIsOff()
        .assertContentDescriptionEquals("Favorite: Soup")
        .performClick()
    assertEquals(listOf("detail:true"), toggled)
    compose.onNodeWithTag(RecipeDetailTags.FAVORITE_FULL).assertDoesNotExist()
    compose.runOnIdle { detailFavorite.value = RecipeDetailFavorite(true, limitReached = true) }
    compose.onNodeWithTag(RecipeDetailTags.FAVORITE).assertIsOn()
    compose.onNodeWithTag(RecipeDetailTags.FAVORITE_FULL).assertIsDisplayed()
  }
}
