// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.CachePolicy
import coil.request.SuccessResult
import com.android.sharemate.model.recipes.*
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipeDetailContentTest {
  @get:Rule val compose = createComposeRule()
  private val state = mutableStateOf<RecipeDetailUiState>(RecipeDetailUiState.Loading)
  private var retries = 0
  private var backs = 0
  private val sources = mutableListOf<String>()

  private fun render(fontScale: Float = 1f) {
    compose.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        MaterialTheme {
          RecipeDetailContent(
              state.value,
              { backs++ },
              { retries++ },
              {
                sources += it
                false
              })
        }
      }
    }
  }

  @Test
  fun successDisplaysQuantitiesOrderedStepsAndSourceFailureWithoutLosingContent() {
    state.value = RecipeDetailUiState.Success(detailFixture())
    render()
    compose.onNodeWithTag(RecipeDetailTags.TITLE).assertTextEquals("Soup")
    compose.onNodeWithTag(RecipesTestTags.placeholder("12"), true).assertExists()
    compose
        .onNodeWithTag(RecipeDetailTags.ingredient(0))
        .performScrollTo()
        .assertTextEquals("2 cups Rice")
    compose.onNodeWithTag(RecipeDetailTags.step(0, 0)).performScrollTo().assertTextEquals("2. Mix")
    compose.onNodeWithTag(RecipeDetailTags.step(0, 1)).performScrollTo().assertTextEquals("1. Rest")
    compose.onNodeWithTag(RecipeDetailTags.SOURCE).performScrollTo().performClick()
    compose.onNodeWithTag(RecipeDetailTags.SOURCE_ERROR).performScrollTo().assertIsDisplayed()
    assertEquals(listOf("https://example.org/recipe"), sources)
    compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
    assertEquals(1, backs)
  }

  @Test
  fun missingInstructionsSourceAndAmountsRemainHonestAndScrollableAtLargeFont() {
    val partial =
        detailFixture()
            .copy(
                ingredients = listOf(RecipeDetailIngredient("Rice", null, null, null)),
                sections = emptyList(),
                sourceUrl = "javascript:alert(1)",
                partial = true)
    state.value = RecipeDetailUiState.Success(partial)
    render(fontScale = 2f)
    compose.onNodeWithTag(RecipeDetailTags.ingredient(0)).performScrollTo().assertTextEquals("Rice")
    compose
        .onNodeWithTag(RecipeDetailTags.INSTRUCTIONS_TEXT)
        .performScrollTo()
        .assertTextEquals("Preparation instructions are unavailable for this recipe.")
    compose.onNodeWithTag(RecipeDetailTags.SOURCE).assertDoesNotExist()
    compose.runOnIdle {
      state.value =
          RecipeDetailUiState.Success(
              partial.copy(
                  sections = listOf(RecipeDetailSection("Sauce", emptyList())),
                  instructionText = "Mix and rest"))
    }
    compose.onNodeWithText("Sauce").performScrollTo().assertIsDisplayed()
    compose
        .onNodeWithTag(RecipeDetailTags.INSTRUCTIONS_TEXT)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals("Mix and rest")
    compose.onNodeWithTag(RecipeDetailTags.PROGRESS).assertDoesNotExist()
    compose.onNodeWithTag(RecipeDetailTags.RESET).assertDoesNotExist()
    compose.onAllNodes(isToggleable()).assertCountEquals(0)
  }

  @Test
  fun loadingAndTypedFailuresProvideOnlyAppropriateRetryActions() {
    render()
    compose.onNodeWithTag(RecipeDetailTags.LOADING).assertExists()
    for (reason in RecipeDetailFailure.entries) {
      compose.runOnIdle { state.value = RecipeDetailUiState.Error(reason) }
      compose.onNodeWithTag(RecipeDetailTags.ERROR).assertIsDisplayed()
      if (reason.retryable) compose.onNodeWithTag(RecipeDetailTags.RETRY).performClick()
      else compose.onNodeWithTag(RecipeDetailTags.RETRY).assertDoesNotExist()
    }
    assertEquals(RecipeDetailFailure.entries.count { it.retryable }, retries)
  }

  @Test
  fun offlineRetryIsDisabledUntilConnectivityIsUnknown() {
    var requests = 0
    val vm =
        RecipeDetailViewModel(
            repository = {
              requests++
              RecipeDetailResult.Failure(RecipeDetailFailure.OFFLINE)
            })
    compose.setContent { MaterialTheme { RecipeDetailScreen(vm, onBack = {}) } }
    compose.runOnIdle {
      vm.connectivityChanged(false)
      vm.open("12")
    }
    compose.onNodeWithTag(RecipeDetailTags.ERROR).assertIsDisplayed()
    compose.onNodeWithTag(RecipeDetailTags.RETRY).assertIsNotEnabled()
    compose.runOnIdle {
      vm.retry()
      vm.connectivityChanged(null)
    }
    val retry = compose.onNodeWithTag(RecipeDetailTags.RETRY).assertIsEnabled()
    compose.runOnIdle { assertEquals(0, requests) }
    retry.performClick()
    compose.runOnIdle { assertEquals(1, requests) }
  }

  @Test
  fun sourceValidationRejectsUnsupportedSchemesAndMissingBrowserSafely() {
    val context = mock(Context::class.java)
    for (url in
        listOf("file:///a", "intent://a", "javascript:alert(1)", "http://example.org")) assertFalse(
        openRecipeSource(context, url))
    verifyNoInteractions(context)
    doThrow(ActivityNotFoundException()).`when`(context).startActivity(any())
    assertFalse(openRecipeSource(context, "https://example.org"))
    doThrow(SecurityException()).`when`(context).startActivity(any())
    assertFalse(openRecipeSource(context, "https://example.org"))
    val app = RuntimeEnvironment.getApplication()
    assertTrue(openRecipeSource(app, "https://example.org/recipe"))
  }

  @Test
  fun wholeCardHasOneLabelledActionAndNoNestedImageRetry() {
    var clicks = 0
    compose.setContent {
      MaterialTheme { RecipeCard(RecipeCardData("12", "Soup", null, 1, 0), onClick = { clicks++ }) }
    }
    compose.onNodeWithTag(RecipesTestTags.card("12")).assertHasClickAction().performClick()
    assertEquals(
        "Open recipe: Soup",
        compose
            .onNodeWithTag(RecipesTestTags.card("12"))
            .fetchSemanticsNode()
            .config[SemanticsActions.OnClick]
            .label)
    compose.onAllNodes(hasClickAction()).assertCountEquals(1)
    assertEquals(1, clicks)
    compose.onNodeWithTag(RecipesTestTags.imageRetry("12"), true).assertDoesNotExist()
  }

  @Test
  fun multipleInstructionSectionsKeepTheirOwnOrderAtLargeFont() {
    val recipe =
        detailFixture()
            .copy(
                sections =
                    listOf(
                        RecipeDetailSection(
                            "First section",
                            listOf(RecipeDetailStep(5, "A long preparation step ".repeat(20)))),
                        RecipeDetailSection(
                            "Second section", listOf(RecipeDetailStep(1, "Serve")))))
    state.value = RecipeDetailUiState.Success(recipe)
    render(fontScale = 2f)
    compose.onNodeWithText("First section").performScrollTo().assertIsDisplayed()
    compose
        .onNodeWithTag(RecipeDetailTags.step(0, 0))
        .performScrollTo()
        .assertTextContains("5. A long preparation step", substring = true)
    compose.onNodeWithText("Second section").performScrollTo().assertIsDisplayed()
    compose
        .onNodeWithTag(RecipeDetailTags.step(1, 0))
        .performScrollTo()
        .assertTextEquals("1. Serve")
  }

  @Test
  fun tinyProviderQuantityIsNotRoundedToAnInventedZero() {
    state.value =
        RecipeDetailUiState.Success(
            detailFixture()
                .copy(ingredients = listOf(RecipeDetailIngredient("Salt", 0.0001, "g", null))))
    render()
    compose
        .onNodeWithTag(RecipeDetailTags.ingredient(0))
        .performScrollTo()
        .assertTextEquals("0.0001 g Salt")
  }

  @Test
  fun detailImageNeverReadsOrWritesThePersistentDiskCache() {
    val policies = CopyOnWriteArrayList<CachePolicy>()
    val loader =
        ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .diskCache(null)
            .components {
              add(
                  Interceptor { chain ->
                    policies += chain.request.diskCachePolicy
                    SuccessResult(ColorDrawable(Color.RED), chain.request, DataSource.MEMORY)
                  })
            }
            .build()
    try {
      val recipe = detailFixture().copy(imageUrl = "https://fixture.invalid/detail-image")
      compose.setContent {
        MaterialTheme {
          RecipeDetailContent(RecipeDetailUiState.Success(recipe), {}, {}, imageLoader = loader)
        }
      }
      compose.waitUntil(5000) { policies.isNotEmpty() }
      assertEquals(listOf(CachePolicy.DISABLED), policies.toList())
      compose.onNodeWithTag(RecipesTestTags.image("12"), true).assertExists()
    } finally {
      loader.shutdown()
    }
  }

  @Test
  fun recoveryActionsRespectEveryReasonAndKnownResetWithoutProviderMessages() {
    render()
    for (reason in RecipeFailureReason.entries) {
      val failure = RecipeFailure(reason, 1000, 123456)
      compose.runOnIdle { state.value = RecipeDetailUiState.Error(failure) }
      compose.onNodeWithTag(RecipeDetailTags.ERROR).assertIsDisplayed()
      val action =
          when (reason) {
            RecipeFailureReason.AUTHENTICATION -> RecipeDetailTags.RECOVER_AUTH
            RecipeFailureReason.ACCESS -> RecipeDetailTags.RECOVER_ACCESS
            else -> RecipeDetailTags.RETRY
          }
      if (reason == RecipeFailureReason.AUTHENTICATION ||
          reason == RecipeFailureReason.ACCESS ||
          failure.offersRetry) {
        val before = backs + retries
        compose.onNodeWithTag(action).performClick()
        assertEquals(before + 1, backs + retries)
      } else compose.onNodeWithTag(action).assertDoesNotExist()
    }
    compose.runOnIdle { state.value = RecipeDetailUiState.NotLoaded }
    compose.onNodeWithTag(RecipeDetailTags.RETRY).performClick()
    assertTrue(retries > 0)
  }
}
