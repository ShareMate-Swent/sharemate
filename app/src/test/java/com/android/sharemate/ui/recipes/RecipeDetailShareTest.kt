// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.sharemate.model.recipes.RecipeDetailFailure
import com.android.sharemate.model.recipes.RecipeDetailResult
import com.android.sharemate.model.recipes.detailFixture
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipeDetailShareTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val state = mutableStateOf<RecipeDetailUiState>(RecipeDetailUiState.Loading)
  private val shares = mutableListOf<Pair<String, String>>()

  private val soupText =
      """
      Soup

      Ingredients
      • 2 cups Rice

      Preparation
      Sauce
      2. Mix
      1. Rest

      Original recipe: https://example.org/recipe
      """
          .trimIndent()

  private fun render(opens: Boolean = true) {
    compose.setContent {
      MaterialTheme {
        RecipeDetailContent(
            state.value,
            onBack = {},
            onRetry = {},
            onShare = { title, text ->
              shares += title to text
              opens
            })
      }
    }
  }

  @Test
  fun shareSendsTheLoadedRecipeAsText() {
    state.value = RecipeDetailUiState.Success(detailFixture())
    render()

    compose
        .onNodeWithTag(RecipeDetailTags.SHARE)
        .assertContentDescriptionEquals("Share recipe: Soup")
        .performClick()

    assertEquals(listOf("Soup" to soupText), shares)
    compose.onNodeWithTag(RecipeDetailTags.SHARE_ERROR).assertDoesNotExist()
  }

  @Test
  fun shareIsHiddenUntilTheRecipeIsLoaded() {
    render()
    compose.onNodeWithTag(RecipeDetailTags.SHARE).assertDoesNotExist()

    compose.runOnIdle { state.value = RecipeDetailUiState.NotLoaded }
    compose.onNodeWithTag(RecipeDetailTags.SHARE).assertDoesNotExist()

    compose.runOnIdle { state.value = RecipeDetailUiState.Error(RecipeDetailFailure.OFFLINE) }
    compose.onNodeWithTag(RecipeDetailTags.SHARE).assertDoesNotExist()

    compose.runOnIdle { state.value = RecipeDetailUiState.Success(detailFixture()) }
    compose.onNodeWithTag(RecipeDetailTags.SHARE).assertIsDisplayed()
  }

  @Test
  fun loadedRecipeCanStillBeSharedOffline() {
    val owner = ViewModelStore()
    val vm =
        RecipeDetailViewModel({ RecipeDetailResult.Success(detailFixture(it)) }).also {
          owner.put("detail", it)
        }
    vm.open("12")
    compose.waitUntil { vm.uiState.value is RecipeDetailUiState.Success }
    vm.connectivityChanged(false)
    compose.setContent {
      MaterialTheme {
        RecipeDetailContent(
            vm.uiState.collectAsStateWithLifecycle().value,
            onBack = {},
            onRetry = {},
            onShare = { title, text ->
              shares += title to text
              true
            })
      }
    }

    compose.onNodeWithTag(RecipeDetailTags.SHARE).performClick()

    assertEquals(listOf("Soup" to soupText), shares)
    owner.clear()
  }

  @Test
  fun failedShareExplainsWhyAndClearsForAnotherRecipe() {
    state.value = RecipeDetailUiState.Success(detailFixture())
    render(opens = false)

    compose.onNodeWithTag(RecipeDetailTags.SHARE).performClick()
    compose.onNodeWithTag(RecipeDetailTags.SHARE_ERROR).assertIsDisplayed()

    compose.runOnIdle { state.value = RecipeDetailUiState.Success(detailFixture(id = "13")) }
    compose.onNodeWithTag(RecipeDetailTags.SHARE_ERROR).assertDoesNotExist()
  }

  @Test
  fun defaultShareOpensTheSystemShareSheet() {
    compose.setContent {
      MaterialTheme {
        RecipeDetailContent(RecipeDetailUiState.Success(detailFixture()), onBack = {}, onRetry = {})
      }
    }

    compose.onNodeWithTag(RecipeDetailTags.SHARE).performClick()

    val chooser = shadowOf(compose.activity).nextStartedActivity
    assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
    assertEquals(soupText, send?.getStringExtra(Intent.EXTRA_TEXT))
    assertEquals("Soup", send?.getStringExtra(Intent.EXTRA_SUBJECT))
  }
}
