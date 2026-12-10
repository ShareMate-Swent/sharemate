// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.ErrorResult
import coil.request.SuccessResult
import com.android.sharemate.R
import com.android.sharemate.model.recipes.AvailableIngredient
import com.android.sharemate.model.recipes.FirebaseRecipeRepository
import com.android.sharemate.model.recipes.IngredientExpiryStatus
import com.android.sharemate.model.recipes.IngredientWithExpiry
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.model.recipes.RecipePreview
import com.android.sharemate.model.recipes.RecipePreviewSnapshot
import com.android.sharemate.model.recipes.RecipeRequestResult
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipesPresentationTest {
  @get:Rule val compose = createComposeRule()
  private val requests = CopyOnWriteArrayList<PendingImage>()
  private val loader =
      ImageLoader.Builder(RuntimeEnvironment.getApplication())
          .memoryCache(null)
          .diskCache(null)
          .components {
            add(
                Interceptor { chain ->
                  val pending = PendingImage(chain.request.data.toString())
                  if (pending.url.endsWith("/saved.jpg")) {
                    assertTrue(!chain.request.diskCachePolicy.readEnabled)
                    assertTrue(!chain.request.networkCachePolicy.readEnabled)
                  }
                  requests += pending
                  if (pending.success.await())
                      SuccessResult(ColorDrawable(Color.RED), chain.request, DataSource.MEMORY)
                  else ErrorResult(null, chain.request, IOException("Controlled image failure"))
                })
          }
          .build()
  private val soup = RecipeCardData("soup", "Vegetable soup", null, 2, 1)
  private val state = mutableStateOf<RecipesUiState>(RecipesUiState.Loading)
  private var retries = 0
  private var recoveries = 0

  @After
  fun tearDown() {
    loader.shutdown()
  }

  private fun render() {
    compose.setContent {
      MaterialTheme {
        RecipesContent(
            state.value,
            { retries++ },
            imageLoader = loader,
            selectedOption = null,
            onOptionSelected = {},
            onRecipeSelected = {},
            onBackToFridge = { recoveries++ },
            onSignIn = { recoveries++ },
            onAccess = { recoveries++ },
            onSuggestRecipes = {},
            canSuggestRecipes = true,
        )
      }
    }
  }

  @Test
  fun cardShowsActualMissingNamesForOneAndManyAndRemovesThemForFullMatches() {
    state.value =
        RecipesUiState.Success(
            listOf(soup.copy(missingIngredientCount = 0, missingIngredients = emptyList())))
    render()
    compose
        .onNodeWithTag(RecipesTestTags.missing(soup.id), true)
        .assertTextEquals("Ready to cook with your available ingredients")
    compose.onNodeWithTag(RecipesTestTags.missingNames(soup.id), true).assertDoesNotExist()
    for (names in listOf(listOf("Salt"), listOf("Salt", "Onion", "Pepper"))) {
      compose.runOnIdle {
        state.value =
            RecipesUiState.Success(
                listOf(soup.copy(missingIngredientCount = names.size, missingIngredients = names)))
      }
      compose
          .onNodeWithTag(RecipesTestTags.missingNames(soup.id), true)
          .assertIsDisplayed()
          .assertTextEquals("Missing: " + names.joinToString(", "))
    }
    compose.runOnIdle {
      state.value = RecipesUiState.Success(listOf(soup.copy(missingIngredientCount = 0)))
    }
    compose.onNodeWithTag(RecipesTestTags.missingNames(soup.id), true).assertDoesNotExist()
  }

  @Test
  fun localizedSeparatorAndLongMissingNamesRemainCompleteAndWrapAtDoubleFontSize() {
    val names = (1..20).map { "Ingredient $it " + "seasonal vegetables ".repeat(5) }
    compose.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
        MaterialTheme {
          Column(Modifier.verticalScroll(rememberScrollState())) {
            RecipeCard(
                soup.copy(missingIngredientCount = names.size, missingIngredients = names),
                onClick = {},
                imageLoader = loader,
            )
          }
        }
      }
    }
    val app = RuntimeEnvironment.getApplication()
    val expected =
        app.getString(
            R.string.recipes_missing_names,
            names.joinToString(app.getString(R.string.recipes_missing_names_separator)),
        )
    val node = compose.onNodeWithTag(RecipesTestTags.missingNames(soup.id), true)
    node.assertTextEquals(expected).performScrollTo().assertIsDisplayed()
    val card =
        compose.onNodeWithTag(RecipesTestTags.card(soup.id)).fetchSemanticsNode().boundsInRoot
    val text = node.fetchSemanticsNode().boundsInRoot
    assertTrue(text.left >= card.left && text.right <= card.right)
  }

  @Test
  fun degradedRecipeCardKeepsCountAndHidesInvalidNames() {
    val wire =
        mapOf(
            "recipes" to
                listOf(
                    mapOf(
                        "id" to "12",
                        "title" to "Vegetable soup",
                        "matchingIngredientCount" to 2,
                        "missingIngredientCount" to 1,
                        "missingIngredients" to listOf(12),
                    )))
    val repo =
        FirebaseRecipeRepository(
            {
              listOf(
                  IngredientWithExpiry(
                      AvailableIngredient("milk", "milk", null),
                      IngredientExpiryStatus.NOT_EXPIRED_YET))
            },
            { _, _ -> wire },
            diagnostic = { _, _ -> },
        )
    val result = runBlocking { repo.suggestRecipes() } as RecipeRequestResult.Success
    val recipe = result.recipes.single()
    state.value =
        RecipesUiState.Success(
            listOf(
                RecipeCardData(
                    recipe.id,
                    recipe.title,
                    recipe.imageUrl,
                    recipe.matchingIngredientCount,
                    recipe.missingIngredientCount,
                    recipe.missingIngredients,
                )))
    render()
    compose
        .onNodeWithTag(RecipesTestTags.missing("12"), true)
        .assertTextEquals("1 missing ingredient")
    compose.onNodeWithTag(RecipesTestTags.missingNames("12"), true).assertDoesNotExist()
  }

  @Test
  fun countOnlyLegacyCardDoesNotInventIngredientNames() {
    state.value = RecipesUiState.Success(listOf(soup))
    render()
    compose
        .onNodeWithTag(RecipesTestTags.missing(soup.id), true)
        .assertTextEquals("1 missing ingredient")
    compose.onNodeWithTag(RecipesTestTags.missingNames(soup.id), true).assertDoesNotExist()
  }

  @Test
  fun loadingHasAnAccessibleIndeterminateProgressIndicator() {
    render()
    compose
        .onNodeWithTag(RecipesTestTags.LOADING)
        .assertIsDisplayed()
        .assertContentDescriptionEquals("Loading recipe suggestions")
        .assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo.Indeterminate,
            ))
    compose.onNodeWithTag(RecipesTestTags.LIST).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertDoesNotExist()
    assertTrue(requests.isEmpty())
  }

  @Test
  fun emptySuccessShowsMeaningfulMessageWithoutListOrRetry() {
    state.value = RecipesUiState.Success(emptyList())
    render()
    compose
        .onNodeWithTag(RecipesTestTags.EMPTY)
        .assertIsDisplayed()
        .assertTextEquals(
            "No matching recipes found. You can change the available ingredients in your fridge.")
    compose.onNodeWithTag(RecipesTestTags.LIST).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.LOADING).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertDoesNotExist()
  }

  @Test
  fun errorRemovesPreviousCardsAndRetryOnlyInvokesTheCallback() {
    state.value = RecipesUiState.Success(listOf(soup))
    render()
    compose.onNodeWithTag(RecipesTestTags.card(soup.id)).assertIsDisplayed()
    compose.runOnIdle { state.value = RecipesUiState.Error(RecipesErrorReason.SERVICE) }
    compose.onNodeWithTag(RecipesTestTags.card(soup.id)).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.LIST).assertDoesNotExist()
    compose
        .onNodeWithTag(RecipesTestTags.ERROR)
        .assertTextEquals("The recipe service is temporarily unavailable.")
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertHasClickAction().performClick()
    compose.runOnIdle {
      assertEquals(1, retries)
      assertEquals(RecipesUiState.Error(RecipesErrorReason.SERVICE), state.value)
      state.value = RecipesUiState.Loading
    }
    compose.onNodeWithTag(RecipesTestTags.LOADING).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.ERROR).assertDoesNotExist()
  }

  @Test
  fun callerOrderAndSingularPluralAndZeroCountsArePreserved() {
    val first = soup.copy(id = "z", title = "Zucchini soup")
    val second =
        soup.copy(
            id = "a",
            title = "Apple salad",
            matchingIngredientCount = 1,
            missingIngredientCount = 0,
        )
    state.value = RecipesUiState.Success(listOf(first, second))
    render()
    compose
        .onNodeWithTag(RecipesTestTags.matching("z"), true)
        .assertTextEquals("2 matching ingredients")
    compose
        .onNodeWithTag(RecipesTestTags.missing("z"), true)
        .assertTextEquals("1 missing ingredient")
    compose
        .onNodeWithTag(RecipesTestTags.matching("a"), true)
        .assertTextEquals("1 matching ingredient")
    compose
        .onNodeWithTag(RecipesTestTags.missing("a"), true)
        .assertTextEquals("Ready to cook with your available ingredients")
    val firstBounds =
        compose.onNodeWithTag(RecipesTestTags.card("z")).fetchSemanticsNode().boundsInRoot
    val secondBounds =
        compose.onNodeWithTag(RecipesTestTags.card("a")).fetchSemanticsNode().boundsInRoot
    assertTrue(firstBounds.top < secondBounds.top)
    compose.onNodeWithTag(RecipesTestTags.card("z")).assertHasClickAction()
  }

  @Test
  fun offlineErrorUsesItsOwnMessageAndPreservesCallerOwnedRetry() {
    state.value = RecipesUiState.Error(RecipesErrorReason.OFFLINE)
    render()
    compose
        .onNodeWithTag(RecipesTestTags.ERROR)
        .assertIsDisplayed()
        .assertTextEquals("You are offline. Check your connection and try again.")
    compose.onNodeWithTag(RecipesTestTags.RETRY).performClick()
    compose.runOnIdle {
      assertEquals(1, retries)
      assertEquals(RecipesUiState.Error(RecipesErrorReason.OFFLINE), state.value)
      state.value = RecipesUiState.Error(RecipesErrorReason.SERVICE)
    }
    compose
        .onNodeWithTag(RecipesTestTags.ERROR)
        .assertTextEquals("The recipe service is temporarily unavailable.")
    compose.onNodeWithTag(RecipesTestTags.LIST).assertDoesNotExist()
  }

  @Test
  fun negativeIngredientCountsAreRejectedWhileZeroIsAccepted() {
    assertThrows(IllegalArgumentException::class.java) { soup.copy(matchingIngredientCount = -1) }
    assertThrows(IllegalArgumentException::class.java) { soup.copy(missingIngredientCount = -1) }
    assertEquals(
        0,
        soup.copy(matchingIngredientCount = 0, missingIngredientCount = 0).missingIngredientCount,
    )
  }

  @Test
  fun failedImageCanBeRetriedAtTheSameUrlWithoutRetryingRecipes() {
    val recipe = soup.copy(imageUrl = "https://fixture.invalid/retry")
    compose.setContent {
      MaterialTheme { RecipeImage(recipe.title, recipe.id, recipe.imageUrl, loader) }
    }
    await { requests.size == 1 }
    compose.runOnIdle { requests[0].success.complete(false) }
    await {
      compose
          .onAllNodesWithTag(RecipesTestTags.imageRetry(recipe.id), true)
          .fetchSemanticsNodes()
          .size == 1
    }
    compose
        .onNodeWithTag(RecipesTestTags.imageRetry(recipe.id), true)
        .assertIsDisplayed()
        .assertContentDescriptionEquals("Retry image for Vegetable soup")
        .performClick()
    await { requests.size == 2 }
    compose.runOnIdle { requests[1].success.complete(true) }
    compose.onNodeWithTag(RecipesTestTags.image(recipe.id), true).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.imageRetry(recipe.id), true).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.placeholder(recipe.id), true).assertDoesNotExist()
    assertEquals(listOf(recipe.imageUrl, recipe.imageUrl), requests.map { it.url })
    assertEquals(0, retries)
  }

  @Test
  fun missingOrBlankImagesUseAccessibleFallbackWithoutRequests() {
    state.value = RecipesUiState.Success(listOf(soup))
    render()
    compose
        .onNodeWithTag(RecipesTestTags.placeholder(soup.id), true)
        .assertIsDisplayed()
        .assertContentDescriptionEquals("No image available for Vegetable soup")
    compose.runOnIdle { state.value = RecipesUiState.Success(listOf(soup.copy(imageUrl = " \t"))) }
    compose.onNodeWithTag(RecipesTestTags.placeholder(soup.id), true).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.image(soup.id), true).assertDoesNotExist()
    assertTrue(requests.isEmpty())
  }

  @Test
  fun failedImageShowsFallbackAndANewUrlCanRecover() {
    val withImage = soup.copy(imageUrl = "https://fixture.invalid/broken")
    state.value = RecipesUiState.Success(listOf(withImage))
    render()
    await { requests.size == 1 }
    compose.runOnIdle { requests[0].success.complete(false) }
    await {
      compose
          .onAllNodesWithTag(RecipesTestTags.placeholder(soup.id), true)
          .fetchSemanticsNodes()
          .size == 1
    }
    compose.onNodeWithTag(RecipesTestTags.placeholder(soup.id), true).assertIsDisplayed()
    compose.runOnIdle {
      state.value =
          RecipesUiState.Success(listOf(withImage.copy(imageUrl = "https://fixture.invalid/valid")))
    }
    await { requests.size == 2 }
    compose.runOnIdle { requests[1].success.complete(true) }
    compose
        .onNodeWithTag(RecipesTestTags.image(soup.id), true)
        .assertIsDisplayed()
        .assertContentDescriptionEquals("Photo of Vegetable soup")
    compose.onNodeWithTag(RecipesTestTags.placeholder(soup.id), true).assertDoesNotExist()
    assertEquals(
        listOf("https://fixture.invalid/broken", "https://fixture.invalid/valid"),
        requests.map { it.url },
    )
  }

  @Test
  fun stableIdsKeepImageFailureWithItsRecipeWhenANewCardIsInserted() {
    val first = soup.copy(imageUrl = "https://fixture.invalid/same")
    state.value = RecipesUiState.Success(listOf(first))
    render()
    await { requests.size == 1 }
    compose.runOnIdle { requests[0].success.complete(false) }
    await {
      compose
          .onAllNodesWithTag(RecipesTestTags.placeholder(first.id), true)
          .fetchSemanticsNodes()
          .size == 1
    }
    val inserted = first.copy(id = "new", title = "New recipe")
    compose.runOnIdle { state.value = RecipesUiState.Success(listOf(inserted, first)) }
    await { requests.size == 2 }
    compose.runOnIdle { requests[1].success.complete(true) }
    compose.onNodeWithTag(RecipesTestTags.placeholder(first.id), true).assertExists()
    compose.onNodeWithTag(RecipesTestTags.image(inserted.id), true).assertExists()
    compose.onNodeWithTag(RecipesTestTags.placeholder(inserted.id), true).assertDoesNotExist()
    assertEquals(2, requests.size)
  }

  @Test
  fun updatedCardsAndTransitionsDoNotKeepOldContent() {
    state.value = RecipesUiState.Success(listOf(soup))
    render()
    val updated =
        soup.copy(title = "Updated soup", matchingIngredientCount = 5, missingIngredientCount = 3)
    compose.runOnIdle { state.value = RecipesUiState.Success(listOf(updated)) }
    compose.onAllNodesWithTag(RecipesTestTags.card(soup.id)).assertCountEquals(1)
    compose.onNodeWithTag(RecipesTestTags.title(soup.id), true).assertTextEquals("Updated soup")
    compose.onNodeWithText(soup.title, useUnmergedTree = true).assertDoesNotExist()
    compose
        .onNodeWithTag(RecipesTestTags.matching(soup.id), true)
        .assertTextEquals("5 matching ingredients")
    compose
        .onNodeWithTag(RecipesTestTags.missing(soup.id), true)
        .assertTextEquals("3 missing ingredients")
    compose.runOnIdle { state.value = RecipesUiState.Success(emptyList()) }
    compose.onNodeWithTag(RecipesTestTags.card(soup.id)).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.EMPTY).assertIsDisplayed()
    compose.runOnIdle { state.value = RecipesUiState.Success(listOf(soup)) }
    compose.onNodeWithTag(RecipesTestTags.EMPTY).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.title(soup.id), true).assertTextEquals(soup.title)
  }

  @Test
  fun listCanScrollToRecipesBeyondTheFirstViewport() {
    state.value =
        RecipesUiState.Success((0..14).map { soup.copy(id = "$it", title = "Recipe $it") })
    render()
    compose.onNodeWithTag(RecipesTestTags.LIST).performScrollToIndex(14)
    compose
        .onNodeWithTag(RecipesTestTags.title("14"), true)
        .assertIsDisplayed()
        .assertTextEquals("Recipe 14")
  }

  @Test
  fun longTitleAndDoubleFontSizeKeepFullAccessibleTextAndReadableCounts() {
    val title =
        "A long recipe title with seasonal vegetables, lentils and delicious homemade dressing"
    compose.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
        MaterialTheme {
          Column(Modifier.verticalScroll(rememberScrollState())) {
            RecipeCard(soup.copy(title = title), onClick = {}, imageLoader = loader)
          }
        }
      }
    }
    val heading = compose.onNodeWithTag(RecipesTestTags.title(soup.id), true)
    heading
        .assertTextEquals(title)
        .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    compose
        .onNodeWithTag(RecipesTestTags.missing(soup.id), true)
        .performScrollTo()
        .assertIsDisplayed()
    val cardBounds =
        compose.onNodeWithTag(RecipesTestTags.card(soup.id)).fetchSemanticsNode().boundsInRoot
    val textBounds = heading.fetchSemanticsNode().boundsInRoot
    assertTrue(textBounds.left >= cardBounds.left && textBounds.right <= cardBounds.right)
    compose.onNodeWithTag(RecipesTestTags.card(soup.id)).assertHasClickAction()
  }

  private fun await(condition: () -> Boolean) {
    compose.waitUntil(5_000) {
      compose.waitForIdle()
      condition()
    }
  }

  private data class PendingImage(
      val url: String,
      val success: CompletableDeferred<Boolean> = CompletableDeferred(),
  )

  @Test
  fun retryCountdownRoundsUpOnlyWhenNeeded() {
    assertEquals(
        listOf(0L, 1L, 1L, 1L, 2L), listOf(0L, 1L, 999L, 1000L, 1001L).map(::recipeRetrySeconds))
  }

  @Test
  fun savedPreviewsStayHonestAndRefreshRequiresAnExplicitOnlineAction() {
    val snapshot =
        RecipePreviewSnapshot(
            listOf(RecipePreview("12", "Saved soup", "https://example.org/saved.jpg")), 123)
    state.value = RecipesUiState.Previews(snapshot, true)
    render()
    await { requests.any { it.url.endsWith("/saved.jpg") } }
    requests.first { it.url.endsWith("/saved.jpg") }.success.complete(false)
    compose.onNodeWithTag(RecipesTestTags.placeholder("12"), true).assertExists()
    compose.onNodeWithTag(RecipesTestTags.PREVIEWS).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.RETRIEVED_AT).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.matching("12")).assertDoesNotExist()
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertDoesNotExist()
    compose.runOnIdle { state.value = RecipesUiState.Previews(snapshot, false) }
    assertEquals(0, retries)
    compose.onNodeWithTag(RecipesTestTags.RETRY).performClick()
    assertEquals(1, retries)
    val offline = RecipeFailure(RecipeFailureReason.OFFLINE)
    compose.runOnIdle { state.value = RecipesUiState.Previews(snapshot, true, offline) }
    compose.onNodeWithTag(RecipesTestTags.RETRY).assertIsDisplayed()
    val empty = snapshot.copy(recipes = emptyList())
    compose.runOnIdle { state.value = RecipesUiState.Previews(empty, false) }
    compose.onNodeWithTag(RecipesTestTags.EMPTY).assertIsDisplayed()
    val loaded = RecipesUiState.Success(listOf(soup), 123)
    compose.runOnIdle { state.value = RecipesUiState.Refreshing(loaded) }
    compose.onNodeWithTag(RecipesTestTags.LOADING).assertIsDisplayed()
    compose.onNodeWithTag(RecipesTestTags.card(soup.id)).assertExists()
    compose.onNodeWithTag(RecipesTestTags.BACK_TO_FRIDGE).performClick()
    assertEquals(1, recoveries)
  }
}
