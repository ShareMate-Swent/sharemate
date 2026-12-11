// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import com.android.sharemate.R
import com.android.sharemate.model.recipes.FavoriteRecipe
import com.android.sharemate.model.recipes.MAX_RECIPE_FAVORITES
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.theme.Dimens

/**
 * Recipes title, the Favorites chip and, when a star was refused, the limit message. Shown in every
 * suggestion state and in the Favorites view; the chip never requests recipes.
 */
@Composable
internal fun RecipesHeader(favorites: RecipeFavoritesUiState, onShowFavorites: (Boolean) -> Unit) {
  Text(
      stringResource(R.string.recipes_title),
      style = MaterialTheme.typography.headlineMedium,
      modifier = Modifier.testTag(NavigationTestTags.PAGE_CONTENT).semantics { heading() })
  FilterChip(
      selected = favorites.showing,
      onClick = { onShowFavorites(!favorites.showing) },
      label = { Text(stringResource(R.string.recipes_favorites_chip)) },
      modifier = Modifier.testTag(RecipesTestTags.FAVORITES_CHIP))
  if (favorites.limitReached) RecipeFavoritesFullMessage(RecipesTestTags.FAVORITES_FULL)
}

/** Explains that a star was refused because [MAX_RECIPE_FAVORITES] favourites are stored. */
@Composable
internal fun RecipeFavoritesFullMessage(tag: String) {
  Text(
      pluralStringResource(
          R.plurals.recipes_favorites_full, MAX_RECIPE_FAVORITES, MAX_RECIPE_FAVORITES),
      color = MaterialTheme.colorScheme.error,
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite })
}

/**
 * The Favorites view: header, then the stored favourites newest first or an empty message. Works
 * without the network; opening a favourite goes through [onRecipeSelected].
 *
 * @param onToggleFavorite Receives the ID of the favourite whose star was tapped and the state the
 *   user asked for: false removes it.
 */
@Composable
internal fun RecipeFavoritesContent(
    favorites: RecipeFavoritesUiState,
    onShowFavorites: (Boolean) -> Unit,
    onRecipeSelected: (String) -> Unit,
    onToggleFavorite: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
  Column(
      modifier
          .fillMaxSize()
          .padding(
              horizontal = Dimens.screenHorizontalPadding, vertical = Dimens.screenVerticalPadding),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        RecipesHeader(favorites, onShowFavorites)
        if (favorites.items.isEmpty()) {
          Text(
              stringResource(R.string.recipes_favorites_empty),
              Modifier.testTag(RecipesTestTags.FAVORITES_EMPTY))
        } else {
          Text(stringResource(R.string.recipes_favorites_offline_note))
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().testTag(RecipesTestTags.FAVORITES_LIST),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
              items(favorites.items, key = { it.id }) { recipe ->
                RecipeFavoriteItem(recipe, { onRecipeSelected(recipe.id) }) {
                  onToggleFavorite(recipe.id, it)
                }
              }
            }
      }
}

@Composable
private fun RecipeFavoriteItem(
    recipe: FavoriteRecipe,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
  val openLabel = stringResource(R.string.recipe_detail_open, recipe.title)
  Card(
      onClick = onOpen,
      modifier =
          Modifier.fillMaxWidth().testTag(RecipesTestTags.favoriteItem(recipe.id)).semantics {
            onClick(label = openLabel, action = null)
          },
      shape = MaterialTheme.shapes.medium,
      elevation = CardDefaults.cardElevation(defaultElevation = Dimens.cardElevation)) {
        Row(Modifier.padding(Dimens.cardPadding), verticalAlignment = Alignment.CenterVertically) {
          Column(
              Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                Text(
                    recipe.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() })
                if (recipe.ingredients.isNotEmpty()) {
                  val separator = stringResource(R.string.recipes_missing_names_separator)
                  Text(
                      stringResource(
                          R.string.recipes_favorites_ingredients,
                          recipe.ingredients.joinToString(separator)),
                      style = MaterialTheme.typography.bodyMedium)
                }
              }
          RecipeFavoriteToggle(
              recipe.title,
              checked = true,
              onToggle = onToggle,
              tag = RecipesTestTags.favorite(recipe.id))
        }
      }
}

/**
 * Star that adds or removes a favourite. It is its own focus and touch target, separate from the
 * card's open action, and its description names the recipe.
 *
 * @param checked Whether the recipe is a favourite: a filled star.
 * @param onToggle Receives the state the user asked for: true to star, false to unstar.
 */
@Composable
internal fun RecipeFavoriteToggle(
    title: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    tag: String,
) {
  IconToggleButton(
      checked = checked,
      onCheckedChange = onToggle,
      modifier =
          Modifier.sizeIn(minWidth = Dimens.minTouchTarget, minHeight = Dimens.minTouchTarget)
              .testTag(tag)) {
        Icon(
            if (checked) Icons.Filled.Star else Icons.Outlined.StarBorder,
            contentDescription = stringResource(R.string.recipe_favorite_toggle, title),
            tint =
                if (checked) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant)
      }
}
