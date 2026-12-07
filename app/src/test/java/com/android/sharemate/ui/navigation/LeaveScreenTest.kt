// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The back arrow of every screen, through [leave], in the graph of a shared fridge. */
@RunWith(RobolectricTestRunner::class)
class LeaveScreenTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var nav: NavHostController

  @Before
  fun setNavHost() {
    compose.setContent {
      nav = rememberNavController()
      NavHost(nav, startDestination = AppRoutes.FridgeTab) { testAppGraph() }
    }
  }

  /** Opens [screen] with nothing below it, as a link to it would. */
  private fun openAlone(screen: Any) {
    compose.runOnIdle { nav.navigate(screen) { popUpTo(nav.graph.id) { inclusive = true } } }
    compose.runOnIdle {
      assertTrue(nav.isOn(screen))
      assertNull(nav.previousBackStackEntry)
    }
  }

  /** Taps the back arrow of [screen] twice, then checks that [parent] is open and alone. */
  private fun assertLeavesTo(screen: Any, parent: Any) {
    compose.runOnIdle {
      nav.leave(screen)
      nav.leave(screen)
    }
    compose.runOnIdle {
      assertTrue(nav.isOn(parent))
      assertNull(nav.previousBackStackEntry)
    }
  }

  @Test
  fun balancesOpenedAloneGoesBackToReceipts() {
    openAlone(AppRoutes.Balances)
    assertLeavesTo(AppRoutes.Balances, AppRoutes.Receipts)
    assertTrue(TopLevelDestination.RECEIPTS.isSelected(nav.currentDestination))
  }

  @Test
  fun incidentReportOpenedAloneGoesBackToTheChat() {
    openAlone(AppRoutes.IncidentReport)
    assertLeavesTo(AppRoutes.IncidentReport, AppRoutes.Chat)
  }

  @Test
  fun settingsPagesOpenedAloneGoBackToSettings() {
    for (page in
        listOf(AppRoutes.HouseholdMembers, AppRoutes.NotificationSettings, AppRoutes.EditProfile)) {
      openAlone(page)
      assertLeavesTo(page, AppRoutes.Settings)
    }
  }

  @Test
  fun aTabOpenedAloneGoesBackToTheFridge() {
    openAlone(AppRoutes.Receipts)
    assertLeavesTo(AppRoutes.Receipts, AppRoutes.Fridge)
  }

  @Test
  fun aScreenOpenedFromItsTabGoesBackToTheScreenBelow() {
    compose.runOnIdle { nav.navigate(AppRoutes.Settings) }
    compose.runOnIdle { nav.navigate(AppRoutes.HouseholdMembers) }
    compose.runOnIdle {
      nav.leave(AppRoutes.HouseholdMembers)
      nav.leave(AppRoutes.HouseholdMembers)
    }
    compose.runOnIdle {
      assertTrue(nav.isOn(AppRoutes.Settings))
      // Only the members page closed: the fridge is still below Settings.
      assertNotNull(nav.previousBackStackEntry)
    }
  }

  @Test
  fun theBackArrowOfAnotherScreenDoesNothing() {
    compose.runOnIdle { nav.navigate(AppRoutes.Settings) }
    compose.runOnIdle { nav.leave(AppRoutes.HouseholdMembers) }
    compose.runOnIdle { assertTrue(nav.isOn(AppRoutes.Settings)) }
  }

  @Test
  fun theFridgeAloneHasNothingToGoBackTo() {
    compose.runOnIdle { nav.leave(AppRoutes.Fridge) }
    compose.runOnIdle {
      assertTrue(nav.isOn(AppRoutes.Fridge))
      assertFalse(nav.isOn(AppRoutes.Settings))
    }
  }
}
