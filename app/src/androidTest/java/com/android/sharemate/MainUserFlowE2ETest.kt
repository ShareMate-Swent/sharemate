// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.resources.C
import com.android.sharemate.ui.auth.AUTH_PSEUDO_TEST_TAG
import com.android.sharemate.ui.auth.AuthTestTags
import com.android.sharemate.ui.fridge.pickExpirationDate
import com.android.sharemate.ui.household.CreateHouseholdTestTags
import com.android.sharemate.ui.household.HouseholdChoiceTestTags
import com.android.sharemate.ui.household.HouseholdGateTestTags
import com.android.sharemate.ui.household.JoinHouseholdTestTags
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.ui.navigation.AddItemSheetTestTags
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.profile.ProfilePhotoStepTestTags
import com.android.sharemate.ui.settings.SettingsTestTags
import com.android.sharemate.utils.FirebaseEmulator
import java.time.LocalDate
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainUserFlowE2ETest {
  @get:Rule(order = 0) val notificationPermission = notificationPermissionRule()

  @get:Rule(order = 0)
  val firebaseEmulator =
      object : ExternalResource() {
        override fun before() {
          FirebaseEmulator.clear()
        }

        override fun after() {
          FirebaseEmulator.clear()
        }
      }

  @get:Rule(order = 1) val compose = createAndroidComposeRule<MainUserFlowTestActivity>()

  @Test
  fun mainUserCreatesHouseholdAddsAndRemovesItemThenSignsOut() {
    val email = "main-flow-${UUID.randomUUID()}@example.org"
    val password = "secret123"
    val householdName = "Shared Home"
    val itemName = "Milk"
    // Lookup cancellation and tab retention are covered by FridgeImageNavigationTest.
    compose.runOnUiThread { compose.activity.imageLookup = { FoodImageSearchResult.NotFound } }

    waitUntil("authentication welcome screen", 10_000) {
      compose.onAllNodesWithTag(AuthTestTags.WELCOME).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag(AuthTestTags.WELCOME_SIGNUP).performScrollTo().performClick()

    compose.onNodeWithTag(AuthTestTags.EMAIL).performTextInput(email)
    compose.onNodeWithTag(AUTH_PSEUDO_TEST_TAG).performScrollTo().performTextInput("Main User")
    compose.onNodeWithTag(AuthTestTags.PASSWORD).performTextInput(password)
    compose
        .onNodeWithTag(AuthTestTags.CONFIRM_PASSWORD)
        .performScrollTo()
        .performTextInput(password)
    compose.onNodeWithTag(AuthTestTags.SUBMIT).performScrollTo().performClick()
    skipProfilePhotoStep()

    waitForHouseholdChoice(HouseholdChoiceTestTags.CREATE)
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).performClick()
    compose.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput(householdName)
    compose.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()

    waitUntil("household creation confirmation") {
      compose.onAllNodesWithTag(CreateHouseholdTestTags.CONTINUE).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag(CreateHouseholdTestTags.CONTINUE).performClick()

    waitUntil("fridge after household creation") {
      compose
          .onAllNodes(hasTestTag(NavigationTestTags.FRIDGE_TAB))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    compose
        .onNodeWithTag(C.Tag.fridge_title)
        .assertIsDisplayed()
        .assertTextEquals(compose.activity.getString(R.string.fridge_title))
    compose
        .onNodeWithTag(C.Tag.fridge_type)
        .assertIsDisplayed()
        .assertTextEquals("Shared · $householdName")
    openManualAddForm()

    compose.onNodeWithTag(C.Tag.fridge_name_input).performTextInput(itemName)
    compose.onNodeWithTag(C.Tag.fridge_quantity_input).performTextReplacement("2")
    Espresso.closeSoftKeyboard()
    compose.onNodeWithTag(C.Tag.fridge_category_input).performClick()
    compose.onNodeWithTag(C.Tag.fridgeCategoryOption(ItemCategory.DAIRY)).performClick()
    compose.pickExpirationDate(LocalDate.now().plusDays(7))
    compose.onNodeWithTag(C.Tag.fridge_save_item).performClick()

    waitUntil("item creation dialog dismissal") {
      compose.onAllNodesWithTag(C.Tag.fridge_add_dialog).fetchSemanticsNodes().isEmpty()
    }
    compose.onNodeWithText(itemName).assertIsDisplayed()
    compose.onNodeWithTag(C.Tag.fridge_image_placeholder).assertIsDisplayed()

    val actionsTag =
        compose
            .onAllNodes(
                SemanticsMatcher("fridge item actions") {
                  it.config.contains(SemanticsProperties.TestTag) &&
                      it.config[SemanticsProperties.TestTag].startsWith(
                          C.Tag.fridge_item_actions_prefix)
                })
            .fetchSemanticsNodes()
            .single()
            .config[SemanticsProperties.TestTag]
    val itemId = actionsTag.removePrefix(C.Tag.fridge_item_actions_prefix)
    compose.onNodeWithTag(actionsTag).performClick()
    compose.onNodeWithTag("${C.Tag.fridge_remove_prefix}$itemId").performClick()
    compose.onNodeWithTag(C.Tag.fridge_remove_dialog).assertIsDisplayed()
    compose.onNodeWithTag(C.Tag.fridge_confirm_remove).performClick()

    waitUntil("removed item disappearing") {
      compose.onAllNodesWithText(itemName).fetchSemanticsNodes().isEmpty()
    }
    compose
        .onNodeWithTag(C.Tag.fridge_empty)
        .assertIsDisplayed()
        .assertTextEquals(compose.activity.getString(R.string.fridge_empty))

    compose.onNodeWithTag(NavigationTestTags.PROFILE_ENTRY).performClick()
    compose.onNodeWithTag(SettingsTestTags.SIGN_OUT).performScrollTo().performClick()

    waitUntil("signed-out welcome screen", 10_000) {
      compose.onAllNodesWithTag(AuthTestTags.WELCOME).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag(AuthTestTags.WELCOME).assertIsDisplayed()
  }

  @Test
  fun secondUserJoinsHouseholdAndSeesFirstUsersItem() {
    val firstUserEmail = "household-owner-${UUID.randomUUID()}@example.org"
    val secondUserEmail = "household-member-${UUID.randomUUID()}@example.org"
    val password = "secret123"
    val householdName = "Shared Home"
    val itemName = "Shared Milk"
    val privateItemName = "Private Cheese"

    waitUntil("authentication welcome screen", 10_000) {
      compose.onAllNodesWithTag(AuthTestTags.WELCOME).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag(AuthTestTags.WELCOME_SIGNUP).performScrollTo().performClick()
    compose.onNodeWithTag(AuthTestTags.EMAIL).performTextInput(firstUserEmail)
    compose
        .onNodeWithTag(AUTH_PSEUDO_TEST_TAG)
        .performScrollTo()
        .performTextInput("Household Owner")
    compose.onNodeWithTag(AuthTestTags.PASSWORD).performTextInput(password)
    compose
        .onNodeWithTag(AuthTestTags.CONFIRM_PASSWORD)
        .performScrollTo()
        .performTextInput(password)
    compose.onNodeWithTag(AuthTestTags.SUBMIT).performScrollTo().performClick()
    skipProfilePhotoStep()

    waitForHouseholdChoice(HouseholdChoiceTestTags.CREATE)
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).performClick()
    compose.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput(householdName)
    compose.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    waitUntil("household creation confirmation") {
      compose.onAllNodesWithTag(CreateHouseholdTestTags.CONTINUE).fetchSemanticsNodes().isNotEmpty()
    }

    val inviteCode =
        compose
            .onAllNodes(
                SemanticsMatcher("has visible text") {
                  it.config.contains(SemanticsProperties.Text)
                },
                useUnmergedTree = true,
            )
            .fetchSemanticsNodes()
            .asSequence()
            .flatMap { it.config[SemanticsProperties.Text].asSequence() }
            .map { it.text }
            .single { it.matches(Regex("[A-HJ-NP-Z2-9]{6}")) }

    compose.onNodeWithTag(CreateHouseholdTestTags.CONTINUE).performClick()
    waitUntil("fridge after household creation") {
      compose.onAllNodesWithTag(NavigationTestTags.FRIDGE_TAB).fetchSemanticsNodes().isNotEmpty()
    }
    // Items are private to their owner unless shared explicitly.
    addFridgeItem(privateItemName, share = false)
    addFridgeItem(itemName, share = true)
    compose.onNodeWithText(privateItemName).assertIsDisplayed()
    compose.onNodeWithText(itemName).assertIsDisplayed()

    compose.onNodeWithTag(NavigationTestTags.PROFILE_ENTRY).performClick()
    compose.onNodeWithTag(SettingsTestTags.SIGN_OUT).performScrollTo().performClick()
    waitUntil("signed-out welcome screen", 10_000) {
      compose.onAllNodesWithTag(AuthTestTags.WELCOME).fetchSemanticsNodes().isNotEmpty()
    }
    waitUntil("sign-up action enabled", 10_000) {
      compose
          .onAllNodesWithTag(AuthTestTags.WELCOME_SIGNUP)
          .fetchSemanticsNodes()
          .singleOrNull()
          ?.config
          ?.contains(SemanticsProperties.Disabled) == false
    }

    compose.onNodeWithTag(AuthTestTags.WELCOME_SIGNUP).performScrollTo().performClick()
    compose.onNodeWithTag(AuthTestTags.EMAIL).performTextInput(secondUserEmail)
    compose
        .onNodeWithTag(AUTH_PSEUDO_TEST_TAG)
        .performScrollTo()
        .performTextInput("Household Member")
    compose.onNodeWithTag(AuthTestTags.PASSWORD).performTextInput(password)
    compose
        .onNodeWithTag(AuthTestTags.CONFIRM_PASSWORD)
        .performScrollTo()
        .performTextInput(password)
    compose.onNodeWithTag(AuthTestTags.SUBMIT).performScrollTo().performClick()
    skipProfilePhotoStep()
    waitForHouseholdChoice(HouseholdChoiceTestTags.JOIN)
    compose.onNodeWithTag(HouseholdChoiceTestTags.JOIN).performClick()
    compose.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput(inviteCode)
    compose.onNodeWithTag(JoinHouseholdTestTags.JOIN).performClick()
    compose.waitUntil(15_000) {
      compose.onAllNodesWithTag(JoinHouseholdTestTags.CONTINUE).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag(JoinHouseholdTestTags.CONTINUE).performClick()

    compose.waitUntil(15_000) {
      compose.onAllNodesWithText(itemName).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithText(itemName).assertIsDisplayed()
    // The first user's personal item never reaches the second user.
    compose.onNodeWithText(privateItemName).assertDoesNotExist()
    compose
        .onNodeWithTag(C.Tag.fridge_type)
        .assertIsDisplayed()
        .assertTextEquals("Shared · $householdName")
  }

  /** Opens the manual add-item form from the bottom bar "+". */
  private fun openManualAddForm() {
    compose.onNodeWithTag(NavigationTestTags.ADD_BUTTON).performClick()
    compose.onNodeWithTag(AddItemSheetTestTags.option(AddItemMethod.MANUAL)).performClick()
  }

  /** Adds an item from the bottom bar "+", privately or shared with the household. */
  private fun addFridgeItem(name: String, share: Boolean) {
    openManualAddForm()
    compose.onNodeWithTag(C.Tag.fridge_name_input).performTextInput(name)
    compose.onNodeWithTag(C.Tag.fridge_quantity_input).performTextReplacement("1")
    Espresso.closeSoftKeyboard()
    if (share) compose.onNodeWithTag(C.Tag.fridge_share_switch).performScrollTo().performClick()
    compose.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    waitUntil("item creation dialog dismissal and item visibility") {
      compose.onAllNodesWithTag(C.Tag.fridge_add_dialog).fetchSemanticsNodes().isEmpty() &&
          compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
    }
  }

  /** Skips the optional profile photo step shown after an email sign-up. */
  private fun skipProfilePhotoStep() {
    waitUntil("profile photo step") {
      compose.onAllNodesWithTag(ProfilePhotoStepTestTags.SKIP).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag(ProfilePhotoStepTestTags.SKIP).performClick()
  }

  private fun waitForHouseholdChoice(testTag: String) {
    waitUntil("household choice after sign-up") {
      compose.onAllNodesWithTag(testTag).fetchSemanticsNodes().isNotEmpty() ||
          compose.onAllNodesWithTag(AuthTestTags.ERROR).fetchSemanticsNodes().isNotEmpty() ||
          compose.onAllNodesWithTag(HouseholdGateTestTags.RETRY).fetchSemanticsNodes().isNotEmpty()
    }

    val authError =
        compose.onAllNodesWithTag(AuthTestTags.ERROR).fetchSemanticsNodes().firstOrNull()?.let {
            node ->
          node.config[SemanticsProperties.Text].joinToString { it.text }
        }
    check(authError == null) { "Sign-up failed: $authError" }
    compose.onNodeWithTag(testTag).assertIsDisplayed()
  }

  private fun waitUntil(
      description: String,
      timeoutMillis: Long = 15_000,
      condition: () -> Boolean,
  ) {
    try {
      compose.waitUntil(timeoutMillis, condition)
    } catch (failure: ComposeTimeoutException) {
      val screenText =
          compose
              .onAllNodes(
                  SemanticsMatcher("has text semantics") {
                    it.config.contains(SemanticsProperties.Text)
                  },
                  useUnmergedTree = true,
              )
              .fetchSemanticsNodes()
              .flatMap { it.config[SemanticsProperties.Text] }
              .joinToString { it.text }
      throw AssertionError("Timed out waiting for $description. Screen text: $screenText", failure)
    }
  }
}
