// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.R
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.recipes.CookingItem
import com.android.sharemate.model.recipes.RecipeCooking
import com.android.sharemate.model.recipes.RecipeDetail
import com.android.sharemate.model.recipes.RecipeDetailIngredient
import com.android.sharemate.model.recipes.RecipeDetailRepository
import com.android.sharemate.model.recipes.RecipeDetailResult
import com.android.sharemate.ui.theme.ShareMateTheme
import java.util.Date
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opens the "I cooked this" sheet of a loaded recipe on a device and taps through it. */
@RunWith(AndroidJUnit4::class)
class RecipeCookingSheetTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val eggs = CookingItem("eggs-1", "Eggs", "eggs", Date(1_000))
  private val laterEggs = CookingItem("eggs-2", "Eggs", "eggs", Date(5_000))
  private val milk = CookingItem("milk", "Milk", "milk", null)
  private val cooking = DeviceCooking(listOf(eggs, laterEggs, milk))
  private val viewModel =
      RecipeDetailViewModel(
          RecipeDetailRepository {
            RecipeDetailResult.Success(
                RecipeDetail(
                    it,
                    "Omelette",
                    null,
                    listOf(RecipeDetailIngredient("Eggs", 2.0, null, "2 eggs")),
                    emptyList(),
                    "Whisk and cook.",
                    null,
                    false))
          },
          cooking = cooking)

  /** The recipe's fridge food; marking an item removes it, as the fridge would. */
  private class DeviceCooking(initial: List<CookingItem>) : RecipeCooking {
    val items = MutableStateFlow(initial)
    val marked = mutableListOf<Collection<String>>()

    override fun usedItems(recipeId: String): Flow<List<CookingItem>> = items

    override fun markEaten(itemIds: Collection<String>): Map<String, ItemWrite> {
      marked += itemIds
      items.value = items.value.filterNot { it.id in itemIds }
      return itemIds.associateWith { ItemWrite.Queued(CompletableDeferred(Result.success(Unit))) }
    }
  }

  private fun openSheet() {
    compose.setContent { ShareMateTheme { RecipeDetailScreen(viewModel, onBack = {}) } }
    compose.runOnIdle { viewModel.open("12") }
    compose.onNodeWithTag(RecipeCookingTags.START).performScrollTo().performClick()
    compose.onNodeWithTag(RecipeCookingTags.SHEET).assertIsDisplayed()
  }

  @Test
  fun confirmMarksOnlyTheSelectedItemsAndShowsHowMany() {
    openSheet()
    compose.onNodeWithTag(RecipeCookingTags.item("eggs-1")).assertIsOn()
    compose.onNodeWithTag(RecipeCookingTags.item("eggs-2")).assertIsOff()
    compose.onNodeWithTag(RecipeCookingTags.item("milk")).assertIsOn().performClick().assertIsOff()
    compose.onNodeWithTag(RecipeCookingTags.CONFIRM).performClick()
    compose.onNodeWithTag(RecipeCookingTags.SHEET).assertDoesNotExist()
    compose.runOnIdle { assertEquals(listOf(listOf("eggs-1")), cooking.marked.map { it.toList() }) }
    val message = compose.activity.resources.getQuantityString(R.plurals.recipe_cooked_done, 1, 1)
    compose
        .onNodeWithTag(RecipeCookingTags.DONE)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(message)
  }

  @Test
  fun cancelChangesNothing() {
    openSheet()
    compose.onNodeWithTag(RecipeCookingTags.CANCEL).performClick()
    compose.onNodeWithTag(RecipeCookingTags.SHEET).assertDoesNotExist()
    compose.runOnIdle { assertTrue(cooking.marked.isEmpty()) }
    compose.onNodeWithTag(RecipeCookingTags.START).assertExists()
  }

  @Test
  fun unselectingEverythingDisablesConfirmation() {
    openSheet()
    compose.onNodeWithTag(RecipeCookingTags.item("eggs-1")).performClick()
    compose.onNodeWithTag(RecipeCookingTags.item("milk")).performClick()
    compose.onNodeWithTag(RecipeCookingTags.CONFIRM).assertIsNotEnabled()
  }

  @Test
  fun itemEatenElsewhereLeavesTheOpenSheet() {
    openSheet()
    compose.runOnIdle { cooking.items.value = listOf(laterEggs, milk) }
    compose.onNodeWithTag(RecipeCookingTags.item("eggs-1")).assertDoesNotExist()
    compose.onNodeWithTag(RecipeCookingTags.CONFIRM).performClick()
    compose.runOnIdle { assertEquals(listOf(listOf("milk")), cooking.marked.map { it.toList() }) }
  }
}
