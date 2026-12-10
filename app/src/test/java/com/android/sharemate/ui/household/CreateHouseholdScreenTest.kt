// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex
package com.android.sharemate.ui.household

import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CreateHouseholdScreenTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun validNameDisplaysCodeAndButtonsWork() {
    val repository = TestHouseholdRepository()
    val viewModel = createViewModel(repository)
    var back = 0
    var continueCount = 0
    composeTestRule.setContent {
      MaterialTheme {
        CreateHouseholdScreen(
            viewModel,
            onContinue = { continueCount++ },
            onBack = { back++ },
        )
      }
    }
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.BACK).performClick()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_SHARED).assertIsSelected()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE).assertIsNotSelected()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("ABC123").assertIsDisplayed()
    // The confirmation has no back arrow: the household already exists at this point.
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.BACK).assertDoesNotExist()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CONTINUE).performClick()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.COPY_INVITE_CODE).performClick()
    assertEquals(1, continueCount)
    assertEquals(1, back)
    val clipboard =
        composeTestRule.activity.getSystemService(Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
    assertEquals("ABC123", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
  }

  @Test
  fun switchingPrivateBackToSharedUpdatesBothChoicesAndSubmitsShared() {
    val repository = TestHouseholdRepository()
    composeTestRule.setContent {
      MaterialTheme {
        CreateHouseholdScreen(createViewModel(repository), onContinue = {}, onBack = {})
      }
    }
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_SHARED).assertIsSelected()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE).assertIsNotSelected()
    composeTestRule
        .onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE)
        .performClick()
        .assertIsSelected()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_SHARED).assertIsNotSelected()
    composeTestRule
        .onNodeWithTag(CreateHouseholdTestTags.TYPE_SHARED)
        .performClick()
        .assertIsSelected()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE).assertIsNotSelected()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.waitForIdle()

    assertEquals(listOf(FridgeType.SHARED), repository.createdTypes)
    composeTestRule.onNodeWithText("ABC123").assertIsDisplayed()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.COPY_INVITE_CODE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.SHARE_INVITE_CODE).assertIsDisplayed()
  }

  @Test
  fun blankNameDisablesCreate() {
    composeTestRule.setContent {
      MaterialTheme { CreateHouseholdScreen(createViewModel(), onContinue = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).assertIsNotEnabled()
  }

  @Test
  fun compactHeightAllowsScrollingToSelectTypeAndCreate() {
    val viewModel = createViewModel()
    composeTestRule.setContent {
      MaterialTheme {
        Box(Modifier.height(320.dp)) {
          CreateHouseholdScreen(viewModel, onContinue = {}, onBack = {})
        }
      }
    }
    composeTestRule
        .onNodeWithTag(CreateHouseholdTestTags.NAME)
        .performScrollTo()
        .performTextInput("My fridge")
    composeTestRule
        .onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE)
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    composeTestRule
        .onNodeWithTag(CreateHouseholdTestTags.CREATE)
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    composeTestRule.waitForIdle()

    assertEquals(FridgeType.PRIVATE, viewModel.state.value.type)
    assertEquals("", viewModel.state.value.inviteCode)
  }

  @Test
  fun loadingIndicatorIsShownWhileCreating() {
    val repository = TestHouseholdRepository()
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    val viewModel = createViewModel(repository)
    composeTestRule.setContent {
      MaterialTheme { CreateHouseholdScreen(viewModel, onContinue = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.LOADING).assertIsDisplayed()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_SHARED).assertIsNotEnabled()
    gate.complete(Unit)
  }

  @Test
  fun selectingPrivateShowsPrivateConfirmationWithoutInviteActions() {
    var continued = 0
    composeTestRule.setContent {
      MaterialTheme {
        CreateHouseholdScreen(createViewModel(), onContinue = { continued++ }, onBack = {})
      }
    }
    composeTestRule
        .onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE)
        .performClick()
        .assertIsSelected()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_SHARED).assertIsNotSelected()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("My fridge")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.waitForIdle()

    composeTestRule
        .onNodeWithText(composeTestRule.activity.getString(R.string.private_fridge_ready_title))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(
            composeTestRule.activity.getString(R.string.fridge_type_private),
            useUnmergedTree = true)
        .assertIsDisplayed()
    composeTestRule.onNodeWithText("ABC123").assertDoesNotExist()
    composeTestRule
        .onNodeWithText(composeTestRule.activity.getString(R.string.fridge_type_private))
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.COPY_INVITE_CODE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.SHARE_INVITE_CODE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CONTINUE).performClick()
    assertEquals(1, continued)
  }

  @Test
  fun failureCanBeRetriedSuccessfully() {
    val repository = TestHouseholdRepository(IllegalStateException("failure"))
    val viewModel = createViewModel(repository)
    val recoveryHint = "Go back to change the name or fridge type."
    var back = 0
    composeTestRule.setContent {
      MaterialTheme { CreateHouseholdScreen(viewModel, onContinue = {}, onBack = { back++ }) }
    }
    composeTestRule.onNodeWithText(recoveryHint).assertDoesNotExist()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.ERROR).assertIsDisplayed()
    composeTestRule.onNodeWithText(recoveryHint).performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_SHARED).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.BACK).performScrollTo().performClick()
    assertEquals(1, back)
    repository.failure = null
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("ABC123").assertIsDisplayed()
    composeTestRule.onNodeWithText(recoveryHint).assertDoesNotExist()
  }

  @Test
  fun noSessionKeepsFormEditableWithoutCreationRecoveryHint() {
    val viewModel =
        CreateHouseholdViewModel(
            TestHouseholdRepository(),
            TestAuthRepository(null),
            HouseholdEntryGuard(isOnline = { true }))
    composeTestRule.setContent {
      MaterialTheme { CreateHouseholdScreen(viewModel, onContinue = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.ERROR).assertIsDisplayed()
    composeTestRule
        .onNodeWithText(
            composeTestRule.activity.getString(R.string.create_household_change_request_hint))
        .assertDoesNotExist()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).assertIsEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE).assertIsEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_SHARED).assertIsEnabled()
  }

  @Test
  fun readyViewShowsTheSecondStepAndTheHouseholdNameOnTheCode() {
    val viewModel = createViewModel()
    composeTestRule.setContent {
      MaterialTheme { CreateHouseholdScreen(viewModel, onContinue = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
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
        .onNodeWithText(activity.getString(R.string.household_invite_code_label, "Kitchen"))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(activity.getString(R.string.fridge_type_shared))
        .assertIsDisplayed()
  }

  @Test
  fun formShowsTheSecondStep() {
    val viewModel = createViewModel()
    composeTestRule.setContent {
      MaterialTheme { CreateHouseholdScreen(viewModel, onContinue = {}, onBack = {}) }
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
  fun theReadyViewIsTheLastOnboardingStepSoNoStepIsPromisedThatNeverComes() {
    assertEquals(HouseholdLayout.ONBOARDING_STEP_COUNT, HouseholdLayout.READY_STEP)
    assertEquals(HouseholdLayout.READY_STEP - 1, HouseholdLayout.FORM_STEP)
    assertEquals(HouseholdLayout.FORM_STEP - 1, HouseholdLayout.CHOICE_STEP)
  }

  @Test
  fun readyViewScrollsSoGoToMyFridgeStaysReachableOnASmallScreen() {
    val viewModel = createViewModel()
    var continueCount = 0
    composeTestRule.setContent {
      MaterialTheme {
        Box(Modifier.height(240.dp)) {
          CreateHouseholdScreen(viewModel, onContinue = { continueCount++ }, onBack = {})
        }
      }
    }
    composeTestRule
        .onNodeWithTag(CreateHouseholdTestTags.NAME)
        .performScrollTo()
        .performTextInput("Kitchen")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performScrollTo().performClick()
    composeTestRule.waitForIdle()

    composeTestRule
        .onNodeWithTag(CreateHouseholdTestTags.CONTINUE)
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    assertEquals(1, continueCount)
  }

  @Test
  fun shareOpensChooserWithInviteCode() {
    composeTestRule.setContent {
      MaterialTheme { CreateHouseholdScreen(createViewModel(), onContinue = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.SHARE_INVITE_CODE).performClick()

    val chooser = shadowOf(composeTestRule.activity).nextStartedActivity
    assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
    assertEquals(Intent.ACTION_SEND, send?.action)
    assertEquals("text/plain", send?.type)
    assertEquals("ABC123", send?.getStringExtra(Intent.EXTRA_TEXT))
  }

  @Test
  fun offlineDisablesCreateAndExplainsWhy() {
    val repository = TestHouseholdRepository()
    showWith(SyncStatus.Offline, createViewModel(repository))
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")

    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.OFFLINE).assertIsDisplayed()
    composeTestRule
        .onNodeWithText(composeTestRule.activity.getString(R.string.household_offline))
        .assertIsDisplayed()
    assertEquals(0, repository.createdTypes.size)
  }

  @Test
  fun onlineEnablesCreateWithoutTheOfflineMessage() = assertCreateEnabledWhen(SyncStatus.Online)

  @Test fun syncingCountsAsOnlineAndEnablesCreate() = assertCreateEnabledWhen(SyncStatus.Syncing)

  private fun assertCreateEnabledWhen(status: SyncStatus) {
    showWith(status, createViewModel())
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")

    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).assertIsEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.OFFLINE).assertDoesNotExist()
  }

  @Test
  fun connectivityNotKnownYetIsTreatedAsOnline() {
    val viewModel = createViewModel()
    composeTestRule.setContent {
      MaterialTheme { CreateHouseholdScreen(viewModel, onContinue = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")

    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).assertIsEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.OFFLINE).assertDoesNotExist()
  }

  @Test
  fun anAttemptRefusedOfflineLeavesTheFormEditableAndTheMessageFollowsTheConnectivity() {
    var online = true
    val status = mutableStateOf<SyncStatus>(SyncStatus.Online)
    val viewModel =
        CreateHouseholdViewModel(
            TestHouseholdRepository(),
            TestAuthRepository(),
            HouseholdEntryGuard(isOnline = { online }))
    showWith(status, viewModel)
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")
    online = false
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.waitForIdle()
    status.value = SyncStatus.Offline
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.OFFLINE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.ERROR).assertDoesNotExist()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).assertIsEnabled()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.TYPE_PRIVATE).assertIsEnabled()
    assertChangeRequestHintIsShown(false)

    // The connection returns: the message goes, although the failure state is still there.
    online = true
    status.value = SyncStatus.Online
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.OFFLINE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).assertIsEnabled()
  }

  @Test
  fun offlineAfterAnUnknownOutcomeStillExplainsWhyTheFieldsAreLocked() {
    var online = true
    val status = mutableStateOf<SyncStatus>(SyncStatus.Online)
    val repository = TestHouseholdRepository(failure = IllegalStateException("lost"))
    val viewModel =
        CreateHouseholdViewModel(
            repository, TestAuthRepository(), HouseholdEntryGuard(isOnline = { online }))
    showWith(status, viewModel)
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Kitchen")
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.ERROR).assertIsDisplayed()

    online = false
    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(CreateHouseholdTestTags.NAME).assertIsNotEnabled()
    assertChangeRequestHintIsShown(true)
    assertEquals(1, repository.createdTypes.size)
  }

  private fun assertChangeRequestHintIsShown(shown: Boolean) {
    val hint =
        composeTestRule.onNodeWithText(
            composeTestRule.activity.getString(R.string.create_household_change_request_hint))
    if (shown) hint.assertIsDisplayed() else hint.assertDoesNotExist()
  }

  private fun showWith(status: SyncStatus, viewModel: CreateHouseholdViewModel) =
      showWith(mutableStateOf(status), viewModel)

  private fun showWith(status: State<SyncStatus>, viewModel: CreateHouseholdViewModel) {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalSyncStatus provides status.value) {
        MaterialTheme { CreateHouseholdScreen(viewModel, onContinue = {}, onBack = {}) }
      }
    }
  }

  private fun createViewModel(repository: TestHouseholdRepository = TestHouseholdRepository()) =
      CreateHouseholdViewModel(
          repository, TestAuthRepository(), HouseholdEntryGuard(isOnline = { true }))

  private class TestAuthRepository(
      session: AuthSession? = AuthSession("user-1", "user@example.com")
  ) : AuthRepository {
    override val session: Flow<AuthSession?> = MutableStateFlow(session)

    override suspend fun signIn(email: String, password: String) = Unit

    override suspend fun signUp(email: String, password: String, displayName: String) = Unit

    override suspend fun signInWithGoogle(idToken: String) =
        error("Google sign-in is not used by this fake")

    override fun signOut() = Unit
  }

  private class TestHouseholdRepository(var failure: Exception? = null) : HouseholdRepository {
    private val delegate = InMemoryHouseholdRepository()
    var gate: CompletableDeferred<Unit>? = null
    val createdTypes = mutableListOf<FridgeType>()

    override suspend fun createHousehold(
        name: String,
        creatorId: String,
        type: FridgeType,
        operationId: String
    ): Household {
      createdTypes += type
      gate?.await()
      failure?.let { throw it }
      return Household(
          name = name,
          inviteCode = if (type == FridgeType.SHARED) "ABC123" else "",
          createdBy = creatorId,
          type = type)
    }

    override suspend fun joinHousehold(inviteCode: String, userId: String) =
        delegate.joinHousehold(inviteCode, userId)

    override suspend fun leaveHousehold(userId: String) = delegate.leaveHousehold(userId)

    override suspend fun getHousehold(householdId: String) = delegate.getHousehold(householdId)

    override suspend fun getHouseholdForUser(userId: String) = delegate.getHouseholdForUser(userId)
  }
}
