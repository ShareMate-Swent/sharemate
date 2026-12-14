// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.imageLoader
import com.android.sharemate.R
import com.android.sharemate.model.recipes.RecipeDetail
import com.android.sharemate.model.recipes.RecipeDetailIngredient
import com.android.sharemate.model.recipes.isRecipeDetailId
import com.android.sharemate.model.recipes.recipeHttpsUrl
import com.android.sharemate.ui.components.shareText
import com.android.sharemate.ui.navigation.AppRoutes
import com.android.sharemate.ui.theme.Dimens

/** Opens the details of the recipe [id] when the id is valid. */
internal fun recipeDetailRoute(id: String): AppRoutes.RecipeDetail? =
    if (isRecipeDetailId(id)) AppRoutes.RecipeDetail(id) else null

/** Separates detail state for each user and household without delimiter collisions. */
internal fun recipeDetailViewModelKey(userId: String, householdId: String): String =
    "recipe_detail_${userId.length}:$userId:$householdId"

/** Only validated HTTPS sources open externally; HTML never opens a WebView. */
internal fun openRecipeSource(context: Context, url: String): Boolean {
  val valid = recipeHttpsUrl(url) ?: return false
  return try {
    context.startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(valid))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
  } catch (_: ActivityNotFoundException) {
    false
  } catch (_: SecurityException) {
    false
  }
}

/** Observes detail state for this destination and returns via [onBack]. */
@Composable
fun RecipeDetailScreen(
    viewModel: RecipeDetailViewModel,
    onBack: () -> Unit,
    onSignIn: () -> Unit = onBack,
    onAccess: () -> Unit = onBack,
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val remaining by viewModel.retryRemainingMillis.collectAsStateWithLifecycle()
  val online by viewModel.online.collectAsStateWithLifecycle()
  val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
  val limitReached by viewModel.favoriteLimitReached.collectAsStateWithLifecycle()
  val cooking by viewModel.cookingState.collectAsStateWithLifecycle()
  val recipeId = (state as? RecipeDetailUiState.Success)?.recipe?.id
  RecipeDetailContent(
      state,
      onBack,
      viewModel::retry,
      remainingMillis = remaining,
      retryEnabled = online != false,
      onSignIn = onSignIn,
      onAccess = onAccess,
      favorite = RecipeDetailFavorite(recipeId in favoriteIds, limitReached),
      onToggleFavorite = viewModel::setFavorite,
      cooking = cooking,
      onCooking =
          RecipeCookingCallbacks(
              onStart = viewModel::startCooking,
              onToggle = viewModel::setCookedItem,
              onConfirm = viewModel::confirmCooked,
              onDismiss = viewModel::dismissCooking))
}

/**
 * Favourite state of the displayed detail.
 *
 * @property isFavorite Whether the recipe is a favourite: a filled star.
 * @property limitReached Whether a star was refused because the favourites limit is reached.
 */
internal data class RecipeDetailFavorite(
    val isFavorite: Boolean = false,
    val limitReached: Boolean = false,
)

/**
 * Scrollable text-only provider content; missing data never receives invented defaults.
 *
 * [favorite] drives the star shown next to a loaded recipe's title; [onToggleFavorite] receives the
 * state the user asked for. The star is hidden while [onToggleFavorite] is null or the recipe is
 * not loaded.
 *
 * A loaded recipe also shows a share button. [onShare] receives the recipe title and its shared
 * text and returns whether the share sheet opened; it defaults to the system share sheet.
 *
 * [cooking] drives the "I cooked this" button and sheet, which [onCooking] acts on; both are hidden
 * while [onCooking] is null. The open sheet is drawn over whatever the details show.
 */
@Composable
internal fun RecipeDetailContent(
    state: RecipeDetailUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSource: ((String) -> Boolean)? = null,
    imageLoader: ImageLoader = LocalContext.current.imageLoader,
    remainingMillis: Long = 0,
    retryEnabled: Boolean = true,
    onSignIn: () -> Unit = onBack,
    onAccess: () -> Unit = onBack,
    favorite: RecipeDetailFavorite = RecipeDetailFavorite(),
    onToggleFavorite: ((Boolean) -> Unit)? = null,
    onShare: ((title: String, text: String) -> Boolean)? = null,
    cooking: RecipeCookingUiState = RecipeCookingUiState(),
    onCooking: RecipeCookingCallbacks? = null,
) {
  if (onCooking != null) cooking.sheet?.let { CookedFoodSheet(it, onCooking) }
  Column(Modifier.fillMaxSize().padding(horizontal = Dimens.screenHorizontalPadding)) {
    TextButton(onClick = onBack, modifier = Modifier.testTag(RecipeDetailTags.BACK)) {
      Text(stringResource(R.string.recipe_detail_back))
    }
    when (state) {
      RecipeDetailUiState.Loading ->
          CircularProgressIndicator(
              Modifier.testTag(RecipeDetailTags.LOADING).semantics {
                liveRegion = LiveRegionMode.Polite
              })
      RecipeDetailUiState.NotLoaded -> {
        Text(stringResource(R.string.recipes_details_not_loaded))
        TextButton(
            onClick = onRetry,
            enabled = retryEnabled,
            modifier = Modifier.testTag(RecipeDetailTags.RETRY)) {
              Text(stringResource(R.string.recipes_load_details))
            }
      }
      is RecipeDetailUiState.Error ->
          RecipeFailureContent(
              state.failure,
              remainingMillis,
              onRetry,
              onSignIn,
              onAccess,
              RecipeDetailTags.ERROR,
              RecipeDetailTags.RETRY,
              detail = true,
              retryEnabled = retryEnabled)
      is RecipeDetailUiState.Success ->
          DetailBody(
              state.recipe,
              DetailActions(onSource, onToggleFavorite, onShare, onCooking?.onStart),
              imageLoader,
              Modifier.weight(1f),
              favorite,
              cooking)
    }
  }
}

/** User actions of a loaded recipe; a null action falls back to its default or is hidden. */
private data class DetailActions(
    val onSource: ((String) -> Boolean)?,
    val onToggleFavorite: ((Boolean) -> Unit)?,
    val onShare: ((title: String, text: String) -> Boolean)?,
    val onStartCooking: (() -> Unit)?,
)

@Composable
private fun DetailBody(
    recipe: RecipeDetail,
    actions: DetailActions,
    imageLoader: ImageLoader,
    modifier: Modifier,
    favorite: RecipeDetailFavorite,
    cooking: RecipeCookingUiState,
) {
  var shareFailed by remember(recipe) { mutableStateOf(false) }
  Column(
      modifier.verticalScroll(rememberScrollState()).testTag(RecipeDetailTags.CONTENT),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
              recipe.title,
              style = MaterialTheme.typography.headlineSmall,
              modifier =
                  Modifier.weight(1f).testTag(RecipeDetailTags.TITLE).semantics { heading() })
          RecipeShareButton(recipe, actions.onShare) { opened -> shareFailed = !opened }
          actions.onToggleFavorite?.let {
            RecipeFavoriteToggle(
                recipe.title, favorite.isFavorite, it, tag = RecipeDetailTags.FAVORITE)
          }
        }
        if (shareFailed)
            Text(
                stringResource(R.string.recipe_detail_share_failed),
                modifier = Modifier.testTag(RecipeDetailTags.SHARE_ERROR))
        if (favorite.limitReached) RecipeFavoritesFullMessage(RecipeDetailTags.FAVORITE_FULL)
        RecipeImage(recipe.title, recipe.id, recipe.imageUrl, imageLoader, allowDiskCache = false)
        if (recipe.partial) Text(stringResource(R.string.recipe_detail_partial))
        IngredientsSection(recipe.ingredients)
        actions.onStartCooking?.let { RecipeCookingAction(cooking, it) }
        PreparationSection(recipe)
        SourceAction(recipe, actions.onSource)
        Spacer(Modifier.height(Dimens.spacingM))
      }
}

/**
 * Shares [recipe] as plain text through [onShare], or the system share sheet when it is null, and
 * reports through [onResult] whether the share sheet opened.
 */
@Composable
private fun RecipeShareButton(
    recipe: RecipeDetail,
    onShare: ((title: String, text: String) -> Boolean)?,
    onResult: (Boolean) -> Unit,
) {
  val context = LocalContext.current
  val text = recipeShareText(recipe, rememberRecipeShareLabels(), rememberAmountFormat())
  IconButton(
      onClick = {
        onResult(onShare?.invoke(recipe.title, text) ?: shareText(context, text, recipe.title))
      },
      modifier =
          Modifier.sizeIn(minWidth = Dimens.minTouchTarget, minHeight = Dimens.minTouchTarget)
              .testTag(RecipeDetailTags.SHARE)) {
        Icon(
            Icons.Outlined.Share,
            contentDescription = stringResource(R.string.recipe_detail_share, recipe.title),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
      }
}

/** The localized words of a shared recipe, read from the string resources. */
@Composable
private fun rememberRecipeShareLabels(): RecipeShareLabels {
  val resources = LocalContext.current.resources
  val configuration = LocalConfiguration.current
  return remember(resources, configuration) {
    RecipeShareLabels(
        ingredients = resources.getString(R.string.recipe_detail_ingredients),
        preparation = resources.getString(R.string.recipe_detail_preparation),
        ingredient = { resources.getString(R.string.recipe_share_ingredient, it) },
        step = { number, text -> resources.getString(R.string.recipe_detail_step, number, text) },
        source = { resources.getString(R.string.recipe_share_source, it) })
  }
}

/** Amount format of the current locale, shared by the ingredient list and the shared text. */
@Composable
private fun rememberAmountFormat() =
    LocalConfiguration.current.locales[0].let { locale ->
      remember(locale) { recipeAmountFormat(locale) }
    }

@Composable
private fun IngredientsSection(ingredients: List<RecipeDetailIngredient>) {
  val formatter = rememberAmountFormat()
  Text(
      stringResource(R.string.recipe_detail_ingredients),
      style = MaterialTheme.typography.titleLarge,
      modifier = Modifier.semantics { heading() })
  if (ingredients.isEmpty()) Text(stringResource(R.string.recipe_detail_no_ingredients))
  ingredients.forEachIndexed { index, ingredient ->
    Text(
        recipeIngredientLine(ingredient, formatter),
        modifier = Modifier.testTag(RecipeDetailTags.ingredient(index)))
  }
}

@Composable
private fun PreparationSection(recipe: RecipeDetail) {
  Text(
      stringResource(R.string.recipe_detail_preparation),
      style = MaterialTheme.typography.titleLarge,
      modifier = Modifier.semantics { heading() })
  recipe.sections.forEachIndexed { sectionIndex, section ->
    section.name?.let {
      Text(
          it,
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.semantics { heading() })
    }
    section.steps.forEachIndexed { stepIndex, step ->
      Text(
          step.number?.let { stringResource(R.string.recipe_detail_step, it, step.text) }
              ?: step.text,
          modifier = Modifier.testTag(RecipeDetailTags.step(sectionIndex, stepIndex)))
    }
  }
  if (recipe.sections.all { it.steps.isEmpty() })
      Text(
          recipe.instructionText ?: stringResource(R.string.recipe_detail_no_instructions),
          modifier = Modifier.testTag(RecipeDetailTags.INSTRUCTIONS_TEXT))
}

@Composable
private fun SourceAction(recipe: RecipeDetail, onSource: ((String) -> Boolean)?) {
  val url = recipeHttpsUrl(recipe.sourceUrl) ?: return
  val context = LocalContext.current
  var sourceFailed by remember(recipe) { mutableStateOf(false) }
  TextButton(
      onClick = { sourceFailed = !(onSource?.invoke(url) ?: openRecipeSource(context, url)) },
      modifier = Modifier.testTag(RecipeDetailTags.SOURCE)) {
        Text(stringResource(R.string.recipe_detail_source))
      }
  if (sourceFailed)
      Text(
          stringResource(R.string.recipe_detail_no_browser),
          modifier = Modifier.testTag(RecipeDetailTags.SOURCE_ERROR))
}

/** Stable identifiers for detail content and user recovery actions. */
object RecipeDetailTags {
  /** Navigate to the preserved suggestions. */
  const val BACK = "recipe_detail_back"
  /** Detail request progress. */
  const val LOADING = "recipe_detail_loading"
  /** Typed detail error. */
  const val ERROR = "recipe_detail_error"
  /** Retry only the failed detail. */
  const val RETRY = "recipe_detail_retry"
  /** Wait time before an explicit retry. */
  const val RETRY_WAIT = "recipe_retry_wait"
  /** Recovery action for an expired or absent session. */
  const val RECOVER_AUTH = "recipe_recover_auth"
  /** Recovery action for lost household access. */
  const val RECOVER_ACCESS = "recipe_recover_access"
  /** Scrollable successful content. */
  const val CONTENT = "recipe_detail_content"
  /** Provider recipe title. */
  const val TITLE = "recipe_detail_title"
  /** Star that adds or removes the loaded recipe from the favourites. */
  const val FAVORITE = "recipe_detail_favorite"
  /** Message shown when a star was refused because the favourites limit is reached. */
  const val FAVORITE_FULL = "recipe_detail_favorite_full"
  /** Button that shares the loaded recipe as plain text. */
  const val SHARE = "recipe_detail_share"
  /** Message shown when no app could open the share sheet. */
  const val SHARE_ERROR = "recipe_detail_share_error"
  /** Fallback instructions or their absence. */
  const val INSTRUCTIONS_TEXT = "recipe_detail_instructions"
  /** Validated external source action. */
  const val SOURCE = "recipe_detail_source"
  /** Browser unavailable feedback. */
  const val SOURCE_ERROR = "recipe_detail_source_error"
  /** Ingredient in original provider order. */
  fun ingredient(index: Int) = "recipe_detail_ingredient_$index"
  /** Step in original section and array order. */
  fun step(section: Int, index: Int) = "recipe_detail_step_${section}_$index"
}
