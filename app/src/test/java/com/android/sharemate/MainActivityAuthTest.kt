// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import com.android.sharemate.model.finance.ManualDebtFeedback
import com.android.sharemate.resources.C
import com.android.sharemate.ui.auth.AuthTestTags
import com.android.sharemate.ui.finance.formatFinanceAmount
import com.android.sharemate.ui.navigation.NavigationTestTags
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowToast

/** Exercises the real activity, repository, ViewModel and gate without contacting Firebase. */
@RunWith(RobolectricTestRunner::class)
class MainActivityAuthTest {
  @get:Rule(order = 0) val firebase = FirebaseAuthTestRule()
  @get:Rule(order = 1) val compose = createAndroidComposeRule<ImmediateStoreMainActivity>()

  @Test
  fun loginRevealsApplicationAndSignoutReturnsToWelcome() {
    compose.onNodeWithTag(AuthTestTags.WELCOME).assertIsDisplayed()
    compose.onNodeWithTag(NavigationTestTags.FRIDGE_TAB).assertDoesNotExist()
    compose.onNodeWithTag(AuthTestTags.WELCOME_LOGIN).performScrollTo().performClick()
    compose.onNodeWithTag(AuthTestTags.EMAIL).performTextInput("student@example.org")
    compose.onNodeWithTag(AuthTestTags.PASSWORD).performTextInput("secret")
    compose.onNodeWithTag(AuthTestTags.SUBMIT).performScrollTo().performClick()
    val fridgeTab = compose.onNodeWithTag(NavigationTestTags.FRIDGE_TAB)
    compose.waitUntil(5_000) { fridgeTab.isDisplayed() }
    fridgeTab.assertIsSelected()
    compose
        .onNodeWithTag(C.Tag.fridge_title)
        .assertIsDisplayed()
        .assertTextEquals(compose.activity.getString(R.string.fridge_title))
    compose.onNodeWithText(compose.activity.getString(R.string.fridge_empty)).assertIsDisplayed()
    compose.onNodeWithTag(NavigationTestTags.ADD_BUTTON).assertIsEnabled()
    assertEquals(listOf("student-home"), firebase.observedHouseholds)
    compose.onNodeWithTag(AuthTestTags.SUBMIT).assertDoesNotExist()
    verify(firebase.auth).signInWithEmailAndPassword("student@example.org", "secret")
    compose.onNodeWithTag(NavigationTestTags.PROFILE_ENTRY).performClick()
    compose.onNodeWithText(compose.activity.getString(R.string.auth_sign_out)).performClick()
    // Signing out also purges the account's photo cache off the main thread.
    awaitDisplayed(AuthTestTags.WELCOME)
    compose.onNodeWithTag(NavigationTestTags.FRIDGE_TAB).assertDoesNotExist()
    compose.onNodeWithTag(AuthTestTags.WELCOME).assertIsDisplayed()
    verify(firebase.pushTokenDocument()).delete()
    verify(firebase.auth).signOut()
    compose.waitUntil { firebase.removedListeners == listOf("student-home") }
  }

  @Test
  fun sessionWithoutEmailUsesDefaultActivitySenderName() {
    firebase.setSession("trusted-student-id", email = null)

    // This rule resolves the household lookup immediately after the session changes.
    awaitDisplayed(NavigationTestTags.FRIDGE_TAB)
    awaitDisplayed(C.Tag.fridge_empty)
    compose.onNodeWithTag(NavigationTestTags.FRIDGE_TAB).assertIsDisplayed()
    compose.onNodeWithTag(C.Tag.fridge_title).assertIsDisplayed()
  }

  @Test
  fun debtSyncOutcomesReachTheSignedInMemberOnceOutsideBalances() = runTest {
    val debtor = "trusted-student-id"
    val scenario = compose.activityRule.scenario
    scenario.moveToState(Lifecycle.State.STARTED)
    firebase.setSession(debtor)
    val activity = compose.activity
    var now = System.currentTimeMillis()
    val feedback = ManualDebtFeedback(activity) { now }
    val initialToasts = ShadowToast.shownToastCount()
    val amount = 1250L
    val creditor = "Inge"
    feedback.publish(UUID.randomUUID(), debtor, creditor, amount, succeeded = false)
    feedback.publish(UUID.randomUUID(), "other-account", creditor, amount, succeeded = true)
    assertEquals(initialToasts, ShadowToast.shownToastCount())

    scenario.moveToState(Lifecycle.State.RESUMED)
    val failure =
        activity.getString(
            R.string.manual_debt_failed,
            creditor,
            formatFinanceAmount(amount, activity.resources.configuration.locales[0]))
    awaitToast(failure)
    feedback.publish(UUID.randomUUID(), debtor, creditor, amount, succeeded = true)
    awaitToast(activity.getString(R.string.manual_debt_recorded))
    scenario.recreate()
    awaitDisplayed(NavigationTestTags.FRIDGE_TAB)
    assertEquals(initialToasts + 2, ShadowToast.shownToastCount())
    assertTrue(feedback.observe(debtor).first().isEmpty())
    assertEquals(1, feedback.observe("other-account").first().size)
    now += java.util.concurrent.TimeUnit.HOURS.toMillis(25)
    assertTrue(feedback.observe("other-account").first().isEmpty())
  }

  private fun awaitToast(message: String) {
    // Toast delivery resumes on the Android main looper after reading the inbox on IO.
    compose.waitUntil(5_000) { compose.runOnIdle { ShadowToast.getTextOfLatestToast() == message } }
  }

  private fun awaitDisplayed(tag: String) {
    compose.waitUntil(timeoutMillis = 5_000) { compose.onNodeWithTag(tag).isDisplayed() }
  }
}
