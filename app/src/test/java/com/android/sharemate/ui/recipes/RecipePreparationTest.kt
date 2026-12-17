// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.android.sharemate.model.recipes.RecipeDetailSection
import com.android.sharemate.model.recipes.RecipeDetailStep
import com.android.sharemate.model.recipes.detailFixture
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exercises the checklist through the loaded recipe, including its interaction with sharing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w360dp-h800dp")
class RecipePreparationTest {
  @get:Rule val compose = createComposeRule()
  private val recipe = mutableStateOf(detailFixture())
  private val shares = mutableListOf<String>()
  private val progress
    get() = compose.onNodeWithTag(RecipeDetailTags.PROGRESS)

  private val reset
    get() = compose.onNodeWithTag(RecipeDetailTags.RESET)

  private fun step(section: Int, index: Int) =
      compose.onNodeWithTag(RecipeDetailTags.step(section, index)).performScrollTo()

  private fun render(): StateRestorationTester {
    val restoration = StateRestorationTester(compose)
    restoration.setContent {
      MaterialTheme {
        RecipeDetailContent(
            RecipeDetailUiState.Success(recipe.value),
            onBack = {},
            onRetry = {},
            onShare = { _, text -> shares.add(text) },
            cooking = RecipeCookingUiState(canCook = true),
            onCooking =
                RecipeCookingCallbacks(
                    onStart = { error("Checklist opened the fridge sheet") },
                    onToggle = { _, _ -> error("Checklist selected food") },
                    onConfirm = { error("Checklist marked food as eaten") },
                    onDismiss = {}))
      }
    }
    return restoration
  }

  @Test
  fun repeatedStepsAreIndependentAcrossSectionsAndResetTogether() {
    val repeated = RecipeDetailStep(null, "Stir")
    recipe.value =
        detailFixture()
            .copy(
                sections =
                    listOf(
                        RecipeDetailSection("Sauce", listOf(repeated)),
                        RecipeDetailSection("Pasta", listOf(repeated))))
    render()
    reset.assertIsNotEnabled()
    step(1, 0).assertTextEquals("Stir").performClick()
    step(0, 0).assertIsOff()
    step(1, 0).assertIsOn()
    progress.assertTextEquals("1/2 steps completed")
    step(0, 0).performClick()
    progress.assertTextEquals("2/2 steps completed")
    step(1, 0).performClick()
    step(1, 0).assertIsOff()
    progress.assertTextEquals("1/2 steps completed")
    step(1, 0).performClick()
    reset.performScrollTo().assertIsEnabled().performClick()
    step(0, 0).assertIsOff()
    step(1, 0).assertIsOff()
    progress.assertTextEquals("0/2 steps completed")
    reset.assertIsNotEnabled()
  }

  @Test
  fun singleStepWithoutSectionNameUsesSingularProgress() {
    recipe.value =
        detailFixture()
            .copy(sections = listOf(RecipeDetailSection(null, listOf(RecipeDetailStep(1, "Mix")))))
    render()
    progress.assertTextEquals("0/1 step completed")
    step(0, 0).performClick()
    progress.assertTextEquals("1/1 step completed")
  }

  @Test
  fun restoringTheScreenKeepsOnlyTheCheckedStep() {
    val restoration = render()
    step(0, 1).performClick()
    restoration.emulateSavedInstanceStateRestore()
    step(0, 0).assertIsOff()
    step(0, 1).assertIsOn()
    progress.assertTextEquals("1/2 steps completed")
  }

  @Test
  fun changingTheRecipeOrReplacingItsStepsStartsFresh() {
    render()
    step(0, 0).performClick()
    compose.runOnIdle { recipe.value = detailFixture("13") }
    step(0, 0).assertIsOff().performClick()
    compose.runOnIdle {
      val section = recipe.value.sections.single()
      recipe.value =
          recipe.value.copy(sections = listOf(section.copy(steps = section.steps.reversed())))
    }
    step(0, 0).assertTextEquals("1. Rest").assertIsOff()
    progress.assertTextEquals("0/2 steps completed")
  }

  @Test
  fun plainInstructionsAndMissingInstructionsHaveNoChecklist() {
    recipe.value = detailFixture().copy(sections = emptyList(), instructionText = "Mix and rest")
    render()
    compose.onNodeWithTag(RecipeDetailTags.INSTRUCTIONS_TEXT).assertTextEquals("Mix and rest")
    progress.assertDoesNotExist()
    reset.assertDoesNotExist()
    compose.runOnIdle {
      recipe.value =
          recipe.value.copy(
              sections = listOf(RecipeDetailSection("Sauce", emptyList())), instructionText = null)
    }
    compose.onNodeWithTag(RecipeDetailTags.INSTRUCTIONS_TEXT).assertExists()
    progress.assertDoesNotExist()
    reset.assertDoesNotExist()
  }

  @Test
  fun completingEveryStepLeavesTheSharedRecipeAndFridgeAlone() {
    render()
    val share = compose.onNodeWithTag(RecipeDetailTags.SHARE)
    share.performClick()
    step(0, 0).performClick()
    step(0, 1).performClick()
    share.performScrollTo().performClick()
    assertEquals(2, shares.size)
    assertEquals(shares.first(), shares.last())
    progress.assertTextEquals("2/2 steps completed")
  }
}
