// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.annotation.StringRes
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import com.android.sharemate.R
import com.android.sharemate.model.household.FridgeType
import kotlin.reflect.KClass

/**
 * A tab of the app: its nested [graph], its own screen [start], the route classes of the screens it
 * [opens] (a class, since a route like [AppRoutes.RecipeDetail] has arguments), and [path], the
 * name used in its deep link URIs ([AppDeepLinks]).
 *
 * This is the only place that says which screen belongs to which tab: [tabGraph] refuses a graph
 * whose screens differ from [screens], so the app and its tests cannot disagree.
 */
enum class TopLevelDestination(
    val path: String,
    val graph: Any,
    val start: Any,
    @StringRes val labelRes: Int,
    val testTag: String,
    val opens: List<KClass<*>> = emptyList(),
) {
  FRIDGE(
      "fridge",
      AppRoutes.FridgeTab,
      AppRoutes.Fridge,
      R.string.fridge_title,
      NavigationTestTags.FRIDGE_TAB),
  RECIPES(
      "recipes",
      AppRoutes.RecipesTab,
      AppRoutes.Recipes,
      R.string.recipes_title,
      NavigationTestTags.RECIPES_TAB,
      opens = listOf(AppRoutes.RecipeDetail::class)),
  RECEIPTS(
      "receipts",
      AppRoutes.ReceiptsTab,
      AppRoutes.Receipts,
      R.string.receipts_title,
      NavigationTestTags.RECEIPTS_TAB,
      opens = listOf(AppRoutes.Balances::class)),
  CHAT(
      "chat",
      AppRoutes.ChatTab,
      AppRoutes.Chat,
      R.string.chat_title,
      NavigationTestTags.CHAT_TAB,
      opens = listOf(AppRoutes.IncidentReport::class)),
  SETTINGS(
      "settings",
      AppRoutes.SettingsTab,
      AppRoutes.Settings,
      R.string.settings_title,
      NavigationTestTags.PROFILE_ENTRY,
      opens =
          listOf(
              AppRoutes.EditProfile::class,
              AppRoutes.HouseholdMembers::class,
              AppRoutes.NotificationSettings::class));

  /** The route classes of this tab's graph: its own screen [start], then the screens it [opens]. */
  val screens: List<KClass<*>>
    get() = listOf(start::class) + opens

  /** Whether this tab should show as selected while [destination] is the open screen. */
  fun isSelected(destination: NavDestination?): Boolean =
      destination?.hierarchy?.any { it.hasRoute(graph::class) } == true

  /** Whether [destination] is a screen opened from this tab: in its graph, but not [start]. */
  fun isParentOf(destination: NavDestination?): Boolean =
      isSelected(destination) && destination?.hasRoute(start::class) != true

  /** Whether this tab is offered in a fridge of [type]. A private fridge has no chat. */
  fun isAvailableIn(type: FridgeType): Boolean = this != CHAT || type == FridgeType.SHARED

  companion object {
    /** The tabs of the bottom bar, in order. Settings opens from the profile photo instead. */
    val bottomBar = listOf(FRIDGE, RECIPES, RECEIPTS, CHAT)

    /** The tabs of the bottom bar, in order, offered in a fridge of [type]. */
    fun bottomBarFor(type: FridgeType): List<TopLevelDestination> =
        bottomBar.filter { it.isAvailableIn(type) }

    /** The tab whose graph holds [destination], or null for a screen outside every tab. */
    fun owning(destination: NavDestination?): TopLevelDestination? =
        entries.firstOrNull { it.isSelected(destination) }

    /**
     * Whether the bottom bar shows on [destination]: only on its tabs and the screens opened from
     * them, so a new screen has no bar unless it belongs to one of them.
     */
    fun showsBottomBar(destination: NavDestination?): Boolean =
        bottomBar.any { it.isSelected(destination) }
  }
}
