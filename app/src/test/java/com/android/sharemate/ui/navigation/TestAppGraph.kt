// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import com.android.sharemate.model.household.FridgeType

/**
 * The app's navigation graph built from [AppSection.all]: the sections offered in a fridge of
 * [type], each with the screens it declares and its deep links, with placeholder screens. It uses
 * the same [tabGraph] as `MainActivity`, which refuses a screen in the wrong tab, so both graphs
 * follow the one declaration. [fridge] draws the fridge screen.
 */
internal fun NavGraphBuilder.testAppGraph(
    type: FridgeType = FridgeType.SHARED,
    fridge: @Composable (NavBackStackEntry) -> Unit = { Placeholder(TopLevelDestination.FRIDGE) },
) {
  AppSection.all
      .filter { it.isAvailableIn(type) }
      .forEach { tab ->
        tabGraph(tab) {
          tab.screens.forEach { route ->
            screen(route) {
              when (route) {
                AppRoutes.Fridge::class -> fridge(it)
                tab.start::class -> Placeholder(tab)
              }
            }
          }
        }
      }
}

/** Whether the open screen is [route], a route of [AppRoutes]. */
internal fun NavHostController.isOn(route: Any): Boolean =
    currentDestination?.hasRoute(route::class) == true

@Composable
private fun Placeholder(section: AppSection) =
    Text(if (section is TopLevelDestination) stringResource(section.labelRes) else section.path)
