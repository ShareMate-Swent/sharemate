// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.settings

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.android.sharemate.R
import com.android.sharemate.model.auth.SignInProvider
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.ui.components.ComponentLayout
import com.android.sharemate.ui.components.assertTouchTargetIsAtLeastTheMinimum
import com.android.sharemate.ui.household.LeaveHouseholdError
import com.android.sharemate.ui.household.LeaveHouseholdUiState
import com.android.sharemate.ui.navigation.NavigationTestTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The font scale of a phone set to a large text size. */
private const val LARGE_FONT_SCALE = 1.5f

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SettingsScreenTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private var leaveRequests = 0
  private var cancels = 0
  private var confirms = 0
  private var leftCalls = 0
  private var signOuts = 0
  private var switches = 0
  private var memberListOpens = 0
  private var notificationSettingsOpens = 0
  private var editProfileOpens = 0
  private var backs = 0
  private var leaveState by mutableStateOf(LeaveHouseholdUiState())
  private val googleState =
      SettingsUiState(
          email = "alex.morgan@example.com",
          displayName = "Alex Morgan",
          provider = SignInProvider.GOOGLE,
          householdName = "Rue de Lausanne flat",
          memberCount = 3,
          inviteCode = "K7XM4P")

  private fun showSettings(
      state: LeaveHouseholdUiState = LeaveHouseholdUiState(),
      settings: SettingsUiState = googleState,
      fontScale: Float = 1f,
  ) {
    leaveState = state
    composeTestRule.setContent {
      var current by remember { mutableStateOf(settings) }
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        MaterialTheme {
          SettingsScreen(
              state = current,
              leaveState = leaveState,
              onLeaveHousehold = { leaveRequests++ },
              onCancelLeave = { cancels++ },
              onConfirmLeave = { confirms++ },
              onLeft = { leftCalls++ },
              onShowMembers = { memberListOpens++ },
              onSwitchGoogleAccount = { switches++ },
              onOpenNotificationSettings = { notificationSettingsOpens++ },
              onEditProfile = { editProfileOpens++ },
              onSignOut = { signOuts++ },
              onBack = { backs++ })
        }
      }
    }
  }

  @Test
  fun editProfileOpensThePageWhereThePseudoAndThePhotoAreChanged() {
    showSettings()

    composeTestRule
        .onNodeWithTag(SettingsTestTags.EDIT_PROFILE)
        .assertContentDescriptionEquals(text(R.string.edit_profile_title))
        .assertTouchTargetIsAtLeastTheMinimum()
        .performClick()

    assertEquals(1, editProfileOpens)
  }

  @Test
  fun theMembersRowNamesWhatATapDoesForScreenReaders() {
    showSettings()

    val row = composeTestRule.onNodeWithTag(SettingsTestTags.SHOW_MEMBERS).fetchSemanticsNode()

    assertEquals(text(R.string.settings_show_members), row.config[SemanticsActions.OnClick].label)
  }

  @Test
  fun theTitleIsTheOneOfThePageAndTheProfileCardShowsTheAccount() {
    showSettings()

    composeTestRule
        .onNodeWithTag(NavigationTestTags.PAGE_CONTENT)
        .assertTextEquals(text(R.string.settings_title))
    composeTestRule.onNodeWithTag(SettingsTestTags.PROFILE_NAME).assertTextEquals("Alex Morgan")
    composeTestRule
        .onNodeWithTag(SettingsTestTags.PROFILE_EMAIL)
        .assertTextEquals("alex.morgan@example.com")
  }

  @Test
  fun backArrowLeavesSettings() {
    showSettings()

    composeTestRule
        .onNodeWithTag(SettingsTestTags.BACK)
        .assertContentDescriptionEquals(text(R.string.settings_back))
        .performClick()

    assertEquals(1, backs)
  }

  private fun text(id: Int) = composeTestRule.activity.getString(id)

  @Test
  fun tappingTheMemberCountOpensTheMembersList() {
    showSettings()

    composeTestRule
        .onNodeWithTag(SettingsTestTags.SHOW_MEMBERS)
        .performScrollTo()
        .assert(hasClickAction())
        // The row is read as one button, e.g. "Rue de Lausanne flat, 3 members".
        .assertTextEquals("Rue de Lausanne flat", "3 members")
        .performClick()

    assertEquals(1, memberListOpens)
    assertEquals(0, leaveRequests)
  }

  @Test
  fun notificationSettingsEntryIsReachableAndInvokesItsCallback() {
    showSettings()

    composeTestRule
        .onNodeWithTag(NotificationSettingsTestTags.OPEN_ENTRY)
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()

    assertEquals(1, notificationSettingsOpens)
    assertEquals(0, leaveRequests)
    assertEquals(0, signOuts)
  }

  @Test
  fun leaveAndSignOutButtonsInvokeTheirCallbacksAndNoDialogIsShown() {
    showSettings()

    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_HOUSEHOLD).performScrollTo().performClick()
    composeTestRule.onNodeWithTag(SettingsTestTags.SIGN_OUT).performScrollTo().performClick()

    assertEquals(1, leaveRequests)
    assertEquals(1, signOuts)
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_DIALOG).assertDoesNotExist()
  }

  @Test
  fun googleAccountShowsProfileConnectedStatusAndSwitchAction() {
    showSettings()

    composeTestRule.onNodeWithTag(SettingsTestTags.PROFILE_NAME).assertTextEquals("Alex Morgan")
    composeTestRule
        .onNodeWithTag(SettingsTestTags.PROFILE_EMAIL)
        .assertTextEquals("alex.morgan@example.com")
    composeTestRule.onNodeWithTag(SettingsTestTags.PROFILE_PLACEHOLDER).assertIsDisplayed()
    composeTestRule.onNodeWithTag(SettingsTestTags.PROFILE_PHOTO).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(SettingsTestTags.ACCOUNT_TITLE)
        .assertTextEquals(composeTestRule.activity.getString(R.string.settings_google_account))
    composeTestRule
        .onNodeWithTag(SettingsTestTags.ACCOUNT_STATUS)
        .assertTextEquals(composeTestRule.activity.getString(R.string.settings_connected))
    composeTestRule.onNodeWithTag(SettingsTestTags.ACCOUNT_ERROR).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(SettingsTestTags.SWITCH_GOOGLE_ACCOUNT)
        .performScrollTo()
        .assertIsEnabled()
        .performClick()

    assertEquals(1, switches)
    assertEquals(0, signOuts)
  }

  @Test
  fun savedPseudoReplacesTheAccountNameInTheProfileHeader() {
    showSettings(settings = googleState.copy(savedPseudo = "Sam"))

    composeTestRule.onNodeWithTag(SettingsTestTags.PROFILE_NAME).assertTextEquals("Sam")
    composeTestRule
        .onNodeWithTag(SettingsTestTags.PROFILE_EMAIL)
        .assertTextEquals("alex.morgan@example.com")
  }

  @Test
  fun emailAccountWithoutNameShowsTheEmailOnceAndNoSwitchAction() {
    showSettings(
        settings =
            googleState.copy(
                displayName = null, provider = SignInProvider.EMAIL, email = "sam@example.com"))

    composeTestRule.onNodeWithTag(SettingsTestTags.PROFILE_NAME).assertTextEquals("sam@example.com")
    composeTestRule.onNodeWithTag(SettingsTestTags.PROFILE_EMAIL).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(SettingsTestTags.ACCOUNT_TITLE)
        .assertTextEquals(composeTestRule.activity.getString(R.string.settings_email_account))
    composeTestRule
        .onNodeWithTag(SettingsTestTags.ACCOUNT_STATUS)
        .assertTextEquals(
            composeTestRule.activity.getString(R.string.settings_signed_in_with_email))
    composeTestRule.onNodeWithTag(SettingsTestTags.SWITCH_GOOGLE_ACCOUNT).assertDoesNotExist()
    composeTestRule.onNodeWithTag(SettingsTestTags.SIGN_OUT).performScrollTo().performClick()

    assertEquals(1, signOuts)
  }

  @Test
  fun aPhotoUrlIsDrawnOverThePlaceholderUntilItLoads() {
    showSettings(settings = googleState.copy(photoUrl = "content://sharemate.test/missing.png"))

    composeTestRule.onNodeWithTag(SettingsTestTags.PROFILE_PHOTO).assertExists()
    composeTestRule.onNodeWithTag(SettingsTestTags.PROFILE_PLACEHOLDER).assertIsDisplayed()
  }

  @Test
  fun whileSwitchingAProgressIndicatorShowsAndBothActionsAreDisabled() {
    showSettings(settings = googleState.copy(isSwitchingAccount = true))

    composeTestRule.onNodeWithTag(SettingsTestTags.SWITCH_LOADING).assertExists()
    composeTestRule.onNodeWithTag(SettingsTestTags.SWITCH_GOOGLE_ACCOUNT).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(SettingsTestTags.SIGN_OUT).assertIsNotEnabled()
  }

  @Test
  fun eachSwitchFailureShowsItsMessage() {
    val messages =
        mapOf(
            SettingsAccountError.GOOGLE_UNAVAILABLE to R.string.settings_switch_unavailable,
            SettingsAccountError.NETWORK to R.string.settings_switch_network,
            SettingsAccountError.SWITCH_FAILED to R.string.settings_switch_failed)
    var error by mutableStateOf(SettingsAccountError.GOOGLE_UNAVAILABLE)
    composeTestRule.setContent {
      MaterialTheme {
        SettingsScreen(
            state = googleState.copy(accountError = error),
            leaveState = LeaveHouseholdUiState(),
            onLeaveHousehold = {},
            onCancelLeave = {},
            onConfirmLeave = {},
            onLeft = {},
            onShowMembers = {},
            onSwitchGoogleAccount = {},
            onEditProfile = {},
            onSignOut = {},
            onBack = {})
      }
    }

    for ((accountError, message) in messages) {
      composeTestRule.runOnIdle { error = accountError }
      composeTestRule
          .onNodeWithTag(SettingsTestTags.ACCOUNT_ERROR)
          .assertTextEquals(composeTestRule.activity.getString(message))
    }
  }

  @Test
  fun householdCardShowsNameMemberCountAndInviteCode() {
    showSettings()

    composeTestRule
        .onNodeWithTag(SettingsTestTags.HOUSEHOLD_NAME, useUnmergedTree = true)
        .performScrollTo()
        .assertTextEquals("Rue de Lausanne flat")
    composeTestRule
        .onNodeWithTag(SettingsTestTags.HOUSEHOLD_MEMBERS, useUnmergedTree = true)
        .assertTextEquals("3 members")
    composeTestRule.onNodeWithTag(SettingsTestTags.INVITE_CODE).assertTextEquals("K7XM4P")
  }

  @Test
  fun privateHouseholdCanBeLeftAndHasNoInviteCode() {
    showSettings(settings = googleState.copy(fridgeType = FridgeType.PRIVATE, memberCount = 1))

    composeTestRule
        .onNodeWithTag(SettingsTestTags.HOUSEHOLD_NAME, useUnmergedTree = true)
        .performScrollTo()
        .assertTextEquals("Rue de Lausanne flat")
    composeTestRule.onNodeWithTag(SettingsTestTags.INVITE_CODE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(SettingsTestTags.COPY_INVITE_CODE).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_HOUSEHOLD)
        .performScrollTo()
        .assertIsEnabled()
        .performClick()

    assertEquals(1, leaveRequests)
  }

  @Test
  fun privateConfirmationWarnsThatEverythingIsDeletedAndOffersDelete() {
    showSettings(
        LeaveHouseholdUiState(isConfirming = true),
        settings = googleState.copy(fridgeType = FridgeType.PRIVATE))

    composeTestRule
        .onNode(
            hasText(
                    composeTestRule.activity.getString(
                        R.string.delete_private_household_message, "Rue de Lausanne flat"))
                .and(hasAnyAncestor(hasTestTag(SettingsTestTags.LEAVE_DIALOG))))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_CONFIRM)
        .assertTextEquals(composeTestRule.activity.getString(R.string.delete_household_confirm))
        .performClick()
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_CANCEL).performClick()
    assertEquals(1, confirms)
    assertEquals(1, cancels)
  }

  @Test
  fun privateDeletionFailureShowsItsOwnMessageAndOffersToTryAgain() {
    showSettings(
        LeaveHouseholdUiState(isConfirming = true, error = LeaveHouseholdError.DELETE_FAILED),
        settings = googleState.copy(fridgeType = FridgeType.PRIVATE))

    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_ERROR)
        .assertIsDisplayed()
        .assertTextEquals(composeTestRule.activity.getString(R.string.delete_household_failed))
    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_CONFIRM)
        .assertTextEquals(composeTestRule.activity.getString(R.string.household_retry))
        .performClick()
    assertEquals(1, confirms)
  }

  @Test
  fun sharedConfirmationStillOffersLeaveAndNeverMentionsDeletion() {
    showSettings(LeaveHouseholdUiState(isConfirming = true))

    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_CONFIRM)
        .assertTextEquals(composeTestRule.activity.getString(R.string.leave))
    composeTestRule
        .onNode(
            hasText(
                composeTestRule.activity.getString(
                    R.string.delete_private_household_message, "Rue de Lausanne flat")))
        .assertDoesNotExist()
  }

  @Test
  fun privateRepositoryRejectionCannotBeRetriedFromDialog() {
    showSettings(
        LeaveHouseholdUiState(isConfirming = true, error = LeaveHouseholdError.PRIVATE_HOUSEHOLD))
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_CONFIRM).assertDoesNotExist()
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_CANCEL).assertIsEnabled()
  }

  @Test
  fun aSingleMemberIsNotPluralized() {
    showSettings(settings = googleState.copy(memberCount = 1))

    composeTestRule
        .onNodeWithTag(SettingsTestTags.HOUSEHOLD_MEMBERS, useUnmergedTree = true)
        .assertTextEquals("1 member")
  }

  @Test
  fun copyButtonPutsTheInviteCodeInTheClipboard() {
    showSettings()

    composeTestRule
        .onNodeWithTag(SettingsTestTags.COPY_INVITE_CODE)
        .performScrollTo()
        .performClick()

    val clipboard =
        composeTestRule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    assertEquals("K7XM4P", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
  }

  @Test
  fun leaveHouseholdIsInsideTheHouseholdCard() {
    showSettings()

    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_HOUSEHOLD)
        .assert(hasAnyAncestor(hasTestTag(SettingsTestTags.HOUSEHOLD_CARD)))
        .performScrollTo()
        .performClick()

    assertEquals(1, leaveRequests)
  }

  @Test
  fun confirmationNamesTheHouseholdAndOffersCancelAndLeave() {
    showSettings(LeaveHouseholdUiState(isConfirming = true))

    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_DIALOG).assertIsDisplayed()
    // The name also appears in the Household card; check the one in the dialog.
    composeTestRule
        .onNode(
            hasText("Rue de Lausanne flat", substring = true) and
                hasAnyAncestor(hasTestTag(SettingsTestTags.LEAVE_DIALOG)))
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_ERROR).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_CONFIRM)
        .assertTextEquals(composeTestRule.activity.getString(R.string.leave))
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_CONFIRM).performClick()
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_CANCEL).performClick()

    assertEquals(1, confirms)
    assertEquals(1, cancels)
  }

  @Test
  fun whileLeavingAProgressIndicatorReplacesLeaveAndCancelIsDisabled() {
    showSettings(LeaveHouseholdUiState(isConfirming = true, isLeaving = true))

    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_LOADING).assertIsDisplayed()
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_CONFIRM).assertDoesNotExist()
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_CANCEL).assertIsNotEnabled()
  }

  @Test
  fun failureShowsTheErrorAndOffersToTryAgain() {
    showSettings(
        LeaveHouseholdUiState(isConfirming = true, error = LeaveHouseholdError.LEAVE_FAILED))

    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_ERROR)
        .assertIsDisplayed()
        .assertTextEquals(composeTestRule.activity.getString(R.string.leave_household_failed))
    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_CONFIRM)
        .assertTextEquals(composeTestRule.activity.getString(R.string.household_retry))
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_CONFIRM).performClick()

    assertEquals(1, confirms)
  }

  @Test
  fun endedSessionShowsItsOwnMessageInsteadOfTheConnectionOne() {
    showSettings(LeaveHouseholdUiState(isConfirming = true, error = LeaveHouseholdError.NO_SESSION))

    composeTestRule
        .onNodeWithTag(SettingsTestTags.LEAVE_ERROR)
        .assertIsDisplayed()
        .assertTextEquals(composeTestRule.activity.getString(R.string.leave_household_no_session))
  }

  @Test
  fun leftIsReportedOnceAcrossRecomposition() {
    showSettings(LeaveHouseholdUiState(isConfirming = true, isLeaving = true))
    assertEquals(0, leftCalls)

    composeTestRule.runOnIdle { leaveState = LeaveHouseholdUiState(left = true) }
    composeTestRule.waitForIdle()
    composeTestRule.runOnIdle { leaveState = leaveState.copy(error = null, isLeaving = false) }
    composeTestRule.waitForIdle()

    assertEquals(1, leftCalls)
    composeTestRule.onNodeWithTag(SettingsTestTags.LEAVE_DIALOG).assertDoesNotExist()
  }

  @Test
  fun theNotificationEntryTitleIsNotCutWithALargeFont() {
    showSettings(fontScale = LARGE_FONT_SCALE)

    val layout = textLayoutOf(text(R.string.notification_settings_entry_title))

    assertEquals(ComponentLayout.WRAPPED_LINES, layout.layoutInput.maxLines)
    assertFalse(layout.hasVisualOverflow)
  }

  @Test
  fun theHouseholdNameAndTheNotificationSubtitleMayUseTwoLines() {
    showSettings()

    listOf(googleState.householdName, text(R.string.notification_settings_entry_description))
        .forEach { label ->
          assertEquals(
              label, ComponentLayout.WRAPPED_LINES, textLayoutOf(label).layoutInput.maxLines)
        }
  }

  /** The text layout of the text node showing [label], to check how many lines it may use. */
  private fun textLayoutOf(label: String): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    composeTestRule.onNodeWithText(label, useUnmergedTree = true).performSemanticsAction(
        SemanticsActions.GetTextLayoutResult) {
          it(layouts)
        }
    return layouts.single()
  }
}
