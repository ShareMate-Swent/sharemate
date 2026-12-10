// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.item.FirebaseItemRepository
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemAdd
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.notifications.push.CurrentUserIdProvider
import com.android.sharemate.resources.C
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.ui.navigation.AddItemSheetTestTags
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.recipes.RecipeDetailTags
import com.android.sharemate.ui.recipes.RecipesTestTags
import com.android.sharemate.utils.FirebaseEmulator
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

/** Real fridge and app journey; only the external recipe provider responses are fixed. */
@RunWith(AndroidJUnit4::class)
class RecipeFromFridgeE2ETest {
  @Volatile private var requestedNames = emptyList<String>()
  @Volatile private var requestCount = 0

  @get:Rule(order = 0) val notificationPermission = notificationPermissionRule()

  @get:Rule(order = 0)
  val fixture =
      object : ExternalResource() {
        override fun before() {
          FirebaseEmulator.clear()
          val uid = FirebaseEmulator.signInAs("m3-recipes-${UUID.randomUUID()}")
          val household = runBlocking {
            HouseholdRepositoryFirestore(FirebaseEmulator.firestore)
                .createHousehold("Recipe E2E", uid)
          }
          val member = FirebaseEmulator.newSignedInApp("m3-recipes-member-${UUID.randomUUID()}")
          try {
            runBlocking {
              HouseholdRepositoryFirestore(member.firestore)
                  .joinHousehold(household.inviteCode, member.uid)
              val items =
                  FirebaseItemRepository(member.firestore, CurrentUserIdProvider { member.uid })
              listOf(
                      Item("", "Lemon", member.uid, household.id, sharing = ItemSharing.SHARED),
                      Item("", "Private pear", member.uid, household.id))
                  .forEach { item ->
                    when (val write = items.addItem(item)) {
                      is ItemAdd.Queued -> write.confirmation.await().getOrThrow()
                      is ItemAdd.Rejected -> throw write.cause
                    }
                  }
            }
          } finally {
            runBlocking { member.firestore.terminate().await() }
            member.app.delete()
          }
          MainUserFlowTestActivity.recipeSuggestionFixture = { names ->
            requestedNames = names
            requestCount++
            mapOf(
                "recipes" to
                    listOf(
                        mapOf(
                            "id" to RECIPE_ID,
                            "title" to RECIPE_TITLE,
                            "matchingIngredientCount" to 2,
                            "missingIngredientCount" to 1,
                            "usedIngredients" to
                                listOf(mapOf("name" to "tomato"), mapOf("name" to "basil")),
                            "missingIngredients" to listOf("Mozzarella"))))
          }
          MainUserFlowTestActivity.recipeDetailFixture = { id ->
            assertEquals(RECIPE_ID, id)
            mapOf(
                "id" to id,
                "title" to RECIPE_TITLE,
                "ingredients" to
                    listOf(
                        mapOf("name" to "Tomato"),
                        mapOf("name" to "Basil"),
                        mapOf("name" to "Mozzarella")),
                "sections" to
                    listOf(
                        mapOf(
                            "name" to "Preparation",
                            "steps" to
                                listOf(mapOf("number" to 1, "text" to "Mix tomato and basil")))))
          }
        }

        override fun after() {
          MainUserFlowTestActivity.recipeSuggestionFixture = null
          MainUserFlowTestActivity.recipeDetailFixture = null
          FirebaseEmulator.clear()
        }
      }

  @get:Rule(order = 1) val compose = createAndroidComposeRule<MainUserFlowTestActivity>()

  @Test
  fun sharedFridgeItemsProduceSuggestionAndDetailWithoutRefetch() {
    waitForTag(NavigationTestTags.ADD_BUTTON)
    addSharedItem("Tomato")
    addSharedItem("Basil")
    compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick()
    waitForTag(RecipesTestTags.IDLE)
    compose.onNodeWithTag(RecipesTestTags.SUGGEST).performClick()
    waitForTag(RecipesTestTags.card(RECIPE_ID))
    assertEquals(listOf("basil", "lemon", "tomato"), requestedNames)
    compose.onNodeWithTag(RecipesTestTags.title(RECIPE_ID), true).assertTextEquals(RECIPE_TITLE)
    compose
        .onNodeWithTag(RecipesTestTags.matching(RECIPE_ID), true)
        .assertTextEquals(
            compose.activity.resources.getQuantityString(
                R.plurals.recipes_matching_ingredients, 2, 2))
    compose
        .onNodeWithTag(RecipesTestTags.missing(RECIPE_ID), true)
        .assertTextEquals(
            compose.activity.resources.getQuantityString(
                R.plurals.recipes_missing_ingredients, 1, 1))
    compose
        .onNodeWithTag(RecipesTestTags.missingNames(RECIPE_ID), true)
        .assertTextEquals("Missing: Mozzarella")
    compose.onNodeWithTag(RecipesTestTags.card(RECIPE_ID)).performClick()
    waitForTag(RecipeDetailTags.CONTENT)
    compose.onNodeWithTag(RecipeDetailTags.TITLE, true).assertTextEquals(RECIPE_TITLE)
    compose
        .onNodeWithTag(RecipeDetailTags.ingredient(0), true)
        .performScrollTo()
        .assertIsDisplayed()
    compose
        .onNodeWithTag(RecipeDetailTags.ingredient(1), true)
        .performScrollTo()
        .assertIsDisplayed()
    compose
        .onNodeWithTag(RecipeDetailTags.ingredient(2), true)
        .performScrollTo()
        .assertIsDisplayed()
    compose.onNodeWithTag(RecipeDetailTags.step(0, 0), true).performScrollTo().assertIsDisplayed()
    compose.onNodeWithTag(RecipeDetailTags.BACK).performClick()
    waitForTag(RecipesTestTags.card(RECIPE_ID))
    assertEquals(1, requestCount)
  }

  private fun addSharedItem(name: String) {
    compose.onNodeWithTag(NavigationTestTags.ADD_BUTTON).performClick()
    compose.onNodeWithTag(AddItemSheetTestTags.option(AddItemMethod.MANUAL)).performClick()
    compose.onNodeWithTag(C.Tag.fridge_name_input).performTextInput(name)
    compose.onNodeWithTag(C.Tag.fridge_quantity_input).performTextReplacement("1")
    Espresso.closeSoftKeyboard()
    compose.onNodeWithTag(C.Tag.fridge_share_switch).performScrollTo().performClick()
    compose.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    compose.waitUntil(UI_TIMEOUT_MILLIS) {
      compose.onAllNodesWithTag(C.Tag.fridge_add_dialog).fetchSemanticsNodes().isEmpty()
    }
    compose.onNodeWithText(name).assertIsDisplayed()
  }

  private fun waitForTag(tag: String) {
    compose.waitUntil(UI_TIMEOUT_MILLIS) {
      compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private companion object {
    const val RECIPE_ID = "101"
    const val RECIPE_TITLE = "Tomato and basil salad"
    const val UI_TIMEOUT_MILLIS = 30_000L
  }
}
