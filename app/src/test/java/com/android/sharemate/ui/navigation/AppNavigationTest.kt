// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.android.sharemate.MainActivity
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.notifications.notificationTapIntent
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppNavigationTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var nav: NavHostController
  private var fridgeEntry: NavBackStackEntry? = null
  private val transitions = ScreenTransitions()

  /** The app's graph without chat, like that of a private fridge. */
  @Before
  fun setNavHost() {
    compose.setContent {
      nav = rememberNavController()
      fridgeEntry = nav.rememberFridgeEntry()
      DisposableEffect(nav) {
        val detach = transitions.attach(nav)
        onDispose { detach() }
      }
      NavHost(nav, startDestination = AppRoutes.FridgeTab) { testAppGraph(FridgeType.PRIVATE) }
    }
  }

  private fun linkTo(destination: TopLevelDestination) =
      notificationTapIntent(
          ApplicationProvider.getApplicationContext(),
          MainActivity::class.java,
          AppDeepLinks.uri(destination))

  // This graph has no chat route, like that of a private fridge.
  @Test
  fun chatLinkInAPrivateFridgeOpensTheFridgeFromAnotherTab() {
    compose.runOnIdle { nav.selectTab(TopLevelDestination.RECEIPTS) }
    compose.runOnIdle { nav.openDeepLink(linkTo(TopLevelDestination.CHAT), FridgeType.PRIVATE) }
    compose.runOnIdle { assertTrue(nav.isOn(AppRoutes.Fridge)) }
  }

  @Test
  fun otherLinksInAPrivateFridgeStillOpenTheirScreen() {
    compose.runOnIdle { nav.selectTab(TopLevelDestination.RECEIPTS) }
    compose.runOnIdle { nav.openDeepLink(linkTo(TopLevelDestination.SETTINGS), FridgeType.PRIVATE) }
    compose.runOnIdle { assertTrue(nav.isOn(AppRoutes.Settings)) }
  }

  @Test
  fun tappingReceiptsFromBalancesShowsReceipts() {
    compose.runOnIdle {
      nav.selectTab(TopLevelDestination.RECEIPTS)
      nav.navigate(AppRoutes.Balances)
    }
    compose.runOnIdle { nav.selectTab(TopLevelDestination.RECEIPTS) }
    compose.runOnIdle { assertTrue(nav.isOn(AppRoutes.Receipts)) }

    // Balances is gone, so leaving the tab and coming back does not restore it either.
    compose.runOnIdle { nav.selectTab(TopLevelDestination.FRIDGE) }
    compose.runOnIdle { nav.selectTab(TopLevelDestination.RECEIPTS) }
    compose.runOnIdle { assertTrue(nav.isOn(AppRoutes.Receipts)) }
  }

  @Test
  fun backArrowOfSettingsReturnsToTheFridgeOnceEvenIfTappedTwice() {
    compose.runOnIdle { nav.navigate(AppRoutes.Settings) }
    compose.runOnIdle {
      nav.leave(AppRoutes.Settings)
      nav.leave(AppRoutes.Settings)
    }
    compose.runOnIdle {
      assertTrue(nav.isOn(AppRoutes.Fridge))
      assertNull(nav.previousBackStackEntry)
    }
  }

  @Test
  fun backArrowOfSettingsOpenedByANotificationShowsTheFridge() {
    compose.runOnIdle { assertTrue(nav.handleDeepLink(linkTo(TopLevelDestination.SETTINGS))) }
    compose.runOnIdle {
      assertTrue(nav.isOn(AppRoutes.Settings))
      // Settings is alone: popping it would leave an empty screen.
      assertNull(nav.previousBackStackEntry)
      nav.leave(AppRoutes.Settings)
      nav.leave(AppRoutes.Settings)
    }
    compose.runOnIdle {
      assertTrue(nav.isOn(AppRoutes.Fridge))
      assertNull(nav.previousBackStackEntry)
    }
  }

  @Test
  fun fridgeEntryFollowsAFridgeNotificationOpenedOnTheFridge() {
    val before = compose.runOnIdle { checkNotNull(fridgeEntry) }
    compose.runOnIdle { assertTrue(nav.handleDeepLink(linkTo(TopLevelDestination.FRIDGE))) }
    compose.runOnIdle {
      val live = nav.getBackStackEntry(AppRoutes.Fridge)
      // The notification replaced the entry under the same route: the old one is gone.
      assertNotSame(before, live)
      assertSame(live, fridgeEntry)
      assertNotEquals(Lifecycle.State.DESTROYED, live.lifecycle.currentState)
    }
  }

  @Test
  fun fridgeEntryStaysBelowTheOtherTabs() {
    val fridge = compose.runOnIdle { checkNotNull(fridgeEntry) }
    compose.runOnIdle { nav.selectTab(TopLevelDestination.RECEIPTS) }
    compose.runOnIdle {
      assertTrue(nav.isOn(AppRoutes.Receipts))
      assertSame(fridge, fridgeEntry)
    }
  }

  @Test
  fun choosingAReceiptFromBalancesOpensReceiptsWithTheRequestAndClosesTheSheet() {
    val menu = AddItemMenuViewModel().apply { openSheet() }
    compose.runOnIdle {
      nav.selectTab(TopLevelDestination.RECEIPTS)
      nav.navigate(AppRoutes.Balances)
    }
    compose.runOnIdle { nav.startAddItem(AddItemMethod.RECEIPT, menu, transitions) }
    compose.runOnIdle {
      assertTrue(nav.isOn(AppRoutes.Receipts))
      assertEquals(AddItemMethod.RECEIPT, menu.request.value)
      assertFalse(menu.isSheetOpen.value)
    }
  }

  @Test
  fun cancellingAReceiptScanStartedOnTheFridgeGoesBackToTheFridgeOnce() {
    val menu = AddItemMenuViewModel()
    compose.runOnIdle { nav.startAddItem(AddItemMethod.RECEIPT, menu, transitions) }
    compose.runOnIdle { assertTrue(nav.isOn(AppRoutes.Receipts)) }
    compose.runOnIdle { nav.cancelAddItem(menu, transitions) }
    compose.runOnIdle { assertTrue(nav.isOn(AppRoutes.Fridge)) }

    // The way back is used: a later cancel on Receipts stays there.
    compose.runOnIdle { nav.selectTab(TopLevelDestination.RECEIPTS) }
    compose.runOnIdle { nav.cancelAddItem(menu, transitions) }
    compose.runOnIdle { assertTrue(nav.isOn(AppRoutes.Receipts)) }
  }

  @Test
  fun cancellingOnTheTabOfTheAddButtonStaysThere() {
    val menu = AddItemMenuViewModel()
    compose.runOnIdle { nav.selectTab(TopLevelDestination.RECEIPTS) }
    compose.runOnIdle {
      nav.startAddItem(AddItemMethod.RECEIPT, menu, transitions)
      nav.cancelAddItem(menu, transitions)
    }
    compose.runOnIdle { assertTrue(nav.isOn(AppRoutes.Receipts)) }
  }

  @Test
  fun choosingTheFridgeFormFromReceiptsStaysOnReceiptsWithTheRequest() {
    val menu = AddItemMenuViewModel()
    compose.runOnIdle { nav.selectTab(TopLevelDestination.RECEIPTS) }
    for (method in listOf(AddItemMethod.MANUAL, AddItemMethod.BARCODE)) {
      compose.runOnIdle { nav.startAddItem(method, menu, transitions) }
      compose.runOnIdle {
        // The form opens over Receipts; only a saved item opens the fridge.
        assertTrue(nav.isOn(AppRoutes.Receipts))
        assertEquals(method, menu.request.value)
      }
    }
  }

  @Test
  fun addButtonFlowsSwitchTabsWithoutAFadeOnlyOnce() {
    val menu = AddItemMenuViewModel()
    val fridge = compose.runOnIdle { checkNotNull(nav.currentBackStackEntry) }
    compose.runOnIdle { nav.startAddItem(AddItemMethod.RECEIPT, menu, transitions) }
    val receipts = compose.runOnIdle { checkNotNull(nav.currentBackStackEntry) }
    compose.runOnIdle {
      assertTrue(transitions.isInstant(receipts))
      // The fridge stays in front until the receipt photo covers the switch.
      assertTrue(transitions.opensUnderFlow(receipts))
    }

    compose.runOnIdle { nav.cancelAddItem(menu, transitions) }
    compose.runOnIdle {
      val back = checkNotNull(nav.currentBackStackEntry)
      assertTrue(back.destination.hasRoute(AppRoutes.Fridge::class))
      assertTrue(transitions.isInstant(back))
      // No dialog covers the way back: the tab shows at once.
      assertFalse(transitions.opensUnderFlow(back))
      assertFalse(transitions.isInstant(receipts))
    }

    // A tab tapped afterwards fades as usual, back to the fridge too.
    compose.runOnIdle { nav.selectTab(TopLevelDestination.RECEIPTS) }
    compose.runOnIdle {
      assertFalse(transitions.isInstant(checkNotNull(nav.currentBackStackEntry)))
    }
    compose.runOnIdle { nav.selectTab(TopLevelDestination.FRIDGE) }
    compose.runOnIdle {
      assertFalse(transitions.isInstant(checkNotNull(nav.currentBackStackEntry)))
      assertFalse(transitions.isInstant(fridge))
    }
  }

  @Test
  fun bottomBarKeepsThePreviousTabUntilTheFlowCoversTheSwitch() = runTest {
    val held = ScreenTransitions()
    held.openUnderFlow(entry = null, previousTab = TopLevelDestination.CHAT)
    assertEquals(TopLevelDestination.CHAT, held.heldTab)
    launch { held.releaseHeldTab() }
    advanceTimeBy(399)
    assertEquals(TopLevelDestination.CHAT, held.heldTab)
    advanceTimeBy(2)
    assertNull(held.heldTab)
    // Nothing held: returns at once.
    held.releaseHeldTab()
    assertNull(held.heldTab)
  }
}
