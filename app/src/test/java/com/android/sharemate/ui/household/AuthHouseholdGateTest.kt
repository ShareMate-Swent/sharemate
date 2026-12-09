// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.household

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.viewmodel.compose.viewModel
import com.android.sharemate.R
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.auth.AuthSession
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.household.HouseholdEntryGuard
import com.android.sharemate.model.household.HouseholdRepository
import com.android.sharemate.model.household.InMemoryDeletedHouseholdStore
import com.android.sharemate.model.household.InMemoryHouseholdRepository
import com.android.sharemate.model.profile.InMemoryUserProfileRepository
import com.android.sharemate.model.profile.ProfilePhotoRepository
import com.android.sharemate.ui.auth.AUTH_PSEUDO_TEST_TAG
import com.android.sharemate.ui.auth.AuthTestTags
import com.android.sharemate.ui.auth.AuthViewModel
import com.android.sharemate.ui.profile.ProfilePhotoStepTestTags
import com.android.sharemate.ui.theme.ShareMateTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class AuthHouseholdGateTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val auth = SessionRepository()
  private val households = MembershipRepository()
  private val deletedHouseholds = InMemoryDeletedHouseholdStore()
  private val profiles = InMemoryUserProfileRepository()
  private val profilePhotos =
      object : ProfilePhotoRepository {
        override suspend fun upload(expectedUid: String, source: java.io.File) = Result.success("")
      }

  @Test
  fun newSignupRequiresHouseholdAndConfirmedCreationSurvivesActivityRecreation() {
    auth.session.value = null
    val content: @Composable () -> Unit = { GateContent() }
    compose.setContent(content)
    signUpThroughForm()
    compose.onNodeWithTag(ProfilePhotoStepTestTags.SKIP).performClick()
    compose.onNodeWithTag("private_app").assertDoesNotExist()
    startCreation()
    compose.onNodeWithText("ABC123").assertIsDisplayed()
    compose.activityRule.scenario.recreate()
    compose.activityRule.scenario.onActivity {
      it.setContent(content = content)
      it.window.decorView.requestLayout()
    }
    compose.waitForIdle()
    compose.onNodeWithText("ABC123").assertIsDisplayed()
    compose.onNodeWithTag(CreateHouseholdTestTags.NAME).assertDoesNotExist()
    compose.onNodeWithTag(CreateHouseholdTestTags.CONTINUE).performClick()
    compose.onNodeWithTag("private_app").assertIsDisplayed()
    assertEquals(listOf("student", "student"), households.lookups)
  }

  @Test
  fun failedCreationRestoresOperationAfterViewModelStoreIsLost() {
    households.creationFailure = IllegalStateException("lost acknowledgement")
    val content: @Composable () -> Unit = { GateContent() }
    compose.setContent(content)
    startCreation()
    compose.onNodeWithTag(CreateHouseholdTestTags.CREATE).assertIsEnabled()
    compose.runOnUiThread { compose.activity.viewModelStore.clear() }
    compose.activityRule.scenario.recreate()
    compose.activityRule.scenario.onActivity {
      it.setContent(content = content)
      it.window.decorView.requestLayout()
    }
    compose.waitForIdle()
    compose
        .onNodeWithTag(CreateHouseholdTestTags.NAME)
        .assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText, AnnotatedString("Our home")))
        .assertIsNotEnabled()
    compose.runOnIdle { households.creationFailure = null }
    compose.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
    compose.onNodeWithText("ABC123").assertIsDisplayed()
    assertEquals(2, households.creationOperations.size)
    assertEquals(1, households.creationOperations.distinct().size)
  }

  @Test
  fun systemBackWaitsForCreationAndThenRefreshesMembership() {
    val pending = CompletableDeferred<Unit>()
    households.creationPending = pending
    compose.setContent { GateContent() }
    startCreation()
    compose.onNodeWithTag(CreateHouseholdTestTags.LOADING).assertExists()
    compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    compose.onNodeWithTag(CreateHouseholdTestTags.NAME).assertExists()
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertDoesNotExist()
    compose.runOnIdle { pending.complete(Unit) }
    compose.onNodeWithText("ABC123").assertIsDisplayed()
    compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    compose.onNodeWithTag("private_app").assertIsDisplayed()
    compose.onNodeWithTag(CreateHouseholdTestTags.CONTINUE).assertDoesNotExist()
    assertEquals(listOf("student", "student"), households.lookups)
  }

  @Test
  fun joinBackReturnsToChoiceAndSuccessfulJoinRefreshesMembership() {
    compose.setContent { GateContent() }
    compose.onNodeWithTag(HouseholdChoiceTestTags.JOIN).performClick()
    compose.onNodeWithTag(JoinHouseholdTestTags.BACK).performClick()
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertIsDisplayed()
    compose.onNodeWithTag(HouseholdChoiceTestTags.JOIN).performClick()
    compose.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("JOIN12")
    compose.onNodeWithTag(JoinHouseholdTestTags.JOIN).performClick()
    compose.onNodeWithTag(JoinHouseholdTestTags.CONTINUE).performClick()
    compose.onNodeWithTag("private_app").assertIsDisplayed()
    compose.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).assertDoesNotExist()
    assertEquals(listOf("student", "student", "student"), households.lookups)
  }

  @Test
  fun emailSignUpShowsThePhotoStepAcrossRecreationAndSkipLeavesIt() {
    auth.session.value = null
    val content: @Composable () -> Unit = { GateContent() }
    compose.setContent(content)
    signUpThroughForm()
    compose.onNodeWithTag(ProfilePhotoStepTestTags.SCREEN).assertIsDisplayed()
    compose.activityRule.scenario.recreate()
    compose.activityRule.scenario.onActivity { it.setContent(content = content) }
    compose.onNodeWithTag(ProfilePhotoStepTestTags.SCREEN).assertIsDisplayed()
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertDoesNotExist()
    compose.onNodeWithTag(ProfilePhotoStepTestTags.SKIP).performClick()
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertIsDisplayed()
    compose.onNodeWithTag(ProfilePhotoStepTestTags.SCREEN).assertDoesNotExist()
  }

  @Test
  fun emailSignInGoesStraightToTheHouseholdGate() {
    auth.session.value = null
    compose.setContent { GateContent() }
    compose.onNodeWithTag(AuthTestTags.WELCOME_LOGIN).performScrollTo().performClick()
    compose.onNodeWithTag(AuthTestTags.EMAIL).performTextInput("student@example.org")
    compose.onNodeWithTag(AuthTestTags.PASSWORD).performTextInput("secret")
    compose.onNodeWithTag(AuthTestTags.SUBMIT).performScrollTo().performClick()
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertIsDisplayed()
    compose.onNodeWithTag(ProfilePhotoStepTestTags.SCREEN).assertDoesNotExist()
  }

  private fun signUpThroughForm() {
    compose.onNodeWithTag(AuthTestTags.WELCOME_SIGNUP).performScrollTo().performClick()
    compose.onNodeWithTag(AuthTestTags.EMAIL).performTextInput("student@example.org")
    compose.onNodeWithTag(AUTH_PSEUDO_TEST_TAG).performScrollTo().performTextInput("Student")
    compose.onNodeWithTag(AuthTestTags.PASSWORD).performTextInput("secret")
    compose
        .onNodeWithTag(AuthTestTags.CONFIRM_PASSWORD)
        .performScrollTo()
        .performTextInput("secret")
    compose.onNodeWithTag(AuthTestTags.SUBMIT).performScrollTo().performClick()
  }

  private fun startCreation() {
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).performClick()
    compose.onNodeWithTag(CreateHouseholdTestTags.NAME).performTextInput("Our home")
    compose.onNodeWithTag(CreateHouseholdTestTags.CREATE).performClick()
  }

  @Test
  fun leavingReturnsToTheChoiceAndJoiningAgainShowsTheNewHousehold() {
    households.memberships["student"] = Household(id = "old-home")
    compose.setContent { GateContent() }
    compose.onNodeWithTag("private_app_household").assertTextEquals("old-home")
    compose.onNodeWithTag("private_app_user").assertTextEquals("student")

    compose.onNodeWithTag("private_app_leave").performClick()

    compose.onNodeWithTag("private_app").assertDoesNotExist()
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertIsDisplayed()

    compose.onNodeWithTag(HouseholdChoiceTestTags.JOIN).performClick()
    compose.onNodeWithTag(JoinHouseholdTestTags.CODE_INPUT).performTextInput("JOIN12")
    compose.onNodeWithTag(JoinHouseholdTestTags.JOIN).performClick()
    compose.onNodeWithTag(JoinHouseholdTestTags.CONTINUE).performClick()

    compose.onNodeWithTag("private_app_household").assertTextEquals("joined-home")
    compose.onNodeWithTag(HouseholdChoiceTestTags.JOIN).assertDoesNotExist()
  }

  @Test
  fun aDeletedHouseholdIsNotReopenedWhenTheLookupStillReturnsItFromTheCache() {
    households.memberships["student"] = Household(id = "old-home")
    compose.setContent { GateContent() }
    compose.onNodeWithTag("private_app_household").assertTextEquals("old-home")

    // The membership is left in place: the lookup keeps answering with the deleted household.
    compose.onNodeWithTag("private_app_deleted").performClick()

    compose.onNodeWithTag("private_app").assertDoesNotExist()
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertIsDisplayed()
    assertEquals(listOf("student", "student"), households.lookups)
  }

  @Test
  fun aHouseholdDeletedBeforeAnOfflineRestartStaysOnTheHouseholdChoice() {
    // The server deleted the household and the app was closed. Started again offline, the lookup
    // still returns it from the cache, but the device remembers the deletion.
    households.memberships["student"] = Household(id = "old-home")
    runBlocking { deletedHouseholds.markDeleted("student", "old-home") }

    compose.setContent { GateContent() }

    compose.onNodeWithTag("private_app").assertDoesNotExist()
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertIsDisplayed()
  }

  @Test
  fun retryAndAccountChangeCancelOldLookupWithoutRevealingOldHousehold() {
    households.failure = IllegalStateException("Offline")
    compose.setContent { GateContent() }
    compose.onNodeWithTag("private_app").assertDoesNotExist()
    compose
        .onNodeWithText(compose.activity.getString(R.string.household_generic_error))
        .assertIsDisplayed()
    val pending = CompletableDeferred<Unit>()
    compose.runOnIdle {
      households.failure = null
      households.pending["student"] = pending
    }
    compose.onNodeWithTag(HouseholdGateTestTags.RETRY).performClick()
    compose.onNodeWithTag(HouseholdGateTestTags.LOADING).assertExists()
    compose.onNodeWithTag("private_app").assertDoesNotExist()
    compose.runOnIdle { auth.session.value = AuthSession("other-user", "other@example.org") }
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertIsDisplayed()
    compose.runOnIdle {
      assertEquals(listOf("student"), households.cancelled)
      households.memberships["student"] = Household(id = "old-home")
      pending.complete(Unit)
    }
    compose.onNodeWithTag("private_app").assertDoesNotExist()
    compose.onNodeWithTag(HouseholdChoiceTestTags.JOIN).assertIsDisplayed()
    assertEquals(listOf("student", "student", "other-user"), households.lookups)
    compose.onNodeWithTag(HouseholdGateTestTags.SIGN_OUT).performClick()
    compose.onNodeWithTag(AuthTestTags.WELCOME).assertExists()
    compose.onNodeWithTag(HouseholdChoiceTestTags.CREATE).assertDoesNotExist()
  }

  @Composable
  private fun GateContent() {
    val authViewModel: AuthViewModel = viewModel { AuthViewModel(auth) }
    ShareMateTheme {
      AuthHouseholdGate(
          authViewModel,
          auth,
          households,
          profiles,
          profilePhotos,
          deletedHouseholds,
          HouseholdEntryGuard(isOnline = { true }),
          googleTokenProvider = { null }) {
              session,
              household,
              onMembershipChanged,
              onHouseholdDeleted ->
            Text("Private application", Modifier.testTag("private_app"))
            Text(household.id, Modifier.testTag("private_app_household"))
            Text(session.uid, Modifier.testTag("private_app_user"))
            TextButton(
                onClick = {
                  households.memberships.remove("student")
                  onMembershipChanged()
                },
                modifier = Modifier.testTag("private_app_leave")) {
                  Text("Leave")
                }
            // The server confirmed the deletion, but a lookup can still return the cached
            // household.
            TextButton(
                onClick = { onHouseholdDeleted(household.id) },
                modifier = Modifier.testTag("private_app_deleted")) {
                  Text("Deleted")
                }
          }
    }
  }

  private class SessionRepository : AuthRepository {
    override val session =
        MutableStateFlow<AuthSession?>(AuthSession("student", "student@example.org"))

    override suspend fun signIn(email: String, password: String) {
      session.value = AuthSession("student", email)
    }

    override suspend fun signUp(email: String, password: String, displayName: String) =
        signIn(email, password)

    override suspend fun signInWithGoogle(idToken: String) =
        error("Google sign-in is not used by this fake")

    override fun signOut() {
      session.value = null
    }
  }

  private class MembershipRepository : HouseholdRepository by InMemoryHouseholdRepository() {
    val lookups = mutableListOf<String>()
    val cancelled = mutableListOf<String>()
    val memberships = mutableMapOf<String, Household>()
    val pending = mutableMapOf<String, CompletableDeferred<Unit>>()
    var failure: Exception? = null
    var creationPending: CompletableDeferred<Unit>? = null
    var creationFailure: Exception? = null
    val creationOperations = mutableListOf<String>()

    override suspend fun getHouseholdForUser(userId: String): Household? {
      lookups.add(userId)
      try {
        pending[userId]?.await()
        failure?.let { throw it }
        return memberships[userId]
      } catch (cancelled: CancellationException) {
        this.cancelled.add(userId)
        throw cancelled
      }
    }

    override suspend fun createHousehold(
        name: String,
        creatorId: String,
        type: FridgeType,
        operationId: String
    ): Household {
      creationOperations += operationId
      creationPending?.await()
      creationFailure?.let { throw it }
      return Household(
              id = "created-home",
              name = name,
              inviteCode = "ABC123",
              memberIds = listOf(creatorId),
              type = type)
          .also { memberships[creatorId] = it }
    }

    override suspend fun joinHousehold(inviteCode: String, userId: String): Household =
        Household(id = "joined-home", inviteCode = inviteCode, memberIds = listOf(userId)).also {
          memberships[userId] = it
        }
  }
}
