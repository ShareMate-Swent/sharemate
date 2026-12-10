// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.sharemate.R
import com.android.sharemate.ui.theme.Dimens

/**
 * Rendering and explicit requests only: composing or revisiting this screen never starts a request;
 * only the Suggest Recipes and retry buttons do.
 *
 * @param onRecipeSelected Receives the stable provider ID of the activated card.
 */
@Composable
fun RecipesScreen(
    viewModel: RecipesViewModel,
    onRecipeSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    isDemo: Boolean = false,
    onBackToFridge: () -> Unit,
    onSignIn: () -> Unit,
    onAccess: () -> Unit,
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val selectedOption by viewModel.selectedOption.collectAsStateWithLifecycle()
  val remaining by viewModel.retryRemainingMillis.collectAsStateWithLifecycle()
  val canSuggest by viewModel.canRequestRecipes.collectAsStateWithLifecycle()
  var disclosureVisible by remember(viewModel) { mutableStateOf(false) }
  var groqDisclosureAccepted by remember(viewModel) { mutableStateOf(false) }
  Column(modifier.fillMaxSize()) {
    if (isDemo) {
      Text(
          stringResource(R.string.recipes_demo_notice),
          style = MaterialTheme.typography.bodySmall,
          modifier =
              Modifier.padding(
                      horizontal = Dimens.screenHorizontalPadding, vertical = Dimens.spacingXs)
                  .testTag(RecipesTestTags.DEMO_NOTICE))
    } else {
      TextButton(
          onClick = { disclosureVisible = true },
          modifier = Modifier.padding(horizontal = Dimens.screenHorizontalPadding)) {
            Text(stringResource(R.string.recipes_groq_privacy_title))
          }
    }
    if (disclosureVisible) {
      AlertDialog(
          onDismissRequest = { disclosureVisible = false },
          title = { Text(stringResource(R.string.recipes_groq_privacy_title)) },
          text = { Text(stringResource(R.string.recipes_groq_privacy_body)) },
          confirmButton = {
            TextButton(
                onClick = {
                  groqDisclosureAccepted = true
                  disclosureVisible = false
                }) {
                  Text(stringResource(R.string.recipes_groq_allow))
                }
          },
          dismissButton = {
            TextButton(
                onClick = {
                  groqDisclosureAccepted = false
                  disclosureVisible = false
                }) {
                  Text(stringResource(R.string.recipes_groq_decline))
                }
          },
      )
    }
    Box(Modifier.weight(1f)) {
      RecipesContent(
          state = state,
          selectedOption = selectedOption,
          onOptionSelected = viewModel::selectOption,
          onRetry = { viewModel.retry(!isDemo && groqDisclosureAccepted) },
          onSuggestRecipes = { viewModel.requestRecipes(!isDemo && groqDisclosureAccepted) },
          canSuggestRecipes = canSuggest,
          onRecipeSelected = onRecipeSelected,
          remainingMillis = remaining,
          onBackToFridge = onBackToFridge,
          onSignIn = onSignIn,
          onAccess = onAccess)
    }
  }
}
