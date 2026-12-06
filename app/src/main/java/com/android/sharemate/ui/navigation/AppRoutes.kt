// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.navigation
import kotlinx.serialization.Serializable

/**
 * The typed routes of the app's main navigation graph.
 *
 * Each tab is a nested graph (`...Tab`) whose start is the tab's own screen; the screens opened
 * from a tab are declared inside its graph, which is how they belong to it. A route is a class, so
 * a typo does not compile.
 */
object AppRoutes {
  /** The Fridge tab's graph. */
  @Serializable object FridgeTab

  /** The fridge, the app's start screen. */
  @Serializable object Fridge

  /** The Recipes tab's graph. */
  @Serializable object RecipesTab

  /** The recipe suggestions. */
  @Serializable object Recipes

  /** The Receipts tab's graph. */
  @Serializable object ReceiptsTab

  /** The saved receipts. */
  @Serializable object Receipts

  /** The household balances, opened from Receipts. */
  @Serializable object Balances

  /** The Chat tab's graph, only in a shared fridge. */
  @Serializable object ChatTab

  /** The household chat. */
  @Serializable object Chat

  /** The "Report an incident" form, opened from the chat. */
  @Serializable object IncidentReport

  /** The Settings graph, opened from the profile photo. */
  @Serializable object SettingsTab

  /** The settings page. */
  @Serializable object Settings

  /** The household members, opened from Settings. */
  @Serializable object HouseholdMembers

  /** The notification settings, opened from Settings. */
  @Serializable object NotificationSettings

  /** The page where the pseudo and the profile photo are changed, opened from Settings. */
  @Serializable object EditProfile
}

/**
 * Adds the nested graph of [tab], whose route class is [Graph] ([TopLevelDestination.graph]).
 * [builder] must declare the tab's own screen ([TopLevelDestination.start]), with
 * [AppDeepLinks.navDeepLinks], and the screens opened from it.
 */
internal inline fun <reified Graph : Any> NavGraphBuilder.tabGraph(
    tab: TopLevelDestination,
    noinline builder: NavGraphBuilder.() -> Unit
) {
  require(tab.graph is Graph) { "$tab is not the graph ${Graph::class.simpleName}" }
  navigation<Graph>(startDestination = tab.start, builder = builder)
}

/** Keys scoping a screen's ViewModel to one user. */
object ScreenViewModelKeys {
  /** Key scoping the Edit profile ViewModel to one user. */
  fun editProfile(userId: String) = "edit_profile_$userId"

  /** Key scoping the notification settings ViewModel to one user. */
  fun notificationSettings(userId: String) = "notification_settings_$userId"
}
