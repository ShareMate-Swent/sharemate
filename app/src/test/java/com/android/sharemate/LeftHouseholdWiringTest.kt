// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.ViewModelStoreOwner
import com.android.sharemate.resources.C
import com.android.sharemate.ui.household.HouseholdGateTestTags
import com.android.sharemate.ui.household.HouseholdGateViewModel
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Checks, in the real activity, that a household the user left is never reopened by a lookup the
 * local cache answers, and that the memory of the left households survives a rotation (#691).
 */
@RunWith(RobolectricTestRunner::class)
class LeftHouseholdWiringTest {
  @get:Rule(order = 0)
  val firebase = FirebaseAuthTestRule(startSignedIn = true, pendingHouseholdLookup = true)
  @get:Rule(order = 1) val compose = createAndroidComposeRule<ImmediateStoreMainActivity>()

  private val application
    get() = RuntimeEnvironment.getApplication() as ShareMateApplication

  @Test
  fun cacheAnswerReturningALeftHouseholdShowsOnboarding() {
    application.leftHouseholds.remember(USER, HOME)

    compose.runOnIdle { firebase.resolveInitialHousehold(HOME, fromCache = true) }

    compose.waitUntil(WAIT_MS) { signOutShown() }
    compose.onNodeWithTag(C.Tag.fridge_screen_container).assertDoesNotExist()
  }

  @Test
  fun serverAnswerReturningALeftHouseholdShowsTheFridge() {
    application.leftHouseholds.remember(USER, HOME)

    compose.runOnIdle { firebase.resolveInitialHousehold(HOME, fromCache = false) }

    compose.waitUntil(WAIT_MS) { fridgeShown() }
  }

  @Test
  fun aLeaveRecordedAfterARotationHidesTheHouseholdInTheRetainedGate() {
    compose.runOnIdle { firebase.resolveInitialHousehold(HOME) }
    compose.waitUntil(WAIT_MS) { fridgeShown() }
    compose.activityRule.scenario.recreate()
    compose.waitUntil(WAIT_MS) { fridgeShown() }

    compose.runOnIdle {
      // The new activity's leave action records here; the gate still holds the old repository.
      application.leftHouseholds.remember(USER, HOME)
      firebase.setHousehold(USER, HOME, fromCache = true)
      gateViewModel().refresh()
    }

    compose.waitUntil(WAIT_MS) { signOutShown() }
    compose.onNodeWithTag(C.Tag.fridge_screen_container).assertDoesNotExist()
  }

  @Test
  fun theMemoryIsTheSameBeforeAndAfterARotation() {
    val before = application.leftHouseholds

    compose.activityRule.scenario.recreate()

    assertSame(before, application.leftHouseholds)
  }

  private fun signOutShown() =
      compose.onAllNodesWithTag(HouseholdGateTestTags.SIGN_OUT).fetchSemanticsNodes().isNotEmpty()

  private fun fridgeShown() =
      compose.onAllNodesWithTag(C.Tag.fridge_type).fetchSemanticsNodes().isNotEmpty()

  private fun gateViewModel(): HouseholdGateViewModel {
    val activityStore = compose.activity.viewModelStore
    val householdStore =
        activityStore
            .keys()
            .mapNotNull { activityStore[it] }
            .filterIsInstance<ViewModelStoreOwner>()
            .single()
            .viewModelStore
    return householdStore
        .keys()
        .mapNotNull { householdStore[it] }
        .filterIsInstance<HouseholdGateViewModel>()
        .single()
  }

  private companion object {
    const val USER = "trusted-student-id"
    const val HOME = "student-home"
    const val WAIT_MS = 5_000L
  }
}
