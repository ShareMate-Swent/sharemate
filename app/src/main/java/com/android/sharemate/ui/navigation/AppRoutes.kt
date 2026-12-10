// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import kotlinx.serialization.Serializable

/**
 * The typed routes of the app's main navigation graph.
 *
 * Each section (a tab or Settings) is a nested graph (`...Tab`) whose start is its own screen; the
 * screens opened from it are in its graph, as [AppSection.opens] declares. A route is a class, so a
 * typo does not compile.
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

  /**
   * The details of the recipe [id], opened from Recipes. Build it with `recipeDetailRoute`, which
   * refuses an id the detail service does not accept.
   */
  @Serializable data class RecipeDetail(val id: String)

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

/** Keys scoping a screen's ViewModel to one user. */
object ScreenViewModelKeys {
  /** Key scoping the Edit profile ViewModel to one user. */
  fun editProfile(userId: String) = "edit_profile_$userId"

  /** Key scoping the notification settings ViewModel to one user. */
  fun notificationSettings(userId: String) = "notification_settings_$userId"
}
