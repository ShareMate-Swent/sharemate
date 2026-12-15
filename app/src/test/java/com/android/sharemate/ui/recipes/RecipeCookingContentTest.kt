// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.android.sharemate.R
import com.android.sharemate.model.recipes.CookingItem
import com.android.sharemate.model.recipes.detailFixture
import com.android.sharemate.ui.theme.ShareMateTheme
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The "I cooked this" button, its messages and its sheet in the recipe details.
 *
 * The sheet has its own window, which Robolectric does not send touches to, so taps in it run the
 * click action of the node; `RecipeCookingSheetTest` taps it on a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w360dp-h800dp")
class RecipeCookingContentTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val eggs = CookingItem("eggs", "Eggs", "eggs", Date(1_765_670_400_000)) // 2025-12-14
  private val milk = CookingItem("milk", "Milk", "milk", null)
  private val details =
      mutableStateOf<RecipeDetailUiState>(RecipeDetailUiState.Success(detailFixture()))
  private val cooking = mutableStateOf(RecipeCookingUiState(canCook = true))
  private val calls = mutableListOf<String>()
  private val callbacks =
      RecipeCookingCallbacks(
          onStart = { calls += "start" },
          onToggle = { id, checked -> calls += "toggle $id $checked" },
          onConfirm = { calls += "confirm" },
          onDismiss = { calls += "dismiss" })

  private fun render(onCooking: RecipeCookingCallbacks? = callbacks) =
      compose.setContent {
        ShareMateTheme {
          RecipeDetailContent(details.value, {}, {}, cooking = cooking.value, onCooking = onCooking)
        }
      }

  private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

  private fun sheet(vararg selected: String, items: List<CookingItem> = listOf(eggs, milk)) {
    cooking.value = RecipeCookingUiState(sheet = RecipeCookingSheet(items, selected.toSet()))
  }

  private fun click(tag: String) =
      compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)

  @Test
  fun theButtonOpensTheSheetAndNoMessageShowsBeforeAConfirmation() {
    render()
    compose.onNodeWithTag(RecipeCookingTags.START).performScrollTo().performClick()
    assertEquals(listOf("start"), calls)
    compose.onNodeWithTag(RecipeCookingTags.DONE).assertDoesNotExist()
    compose.onNodeWithTag(RecipeCookingTags.NOT_EATEN).assertDoesNotExist()
  }

  @Test
  fun noButtonWithoutFridgeFoodNorBeforeTheDetailsLoad() {
    cooking.value = RecipeCookingUiState(canCook = false)
    render()
    compose.onNodeWithTag(RecipeCookingTags.START).assertDoesNotExist()
    details.value = RecipeDetailUiState.Loading
    cooking.value = RecipeCookingUiState(canCook = true)
    compose.onNodeWithTag(RecipeCookingTags.START).assertDoesNotExist()
  }

  @Test
  fun noButtonNorSheetWithoutCallbacks() {
    cooking.value = RecipeCookingUiState(canCook = true, sheet = RecipeCookingSheet(listOf(eggs)))
    render(onCooking = null)
    compose.onNodeWithTag(RecipeCookingTags.START).assertDoesNotExist()
    compose.onNodeWithTag(RecipeCookingTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun confirmationMessagesCountAndNameTheItemsByRecipe() {
    val notEaten = mapOf("Pancakes" to listOf("Eggs", "Milk"), "Soup" to listOf("Rice"))
    cooking.value = RecipeCookingUiState(eatenCount = 2, notEaten = notEaten)
    render()
    compose
        .onNodeWithTag(RecipeCookingTags.DONE)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(
            compose.activity.resources.getQuantityString(R.plurals.recipe_cooked_done, 2, 2))
    compose.onNodeWithTag(RecipeCookingTags.NOT_EATEN).performScrollTo()
    compose
        .onNodeWithText(text(R.string.recipe_cooked_not_eaten, "Pancakes", "Eggs, Milk"))
        .assertExists()
    compose.onNodeWithText(text(R.string.recipe_cooked_not_eaten, "Soup", "Rice")).assertExists()
  }

  @Test
  fun theSheetListsTheFoodWithItsSelectionAndExpiry() {
    sheet("eggs")
    render()
    compose.onNodeWithTag(RecipeCookingTags.SHEET).assertIsDisplayed()
    compose.onNodeWithText(text(R.string.recipe_cooked_title)).assertIsDisplayed()
    compose.onNodeWithTag(RecipeCookingTags.item("eggs")).assertIsOn()
    compose.onNodeWithTag(RecipeCookingTags.item("milk")).assertIsOff()
    compose.onNodeWithText(text(R.string.recipe_cooked_expires, "2025-12-14")).assertExists()
    compose.onNodeWithTag(RecipeCookingTags.NONE_LEFT).assertDoesNotExist()
    compose.onNodeWithTag(RecipeCookingTags.CONFIRM).assertIsEnabled()
  }

  @Test
  fun eachSheetActionIsReported() {
    sheet("eggs")
    render()
    click(RecipeCookingTags.item("eggs"))
    click(RecipeCookingTags.item("milk"))
    click(RecipeCookingTags.CONFIRM)
    click(RecipeCookingTags.CANCEL)
    assertEquals(listOf("toggle eggs false", "toggle milk true", "confirm", "dismiss"), calls)
  }

  @Test
  fun nothingSelectedDisablesConfirmation() {
    sheet()
    render()
    compose.onNodeWithTag(RecipeCookingTags.CONFIRM).assertIsNotEnabled()
  }

  @Test
  fun anEmptySheetSaysTheFoodIsGone() {
    sheet(items = emptyList())
    render()
    compose.onNodeWithTag(RecipeCookingTags.NONE_LEFT).assertIsDisplayed()
    compose.onNodeWithTag(RecipeCookingTags.CONFIRM).assertIsNotEnabled()
  }

  @Test
  fun theOpenSheetStaysOverAnError() {
    details.value = RecipeDetailUiState.NotLoaded
    sheet("eggs")
    render()
    compose.onNodeWithTag(RecipeCookingTags.SHEET).assertIsDisplayed()
  }
}
