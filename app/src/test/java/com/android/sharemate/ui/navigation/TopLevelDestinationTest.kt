// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.navigation.createGraph
import com.android.sharemate.R
import com.android.sharemate.model.household.FridgeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TopLevelDestinationTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var nav: NavHostController

  @Before
  fun setNavHost() {
    compose.setContent {
      nav = rememberNavController()
      NavHost(nav, startDestination = AppRoutes.FridgeTab) { testAppGraph() }
    }
  }

  /** The screen of [route] in the app's graph, inside its tab's nested graph. */
  private fun screen(route: Any): NavDestination =
      compose.runOnIdle { checkNotNull(nav.graph.find(route)) { "No screen for $route" } }

  private fun NavDestination.find(route: Any): NavDestination? =
      when {
        hasRoute(route::class) -> this
        this is NavGraph -> firstNotNullOfOrNull { it.find(route) }
        else -> null
      }

  @Test
  fun definesAllBottomNavigationDestinations() {
    assertEquals(
        listOf("fridge", "recipes", "receipts", "chat"),
        TopLevelDestination.entries.map { it.path },
    )
    assertEquals(
        listOf(
            R.string.fridge_title,
            R.string.recipes_title,
            R.string.receipts_title,
            R.string.chat_title),
        TopLevelDestination.entries.map { it.labelRes },
    )
    assertEquals(
        listOf(
            NavigationTestTags.FRIDGE_TAB,
            NavigationTestTags.RECIPES_TAB,
            NavigationTestTags.RECEIPTS_TAB,
            NavigationTestTags.CHAT_TAB,
        ),
        TopLevelDestination.entries.map { it.testTag },
    )
  }

  @Test
  fun theEnumHoldsOnlyTheTabsOfTheBottomBar() {
    assertEquals(TopLevelDestination.bottomBar, TopLevelDestination.entries)
    assertEquals(TopLevelDestination.entries + AppSection.Settings, AppSection.all)
    assertEquals("settings", AppSection.Settings.path)
    assertEquals(AppRoutes.Settings, AppSection.Settings.start)
  }

  @Test
  fun aSectionStaysSelectedOnTheScreensOpenedFromIt() {
    val settings = AppSection.Settings
    val members = screen(AppRoutes.HouseholdMembers)

    assertTrue(settings.isSelected(screen(AppRoutes.Settings)))
    assertTrue(settings.isSelected(members))
    assertTrue(settings.isParentOf(members))
    // The tab's own screen is not its own child.
    assertFalse(settings.isParentOf(screen(AppRoutes.Settings)))
    assertFalse(settings.isSelected(null))
    assertEquals(listOf(settings), AppSection.all.filter { it.isSelected(members) })
    for (page in listOf(AppRoutes.NotificationSettings, AppRoutes.EditProfile)) {
      assertTrue(settings.isParentOf(screen(page)))
      assertFalse(TopLevelDestination.FRIDGE.isSelected(screen(page)))
    }
    assertTrue(TopLevelDestination.RECEIPTS.isParentOf(screen(AppRoutes.Balances)))
    assertTrue(TopLevelDestination.CHAT.isParentOf(screen(AppRoutes.IncidentReport)))
  }

  /** Builds a graph holding only [tab]'s graph, declared by [build]. */
  private fun buildTabGraph(tab: AppSection, build: TabGraphBuilder.() -> Unit) {
    compose.runOnIdle { nav.createGraph(startDestination = tab.graph) { tabGraph(tab, build) } }
  }

  @Test
  fun aTabGraphRefusesAScreenOfAnotherTab() {
    val error =
        assertThrows(IllegalArgumentException::class.java) {
          buildTabGraph(AppSection.Settings) {
            screen<AppRoutes.Settings> {}
            screen<AppRoutes.Balances> {}
          }
        }
    assertTrue(error.message!!.contains("Balances is not a screen of Settings"))
  }

  @Test
  fun aTabGraphRefusesToMissAScreenOfItsTab() {
    val error =
        assertThrows(IllegalArgumentException::class.java) {
          buildTabGraph(TopLevelDestination.RECEIPTS) { screen<AppRoutes.Receipts> {} }
        }
    assertTrue(error.message!!.contains("RECEIPTS does not declare its screens"))
  }

  @Test
  fun aTabGraphRefusesAScreenDeclaredTwice() {
    assertThrows(IllegalArgumentException::class.java) {
      buildTabGraph(TopLevelDestination.RECIPES) {
        screen<AppRoutes.Recipes> {}
        screen<AppRoutes.Recipes> {}
      }
    }
  }

  @Test
  fun aTabGraphWithExactlyItsScreensIsAccepted() {
    buildTabGraph(TopLevelDestination.CHAT) {
      screen<AppRoutes.Chat> {}
      screen<AppRoutes.IncidentReport> {}
    }
  }

  @Test
  fun eachScreenIsDeclaredInExactlyOneTab() {
    val screens = AppSection.all.flatMap { it.screens }
    assertEquals(screens.distinct(), screens)
    AppSection.all.forEach {
      assertEquals(it.start::class, it.screens.first())
      assertFalse(it.start::class in it.opens)
    }
    assertEquals(listOf(AppRoutes.Balances::class), TopLevelDestination.RECEIPTS.opens)
    assertEquals(listOf(AppRoutes.RecipeDetail::class), TopLevelDestination.RECIPES.opens)
    assertEquals(emptyList<Any>(), TopLevelDestination.FRIDGE.opens)
  }

  @Test
  fun eachScreenBelongsToTheTabOfItsGraph() {
    assertEquals(TopLevelDestination.FRIDGE, TopLevelDestination.owning(screen(AppRoutes.Fridge)))
    assertEquals(
        TopLevelDestination.RECEIPTS, TopLevelDestination.owning(screen(AppRoutes.Balances)))
    assertEquals(AppSection.Settings, AppSection.owning(screen(AppRoutes.EditProfile)))
    assertEquals(TopLevelDestination.CHAT, AppSection.owning(screen(AppRoutes.IncidentReport)))
    // Settings is not a tab, so no tab owns its pages.
    assertNull(TopLevelDestination.owning(screen(AppRoutes.EditProfile)))
    assertNull(TopLevelDestination.owning(null))
    assertNull(AppSection.owning(null))
  }

  @Test
  fun theEditProfileViewModelIsScopedToOneUser() {
    assertEquals("edit_profile_user-1", ScreenViewModelKeys.editProfile("user-1"))
    assertFalse(
        ScreenViewModelKeys.editProfile("user-1") == ScreenViewModelKeys.editProfile("user-2"))
    assertFalse(
        ScreenViewModelKeys.notificationSettings("user-1") ==
            ScreenViewModelKeys.notificationSettings("user-2"))
  }

  @Test
  fun theBottomBarShowsOnlyOnItsTabsAndTheirScreens() {
    TopLevelDestination.bottomBar.forEach {
      assertTrue(TopLevelDestination.showsBottomBar(screen(it.start)))
    }
    assertTrue(TopLevelDestination.showsBottomBar(screen(AppRoutes.Balances)))
    assertTrue(TopLevelDestination.showsBottomBar(screen(AppRoutes.IncidentReport)))
    for (page in
        listOf(
            AppRoutes.Settings,
            AppRoutes.HouseholdMembers,
            AppRoutes.NotificationSettings,
            AppRoutes.EditProfile)) {
      assertFalse(TopLevelDestination.showsBottomBar(screen(page)))
    }
    // A screen that belongs to no tab, such as the graph itself, has no bar.
    assertFalse(TopLevelDestination.showsBottomBar(compose.runOnIdle { nav.graph }))
    assertFalse(TopLevelDestination.showsBottomBar(null))
  }

  @Test
  fun aSharedFridgeShowsEveryBottomBarTab() {
    assertEquals(TopLevelDestination.bottomBar, TopLevelDestination.bottomBarFor(FridgeType.SHARED))
    AppSection.all.forEach { assertTrue(it.isAvailableIn(FridgeType.SHARED)) }
  }

  @Test
  fun aPrivateFridgeShowsEveryBottomBarTabButChatInOrder() {
    assertEquals(
        listOf(
            TopLevelDestination.FRIDGE, TopLevelDestination.RECIPES, TopLevelDestination.RECEIPTS),
        TopLevelDestination.bottomBarFor(FridgeType.PRIVATE))
    assertFalse(TopLevelDestination.CHAT.isAvailableIn(FridgeType.PRIVATE))
    // Settings is not in the bar but stays available, from the profile photo.
    assertTrue(AppSection.Settings.isAvailableIn(FridgeType.PRIVATE))
  }
}
