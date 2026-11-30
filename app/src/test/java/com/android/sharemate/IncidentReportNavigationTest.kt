// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.resources.C
import com.android.sharemate.ui.chat.ChatTestTags
import com.android.sharemate.ui.incident.IncidentReportTestTags
import com.android.sharemate.ui.navigation.NavigationTestTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Opens the incident report form from the chat in the real activity, with Firebase mocked. */
@RunWith(RobolectricTestRunner::class)
class IncidentReportNavigationTest {
  @get:Rule(order = 0)
  val firebase = FirebaseAuthTestRule(startSignedIn = true, pendingHouseholdLookup = true)
  @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

  @Test
  fun theReportIconOpensTheFormUnderTheChatTabAndBackReturnsToTheChat() {
    openForm()

    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).assertIsSelected()
    compose.onNodeWithTag(ChatTestTags.SCREEN).assertDoesNotExist()

    compose.onNodeWithTag(IncidentReportTestTags.BACK).performClick()

    compose.onNodeWithTag(IncidentReportTestTags.SCREEN).assertDoesNotExist()
    compose.onNodeWithTag(ChatTestTags.SCREEN).assertIsDisplayed()
  }

  @Test
  fun reselectingTheChatTabLeavesTheForm() {
    openForm()

    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()

    compose.onNodeWithTag(IncidentReportTestTags.SCREEN).assertDoesNotExist()
    compose.onNodeWithTag(ChatTestTags.SCREEN).assertIsDisplayed()
  }

  @Test
  fun aDoubleTapOnTheIconOpensASingleForm() {
    resolve(FridgeType.SHARED)
    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    val onClick =
        compose
            .onNodeWithTag(ChatTestTags.REPORT_INCIDENT)
            .fetchSemanticsNode()
            .config[SemanticsActions.OnClick]
            .action!!
    // Both taps land before the app recomposes, as with a quick double tap.
    compose.runOnUiThread {
      onClick()
      onClick()
    }
    compose.onNodeWithTag(IncidentReportTestTags.SCREEN).assertIsDisplayed()

    compose.onNodeWithTag(IncidentReportTestTags.BACK).performClick()

    compose.onNodeWithTag(IncidentReportTestTags.SCREEN).assertDoesNotExist()
    compose.onNodeWithTag(ChatTestTags.SCREEN).assertIsDisplayed()
  }

  @Test
  fun aPrivateFridgeHasNoChatSoNoReportIcon() {
    resolve(FridgeType.PRIVATE)

    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).assertDoesNotExist()
    compose.onNodeWithTag(ChatTestTags.REPORT_INCIDENT).assertDoesNotExist()
    compose.onNodeWithTag(IncidentReportTestTags.SCREEN).assertDoesNotExist()
  }

  private fun openForm() {
    resolve(FridgeType.SHARED)
    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    compose.onNodeWithTag(ChatTestTags.REPORT_INCIDENT).performClick()
    compose.onNodeWithTag(IncidentReportTestTags.SCREEN).assertIsDisplayed()
  }

  private fun resolve(type: FridgeType) {
    compose.runOnIdle { firebase.resolveInitialHousehold(type = type) }
    // Household activation finishes on IO after the Firebase task resolves.
    compose.waitUntil(5_000) {
      compose.onAllNodesWithTag(C.Tag.fridge_add_item).fetchSemanticsNodes().size == 1
    }
  }
}
