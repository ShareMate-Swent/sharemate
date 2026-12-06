// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable

/**
 * The app's navigation graph as `MainActivity` declares it (tabs, the screens opened from them and
 * the tabs' deep links), with placeholder screens. [withChat] false gives a private fridge's graph,
 * which has no chat. [fridge] draws the fridge screen.
 */
internal fun NavGraphBuilder.testAppGraph(
    withChat: Boolean = true,
    fridge: @Composable (NavBackStackEntry) -> Unit = { Placeholder(TopLevelDestination.FRIDGE) },
) {
  tabGraph<AppRoutes.FridgeTab>(TopLevelDestination.FRIDGE) {
    composable<AppRoutes.Fridge>(
        deepLinks = AppDeepLinks.navDeepLinks(TopLevelDestination.FRIDGE)) {
          fridge(it)
        }
  }
  tabGraph<AppRoutes.RecipesTab>(TopLevelDestination.RECIPES) {
    composable<AppRoutes.Recipes>(
        deepLinks = AppDeepLinks.navDeepLinks(TopLevelDestination.RECIPES)) {
          Placeholder(TopLevelDestination.RECIPES)
        }
  }
  tabGraph<AppRoutes.ReceiptsTab>(TopLevelDestination.RECEIPTS) {
    composable<AppRoutes.Receipts>(
        deepLinks = AppDeepLinks.navDeepLinks(TopLevelDestination.RECEIPTS)) {
          Placeholder(TopLevelDestination.RECEIPTS)
        }
    composable<AppRoutes.Balances> {}
  }
  if (withChat) {
    tabGraph<AppRoutes.ChatTab>(TopLevelDestination.CHAT) {
      composable<AppRoutes.Chat>(deepLinks = AppDeepLinks.navDeepLinks(TopLevelDestination.CHAT)) {
        Placeholder(TopLevelDestination.CHAT)
      }
      composable<AppRoutes.IncidentReport> {}
    }
  }
  tabGraph<AppRoutes.SettingsTab>(TopLevelDestination.SETTINGS) {
    composable<AppRoutes.Settings>(
        deepLinks = AppDeepLinks.navDeepLinks(TopLevelDestination.SETTINGS)) {
          Placeholder(TopLevelDestination.SETTINGS)
        }
    composable<AppRoutes.HouseholdMembers> {}
    composable<AppRoutes.NotificationSettings> {}
    composable<AppRoutes.EditProfile> {}
  }
}

/** Whether the open screen is [route], a route of [AppRoutes]. */
internal fun NavHostController.isOn(route: Any): Boolean =
    currentDestination?.hasRoute(route::class) == true

@Composable private fun Placeholder(tab: TopLevelDestination) = Text(stringResource(tab.labelRes))
