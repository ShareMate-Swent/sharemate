// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
package com.android.sharemate.ui.household

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.android.sharemate.R
import com.android.sharemate.ui.theme.Dimens
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HouseholdChoiceScreenTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun displaysOptionsAndInvokesCallbacks() {
    var creates = 0
    var joins = 0
    composeTestRule.setContent {
      MaterialTheme {
        HouseholdChoiceScreen(onCreateHousehold = { creates++ }, onJoinHousehold = { joins++ })
      }
    }
    composeTestRule
        .onNodeWithText(composeTestRule.activity.getString(R.string.create_a_household))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(composeTestRule.activity.getString(R.string.join_a_household))
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(HouseholdChoiceTestTags.CREATE).performClick()
    composeTestRule.onNodeWithTag(HouseholdChoiceTestTags.JOIN).performClick()
    assertEquals(1, creates)
    assertEquals(1, joins)
  }

  @Test
  fun showsTheFirstOnboardingStepAndThePrivacyNote() {
    composeTestRule.setContent {
      MaterialTheme { HouseholdChoiceScreen(onCreateHousehold = {}, onJoinHousehold = {}) }
    }
    val activity = composeTestRule.activity
    composeTestRule
        .onNodeWithContentDescription(
            activity.getString(
                R.string.step_indicator_description,
                HouseholdLayout.CHOICE_STEP,
                HouseholdLayout.ONBOARDING_STEP_COUNT))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(activity.getString(R.string.household_privacy_note))
        .assertIsDisplayed()
  }

  /** On a small screen the privacy note starts out of view and scrolling brings it back. */
  @Test
  @Config(qualifiers = SMALL_SCREEN)
  fun scrollsToThePrivacyNoteOnASmallScreen() {
    setChoiceContent()
    composeTestRule.onNodeWithTag(HouseholdChoiceTestTags.PRIVACY_NOTE).assertIsNotDisplayed()
    composeTestRule
        .onNodeWithTag(HouseholdChoiceTestTags.PRIVACY_NOTE)
        .performScrollTo()
        .assertIsDisplayed()
  }

  /** On a small screen the join card can be scrolled into view and still invokes its callback. */
  @Test
  @Config(qualifiers = SMALL_SCREEN)
  fun scrollsToTheJoinCardOnASmallScreen() {
    var joins = 0
    composeTestRule.setContent {
      MaterialTheme { HouseholdChoiceScreen(onCreateHousehold = {}, onJoinHousehold = { joins++ }) }
    }
    composeTestRule
        .onNodeWithTag(HouseholdChoiceTestTags.JOIN)
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    assertEquals(1, joins)
  }

  /** When the content fits, the privacy note stays at the bottom of the screen. */
  @Test
  @Config(qualifiers = LARGE_SCREEN)
  fun keepsThePrivacyNoteAtTheBottomWhenTheContentFits() {
    setChoiceContent()
    val note = composeTestRule.onNodeWithTag(HouseholdChoiceTestTags.PRIVACY_NOTE)
    note.assertIsDisplayed()
    val join = composeTestRule.onNodeWithTag(HouseholdChoiceTestTags.JOIN)
    val screenBottom = composeTestRule.onRoot().getUnclippedBoundsInRoot().bottom
    val noteBottom = note.getUnclippedBoundsInRoot().bottom
    val joinBottom = join.getUnclippedBoundsInRoot().bottom
    assertTrue(noteBottom > joinBottom)
    assertTrue(abs((screenBottom - Dimens.screenVerticalPadding - noteBottom).value) < TOLERANCE_DP)
  }

  private fun setChoiceContent() {
    composeTestRule.setContent {
      MaterialTheme { HouseholdChoiceScreen(onCreateHousehold = {}, onJoinHousehold = {}) }
    }
  }

  private companion object {
    /** A phone screen too short to show the whole choice screen. */
    const val SMALL_SCREEN = "w320dp-h360dp"

    /** A tall phone screen where the whole choice screen fits. */
    const val LARGE_SCREEN = "w411dp-h891dp"

    /** Allowed layout rounding error, in dp, when comparing positions. */
    const val TOLERANCE_DP = 1f
  }
}
