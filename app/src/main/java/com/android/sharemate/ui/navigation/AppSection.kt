// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import com.android.sharemate.model.household.FridgeType
import kotlin.reflect.KClass

/**
 * A part of the app with its own nested [graph]: its own screen [start], the route classes of the
 * screens it [opens] (a class, since a route like [AppRoutes.RecipeDetail] has arguments), and
 * [path], the name used in its deep link URIs ([AppDeepLinks]).
 *
 * A section is either a tab of the bottom bar ([TopLevelDestination]) or [Settings], which opens
 * from the profile entry. This is the only place that says which screen belongs to which section:
 * [tabGraph] refuses a graph whose screens differ from [screens], so the app and its tests cannot
 * disagree.
 */
sealed interface AppSection {
  /** The name of this section in its deep link URIs. */
  val path: String

  /** The route of this section's nested graph. */
  val graph: Any

  /** The route of this section's own screen, where its graph starts. */
  val start: Any

  /** The route classes of the other screens of this section's graph. */
  val opens: List<KClass<*>>

  /**
   * The route classes of this section's graph: its own screen [start], then the screens it [opens].
   */
  val screens: List<KClass<*>>
    get() = listOf(start::class) + opens

  /** Whether [destination] is in this section's graph. */
  fun isSelected(destination: NavDestination?): Boolean =
      destination?.hierarchy?.any { it.hasRoute(graph::class) } == true

  /** Whether [destination] is a screen opened from this section: in its graph, but not [start]. */
  fun isParentOf(destination: NavDestination?): Boolean =
      isSelected(destination) && destination?.hasRoute(start::class) != true

  /** Whether this section is offered in a fridge of [type]. */
  fun isAvailableIn(type: FridgeType): Boolean = true

  /** Settings and its pages. It is not a tab: it opens from the profile entry, without the bar. */
  data object Settings : AppSection {
    override val path = "settings"
    override val graph = AppRoutes.SettingsTab
    override val start = AppRoutes.Settings
    override val opens =
        listOf(
            AppRoutes.EditProfile::class,
            AppRoutes.HouseholdMembers::class,
            AppRoutes.NotificationSettings::class)
  }

  companion object {
    /** Every section of the app: the tabs of the bottom bar, then [Settings]. */
    val all: List<AppSection>
      get() = TopLevelDestination.entries + Settings

    /** The section whose graph holds [destination], or null for a screen outside every section. */
    fun owning(destination: NavDestination?): AppSection? =
        all.firstOrNull { it.isSelected(destination) }
  }
}
