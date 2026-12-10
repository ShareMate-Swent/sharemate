// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.household

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.width
import com.android.sharemate.R
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.auth.AuthSession
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.household.HouseholdEntryGuard
import com.android.sharemate.model.household.HouseholdRepository
import com.android.sharemate.model.household.InMemoryHouseholdRepository
import com.android.sharemate.model.sync.SyncStatus
import com.android.sharemate.ui.sync.LocalSyncStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class JoinHouseholdScreenTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun codeBoxesDisplayTypedCharacters() {
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(joinViewModel(), onJoined = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("aB12cD")
    composeTestRule.onNodeWithText("A", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("B", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("C", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("D", useUnmergedTree = true).assertIsDisplayed()
  }

  @Test
  fun typedCharactersUseOnSurfaceColorInDarkMode() {
    val onSurface = Color(0xFFE6E1E5)
    composeTestRule.setContent {
      MaterialTheme(colorScheme = darkColorScheme(onSurface = onSurface)) {
        JoinHouseholdScreen(joinViewModel(), onJoined = {}, onBack = {})
      }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("W")

    val layouts = mutableListOf<TextLayoutResult>()
    composeTestRule
        .onNode(hasText("W") and !hasSetTextAction(), useUnmergedTree = true)
        .fetchSemanticsNode()
        .config[SemanticsActions.GetTextLayoutResult]
        .action
        ?.invoke(layouts)
    // Without an explicit color the letter fell back to black, invisible on the dark code box.
    assertEquals(onSurface, layouts.single().layoutInput.style.color)
  }

  @Test
  fun loadingShowsIndicatorAndDisablesButton() {
    val repository = TestHouseholdRepository()
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    val viewModel = joinViewModel(repository)
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(viewModel, onJoined = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABC234")
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).performClick()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.LOADING).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).assertIsNotEnabled()
    gate.complete(Unit)
  }

  @Test
  fun showsTheSecondStep() {
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(joinViewModel(), onJoined = {}, onBack = {}) }
    }
    composeTestRule
        .onNodeWithContentDescription(
            composeTestRule.activity.getString(
                R.string.step_indicator_description,
                HouseholdLayout.FORM_STEP,
                HouseholdLayout.ONBOARDING_STEP_COUNT))
        .assertIsDisplayed()
  }

  @Test
  fun backCallbackIsCalled() {
    var back = 0
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(joinViewModel(), onJoined = {}, onBack = { back++ }) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.BACK).performClick()
    assertEquals(1, back)
  }

  @Test
  fun joinedShowsTheLastStepAndLeavesOnlyWhenTheUserContinues() {
    val viewModel = joinViewModel()
    var joined = 0
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(viewModel, onJoined = { joined++ }, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABC234")
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).performClick()
    composeTestRule.waitForIdle()

    val activity = composeTestRule.activity
    composeTestRule
        .onNodeWithContentDescription(
            activity.getString(
                R.string.step_indicator_description,
                HouseholdLayout.READY_STEP,
                HouseholdLayout.ONBOARDING_STEP_COUNT))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(activity.getString(R.string.household_joined_title))
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.BACK).assertDoesNotExist()
    // Joining alone does not leave the screen: the user continues from the last step.
    assertEquals(0, joined)
    composeTestRule.runOnIdle { viewModel.updateInviteCode("ABC123") }
    composeTestRule.waitForIdle()
    assertEquals(0, joined)
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CONTINUE).performClick()
    assertEquals(1, joined)
  }

  @Test
  fun formDoesNotShowTheContinueButtonBeforeJoining() {
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(joinViewModel(), onJoined = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CONTINUE).assertDoesNotExist()
  }

  @Test
  @Config(qualifiers = "w320dp-h240dp")
  fun joinFormAndJoinedViewScrollSoTheirButtonsStayReachableOnASmallScreen() {
    val viewModel = joinViewModel()
    var joined = 0
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(viewModel, onJoined = { joined++ }, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABC234")
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule
        .onNodeWithTag(JoinHouseholdTestTags.CONTINUE)
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    assertEquals(1, joined)
  }

  @Test
  @Config(qualifiers = "w320dp-h640dp")
  fun codeBoxesShrinkEvenlyToFitNarrowScreens() {
    val boxes = showFullCodeAndMeasureBoxes()

    val firstWidth = boxes.first().width.value
    // Weighted widths can differ by one pixel when the space does not divide evenly.
    boxes.forEach { assertEquals(firstWidth, it.width.value, 1f) }
    assertTrue(firstWidth > 0f)
    // 320 dp wide screen minus the 24 dp side padding.
    assertTrue(boxes.first().left.value >= 24f - 0.5f)
    assertTrue(boxes.last().right.value <= 296f + 0.5f)
  }

  @Test
  @Config(qualifiers = "w412dp-h900dp")
  fun codeBoxesKeepTheirDesignWidthWhenThereIsRoom() {
    showFullCodeAndMeasureBoxes().forEach { assertEquals(48f, it.width.value, 0.5f) }
  }

  @Test
  fun invalidCodeDisplaysErrorAndShortCodeDisablesButton() {
    val viewModel = joinViewModel(TestHouseholdRepository(IllegalArgumentException("invalid")))
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(viewModel, onJoined = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABCDE")
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("F")
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.ERROR).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(JoinHouseholdTestTags.ERROR)
        .assertTextEquals(composeTestRule.activity.getString(R.string.invalid_invite_code))
  }

  @Test
  fun otherFailuresShowTheGenericError() {
    val viewModel = joinViewModel(TestHouseholdRepository(IllegalStateException("offline")))
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(viewModel, onJoined = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABCDEF")
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).performClick()
    composeTestRule.waitForIdle()
    composeTestRule
        .onNodeWithTag(JoinHouseholdTestTags.ERROR)
        .assertTextEquals(composeTestRule.activity.getString(R.string.household_generic_error))
  }

  @Test
  fun offlineDisablesJoinAndExplainsWhy() {
    val repository = TestHouseholdRepository()
    showWith(mutableStateOf<SyncStatus>(SyncStatus.Offline), joinViewModel(repository))
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABCDEF")

    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.OFFLINE).assertIsDisplayed()
    composeTestRule
        .onNodeWithText(composeTestRule.activity.getString(R.string.household_offline))
        .assertIsDisplayed()
    assertEquals(0, repository.joinCalls)
  }

  @Test fun onlineEnablesJoinWithoutTheOfflineMessage() = assertJoinEnabledWhen(SyncStatus.Online)

  @Test fun syncingCountsAsOnlineAndEnablesJoin() = assertJoinEnabledWhen(SyncStatus.Syncing)

  @Test
  fun connectivityNotKnownYetIsTreatedAsOnline() {
    val viewModel = joinViewModel()
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(viewModel, onJoined = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABCDEF")

    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).assertIsEnabled()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.OFFLINE).assertDoesNotExist()
  }

  @Test
  fun anAttemptRefusedOfflineShowsNoFailureBannerAndTheMessageFollowsTheConnectivity() {
    var online = true
    val status = mutableStateOf<SyncStatus>(SyncStatus.Online)
    val viewModel =
        JoinHouseholdViewModel(
            TestHouseholdRepository(),
            TestAuthRepository(),
            HouseholdEntryGuard(isOnline = { online }))
    showWith(status, viewModel)
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABCDEF")
    online = false
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).performClick()
    composeTestRule.waitForIdle()
    status.value = SyncStatus.Offline
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.OFFLINE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.ERROR).assertDoesNotExist()

    // The connection returns: the message goes and Join can be tapped again.
    online = true
    status.value = SyncStatus.Online
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.OFFLINE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).assertIsEnabled()
  }

  private fun assertJoinEnabledWhen(status: SyncStatus) {
    showWith(mutableStateOf(status), joinViewModel())
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABCDEF")

    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.JOIN).assertIsEnabled()
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.OFFLINE).assertDoesNotExist()
  }

  private fun showWith(status: State<SyncStatus>, viewModel: JoinHouseholdViewModel) {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalSyncStatus provides status.value) {
        MaterialTheme { JoinHouseholdScreen(viewModel, onJoined = {}, onBack = {}) }
      }
    }
  }

  private fun showFullCodeAndMeasureBoxes(): List<DpRect> {
    composeTestRule.setContent {
      MaterialTheme { JoinHouseholdScreen(joinViewModel(), onJoined = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("ABC234")
    return listOf(
            JoinHouseholdTestTags.CODE_BOX_1,
            JoinHouseholdTestTags.CODE_BOX_2,
            JoinHouseholdTestTags.CODE_BOX_3,
            JoinHouseholdTestTags.CODE_BOX_4,
            JoinHouseholdTestTags.CODE_BOX_5,
            JoinHouseholdTestTags.CODE_BOX_6)
        .map {
          composeTestRule.onNodeWithTag(it, useUnmergedTree = true).getUnclippedBoundsInRoot()
        }
  }

  private fun joinViewModel(repository: TestHouseholdRepository = TestHouseholdRepository()) =
      JoinHouseholdViewModel(
          repository, TestAuthRepository(), HouseholdEntryGuard(isOnline = { true }))

  private class TestAuthRepository : AuthRepository {
    override val session: Flow<AuthSession?> =
        MutableStateFlow(AuthSession("user-1", "user@example.com"))

    override suspend fun signIn(email: String, password: String) = Unit

    override suspend fun signUp(email: String, password: String, displayName: String) = Unit

    override suspend fun signInWithGoogle(idToken: String) =
        error("Google sign-in is not used by this fake")

    override fun signOut() = Unit
  }

  private class TestHouseholdRepository(private val initialFailure: Exception? = null) :
      HouseholdRepository {
    private val delegate = InMemoryHouseholdRepository()
    var gate: CompletableDeferred<Unit>? = null
    var joinCalls = 0

    override suspend fun createHousehold(
        name: String,
        creatorId: String,
        type: FridgeType,
        operationId: String
    ) = delegate.createHousehold(name, creatorId, type, operationId)

    override suspend fun joinHousehold(inviteCode: String, userId: String): Household {
      joinCalls++
      gate?.await()
      initialFailure?.let { throw it }
      return Household(inviteCode = inviteCode, memberIds = listOf(userId))
    }

    override suspend fun leaveHousehold(userId: String) = delegate.leaveHousehold(userId)

    override suspend fun getHousehold(householdId: String) = delegate.getHousehold(householdId)

    override suspend fun getHouseholdForUser(userId: String) = delegate.getHouseholdForUser(userId)
  }
}
