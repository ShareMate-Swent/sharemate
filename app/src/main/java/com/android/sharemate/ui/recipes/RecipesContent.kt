// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import coil.ImageLoader
import coil.imageLoader
import com.android.sharemate.R
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.theme.Dimens
import java.util.concurrent.TimeUnit

/**
 * Stateless presentation: the caller owns request state and retry; no data source is created here.
 *
 * @param onRetry Repeats a failed request. It is offered only for failures that allow a retry and
 *   waits for that failure's cooldown, unlike [onSuggestRecipes], which is the page action.
 * @param onSuggestRecipes Asks for new suggestions from the Suggest Recipes button.
 * @param canSuggestRecipes Whether that button is enabled; the ViewModel owns the rule.
 * @param onRecipeSelected Receives the stable provider ID of the activated card or favourite.
 * @param favorites Stored favourites and whether the Favorites view replaces the suggestions.
 * @param onToggleFavorite Receives the ID of the recipe whose star was tapped and the state the
 *   user asked for: true stars it, false unstars it.
 * @param onShowFavorites Shows or hides the Favorites view; it never requests recipes.
 */
@Composable
fun RecipesContent(
    state: RecipesUiState,
    onRetry: () -> Unit,
    selectedOption: RecipePresentationOption?,
    onOptionSelected: (RecipePresentationOption?) -> Unit,
    onRecipeSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader = LocalContext.current.imageLoader,
    remainingMillis: Long = 0,
    onBackToFridge: () -> Unit,
    onSignIn: () -> Unit,
    onAccess: () -> Unit,
    onSuggestRecipes: () -> Unit,
    canSuggestRecipes: Boolean,
    favorites: RecipeFavoritesUiState = RecipeFavoritesUiState(),
    onToggleFavorite: (String, Boolean) -> Unit = { _, _ -> },
    onShowFavorites: (Boolean) -> Unit = {},
) {
  if (favorites.showing) {
    RecipeFavoritesContent(
        favorites, onShowFavorites, onRecipeSelected, onToggleFavorite, modifier = modifier)
    return
  }
  val previews = state as? RecipesUiState.Previews
  val listTag =
      if (state.liveResult?.recipes?.isNotEmpty() == true || previews != null) RecipesTestTags.LIST
      else RecipesTestTags.STATUS_LIST
  val success = state.liveResult
  val error = state.recoveryError
  Column(
      modifier
          .fillMaxSize()
          .padding(
              horizontal = Dimens.screenHorizontalPadding, vertical = Dimens.screenVerticalPadding),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        RecipesHeader(favorites, onShowFavorites)
        AppPrimaryButton(
            text = stringResource(R.string.recipes_suggest),
            onClick = onSuggestRecipes,
            enabled = canSuggestRecipes,
            modifier = Modifier.testTag(RecipesTestTags.SUGGEST))
        if (success != null) {
          RecipeOptionsBar(selectedOption, onOptionSelected)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
          val bannerHeight = maxHeight / 2
          Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(max = bannerHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                  if (state is RecipesUiState.Loading || state is RecipesUiState.Refreshing) {
                    val label = stringResource(R.string.recipes_loading)
                    CircularProgressIndicator(
                        Modifier.testTag(RecipesTestTags.LOADING).semantics {
                          contentDescription = label
                          liveRegion = LiveRegionMode.Polite
                        })
                  }
                  if (state == RecipesUiState.Idle)
                      RecipeStatus(R.string.recipes_idle, RecipesTestTags.IDLE)
                  if (state == RecipesUiState.EmptyInventory)
                      RecipeStatus(
                          R.string.recipes_empty_inventory, RecipesTestTags.EMPTY_INVENTORY)
                  if (success != null && state !is RecipesUiState.Success)
                      Text(stringResource(R.string.recipes_previous_content))
                  if (previews != null)
                      RecipeStatus(
                          if (previews.offline) R.string.recipes_offline_previews
                          else R.string.recipes_saved_previews,
                          RecipesTestTags.PREVIEWS)
                  val time = success?.retrievedAtMillis ?: previews?.snapshot?.retrievedAtMillis
                  time?.let {
                    Text(
                        stringResource(R.string.recipes_loaded_at, recipeDisplayTime(it)),
                        Modifier.testTag(RecipesTestTags.RETRIEVED_AT))
                  }
                  if (success?.recipes?.isEmpty() == true)
                      RecipeStatus(R.string.recipes_no_matches, RecipesTestTags.EMPTY)
                  if (previews != null) {
                    Text(stringResource(R.string.recipes_preview_limitations))
                    if (previews.snapshot.recipes.isEmpty())
                        RecipeStatus(R.string.recipes_empty_previews, RecipesTestTags.EMPTY)
                    if (!previews.offline && error == null) {
                      val seconds = recipeRetrySeconds(remainingMillis)
                      if (seconds > 0) Text(stringResource(R.string.recipes_wait, seconds))
                      TextButton(
                          onClick = onRetry,
                          enabled = remainingMillis == 0L,
                          modifier = Modifier.testTag(RecipesTestTags.RETRY)) {
                            Text(stringResource(R.string.recipes_refresh))
                          }
                    }
                  }
                  if (error != null) {
                    if (error.reason == RecipeFailureReason.OFFLINE && previews == null)
                        Text(stringResource(R.string.recipes_no_previews))
                    RecipeFailureContent(
                        error,
                        remainingMillis,
                        onRetry,
                        onSignIn,
                        onAccess,
                        RecipesTestTags.ERROR,
                        RecipesTestTags.RETRY)
                  }
                  TextButton(onBackToFridge, Modifier.testTag(RecipesTestTags.BACK_TO_FRIDGE)) {
                    Text(stringResource(R.string.recipes_back_fridge))
                  }
                }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().testTag(listTag),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                  if (success != null)
                      items(success.recipes, key = { it.id }) { recipe ->
                        RecipeCard(
                            recipe,
                            { onRecipeSelected(recipe.id) },
                            imageLoader = imageLoader,
                            isFavorite = recipe.id in favorites.ids,
                            onToggleFavorite = { onToggleFavorite(recipe.id, it) })
                      }
                  if (previews != null)
                      items(previews.snapshot.recipes, key = { it.id }) { recipe ->
                        val label = stringResource(R.string.recipe_detail_open, recipe.title)
                        val card =
                            Modifier.fillMaxWidth()
                                .testTag(RecipesTestTags.card(recipe.id))
                                .semantics { onClick(label, null) }
                        Card(onClick = { onRecipeSelected(recipe.id) }, modifier = card) {
                          RecipeImage(
                              recipe.title,
                              recipe.id,
                              recipe.imageUrl,
                              imageLoader,
                              allowRetry = false,
                              allowDiskCache = false,
                              allowNetwork = false)
                          val title =
                              Modifier.padding(Dimens.cardPadding)
                                  .testTag(RecipesTestTags.title(recipe.id))
                          Text(recipe.title, title, style = MaterialTheme.typography.titleMedium)
                        }
                      }
                }
          }
        }
      }
}

@Composable
private fun RecipeStatus(label: Int, tag: String) =
    Text(stringResource(label), Modifier.testTag(tag))

/** Stable status tags and ID-based tags for cards and their individual accessible elements. */
object RecipesTestTags {
  const val IDLE = "recipes_idle"
  /** Button that asks for new suggestions; disabled when the ViewModel would ignore the tap. */
  const val SUGGEST = "recipes_suggest"
  const val DEMO_NOTICE = "recipes_demo_notice"
  const val LOADING = "recipes_loading"
  const val EMPTY = "recipes_empty"
  const val ERROR = "recipes_error"
  const val RETRY = "recipes_retry"
  const val LIST = "recipes_list"
  /** Empty fridge feedback before a provider request. */
  const val EMPTY_INVENTORY = "recipes_empty_inventory"
  /** Time at which live or cached content was retrieved. */
  const val RETRIEVED_AT = "recipes_retrieved_at"
  /** Indicates the list contains metadata previews. */
  const val PREVIEWS = "recipes_previews"
  /** Return to the fridge action. */
  const val BACK_TO_FRIDGE = "recipes_back_fridge"
  /** List container when only status feedback is displayed. */
  const val STATUS_LIST = "recipe_status_list"
  /** Chip that shows or hides the Favorites view. */
  const val FAVORITES_CHIP = "recipes_favorites_chip"
  /** List of stored favourites in the Favorites view. */
  const val FAVORITES_LIST = "recipes_favorites_list"
  /** Message shown when no favourite is stored. */
  const val FAVORITES_EMPTY = "recipes_favorites_empty"
  /** Message shown when a star was refused because the favourites limit is reached. */
  const val FAVORITES_FULL = "recipes_favorites_full"

  /** Star toggle of the recipe [id], on its card or its favourite item. */
  fun favorite(id: String) = "recipe_favorite_$id"

  /** Favourite item of the recipe [id] in the Favorites view; opens its details. */
  fun favoriteItem(id: String) = "recipe_favorite_item_$id"

  fun card(id: String) = "recipe_card_$id"

  fun title(id: String) = "recipe_title_$id"

  fun matching(id: String) = "recipe_matching_$id"

  fun missing(id: String) = "recipe_missing_$id"

  fun missingNames(id: String) = "recipe_missing_names_$id"

  fun image(id: String) = "recipe_image_$id"

  fun placeholder(id: String) = "recipe_placeholder_$id"

  fun imageRetry(id: String) = "recipe_image_retry_$id"
}

/** Rounds an outstanding cooldown up so the countdown never displays zero too early. */
internal fun recipeRetrySeconds(millis: Long): Long =
    if (millis <= 0L) 0L else 1L + TimeUnit.MILLISECONDS.toSeconds(millis - 1L)
