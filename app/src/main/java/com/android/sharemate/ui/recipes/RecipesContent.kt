// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import coil.ImageLoader
import coil.imageLoader
import com.android.sharemate.R
import com.android.sharemate.model.recipes.*
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.theme.Dimens

/**
 * Stateless presentation: the caller owns request state and retry; no data source is created here.
 *
 * @param onRecipeSelected Receives the stable provider ID of the activated card.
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
    onBackToFridge: () -> Unit = {},
    onSignIn: () -> Unit = onBackToFridge,
    onAccess: () -> Unit = onBackToFridge,
) {
  val listState = rememberLazyListState()
  val success =
      when (state) {
        is RecipesUiState.Success -> state
        is RecipesUiState.Refreshing -> state.previous
        is RecipesUiState.Error -> state.previous
        else -> null
      }
  val error =
      when (state) {
        is RecipesUiState.Error -> state.failure
        is RecipesUiState.Previews -> state.failure
        else -> null
      }
  BoxWithConstraints(modifier.fillMaxSize()) {
    val bannerHeight = maxHeight / 2
    Column(
        Modifier.fillMaxSize()
            .padding(
                horizontal = Dimens.screenHorizontalPadding,
                vertical = Dimens.screenVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
          Text(
              stringResource(R.string.recipes_title),
              style = MaterialTheme.typography.headlineMedium,
              modifier = Modifier.testTag(NavigationTestTags.PAGE_CONTENT).semantics { heading() })
          if (success != null) RecipeOptionsBar(selectedOption, onOptionSelected)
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
                    Text(
                        stringResource(R.string.recipes_idle),
                        Modifier.testTag(RecipesTestTags.IDLE))
                if (state == RecipesUiState.EmptyInventory)
                    Text(
                        stringResource(R.string.recipes_empty_inventory),
                        Modifier.testTag("recipes_empty_inventory"))
                if (success != null) {
                  if (state !is RecipesUiState.Success)
                      Text(stringResource(R.string.recipes_previous_content))
                  success.retrievedAtMillis?.let {
                    Text(
                        stringResource(R.string.recipes_loaded_at, recipeDisplayTime(it)),
                        Modifier.testTag("recipes_retrieved_at"))
                  }
                  if (success.recipes.isEmpty())
                      Text(
                          stringResource(R.string.recipes_no_matches),
                          Modifier.testTag(RecipesTestTags.EMPTY))
                }
                if (state is RecipesUiState.Previews) {
                  Text(
                      stringResource(
                          if (state.offline) R.string.recipes_offline_previews
                          else R.string.recipes_saved_previews),
                      Modifier.testTag("recipes_previews"))
                  Text(
                      stringResource(
                          R.string.recipes_loaded_at,
                          recipeDisplayTime(state.snapshot.retrievedAtMillis)),
                      Modifier.testTag("recipes_retrieved_at"))
                  Text(stringResource(R.string.recipes_preview_limitations))
                  if (state.snapshot.recipes.isEmpty())
                      Text(
                          stringResource(R.string.recipes_empty_previews),
                          Modifier.testTag(RecipesTestTags.EMPTY))
                  if (!state.offline && error == null) {
                    if (remainingMillis > 0)
                        Text(stringResource(R.string.recipes_wait, (remainingMillis + 999) / 1000))
                    TextButton(
                        onClick = onRetry,
                        enabled = remainingMillis == 0L,
                        modifier = Modifier.testTag(RecipesTestTags.RETRY)) {
                          Text(stringResource(R.string.recipes_refresh))
                        }
                  }
                }
                if (error != null) {
                  if (error.reason == RecipeFailureReason.OFFLINE &&
                      state !is RecipesUiState.Previews)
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
                TextButton(
                    onClick = onBackToFridge, modifier = Modifier.testTag("recipes_back_fridge")) {
                      Text(stringResource(R.string.recipes_back_fridge))
                    }
              }
          LazyColumn(
              state = listState,
              modifier =
                  Modifier.weight(1f)
                      .fillMaxWidth()
                      .testTag(
                          if (success?.recipes?.isNotEmpty() == true ||
                              state is RecipesUiState.Previews)
                              RecipesTestTags.LIST
                          else "recipe_status_list"),
              verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                if (success != null)
                    items(success.recipes, key = { it.id }) { recipe ->
                      RecipeCard(recipe, { onRecipeSelected(recipe.id) }, imageLoader = imageLoader)
                    }
                if (state is RecipesUiState.Previews)
                    items(state.snapshot.recipes, key = { it.id }) { recipe ->
                      val label = stringResource(R.string.recipe_detail_open, recipe.title)
                      Card(
                          onClick = { onRecipeSelected(recipe.id) },
                          modifier =
                              Modifier.fillMaxWidth()
                                  .testTag(RecipesTestTags.card(recipe.id))
                                  .semantics { onClick(label, null) }) {
                            RecipeImage(
                                recipe.title,
                                recipe.id,
                                null,
                                imageLoader,
                                allowRetry = false,
                                allowDiskCache = false)
                            Text(
                                recipe.title,
                                Modifier.padding(Dimens.cardPadding)
                                    .testTag(RecipesTestTags.title(recipe.id)),
                                style = MaterialTheme.typography.titleMedium)
                          }
                    }
              }
        }
  }
}

/** Stable status tags and ID-based tags for cards and their individual accessible elements. */
object RecipesTestTags {
  const val IDLE = "recipes_idle"
  const val DEMO_NOTICE = "recipes_demo_notice"
  const val LOADING = "recipes_loading"
  const val EMPTY = "recipes_empty"
  const val ERROR = "recipes_error"
  const val RETRY = "recipes_retry"
  const val LIST = "recipes_list"

  fun card(id: String) = "recipe_card_$id"

  fun title(id: String) = "recipe_title_$id"

  fun matching(id: String) = "recipe_matching_$id"

  fun missing(id: String) = "recipe_missing_$id"

  fun missingNames(id: String) = "recipe_missing_names_$id"

  fun image(id: String) = "recipe_image_$id"

  fun placeholder(id: String) = "recipe_placeholder_$id"

  fun imageRetry(id: String) = "recipe_image_retry_$id"
}
