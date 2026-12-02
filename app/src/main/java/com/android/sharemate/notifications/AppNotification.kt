// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications

import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import com.android.sharemate.R

/**
 * A notification category. Users can mute each channel independently in the system settings, so
 * every new kind of notification (receipts, recipes, ...) gets its own entry here.
 */
enum class AppNotificationChannel(
    val id: String,
    @StringRes val nameRes: Int,
    @StringRes val descriptionRes: Int,
    val importance: Int = NotificationManagerCompat.IMPORTANCE_DEFAULT,
) {
  EXPIRATION(
      id = "expiration",
      nameRes = R.string.notification_channel_expiration_name,
      descriptionRes = R.string.notification_channel_expiration_description),

  /**
   * New household chat messages. Separate from [EXPIRATION] so a member can mute the chat without
   * losing expiry reminders. High importance: a message is worth a heads-up with its preview.
   */
  CHAT(
      id = "chat",
      nameRes = R.string.notification_channel_chat_name,
      descriptionRes = R.string.notification_channel_chat_description,
      importance = NotificationManagerCompat.IMPORTANCE_HIGH),
  FRIDGE_ACTIVITY(
      id = "fridge_activity_alerts",
      nameRes = R.string.notification_channel_fridge_activity_name,
      descriptionRes = R.string.notification_channel_fridge_activity_description,
      importance = NotificationManagerCompat.IMPORTANCE_HIGH),
}

/** An individual notification preference, independent of its Android channel. */
enum class AppNotificationType(val channel: AppNotificationChannel) {
  CHAT_MESSAGE(AppNotificationChannel.CHAT),
  EXPIRING_SOON(AppNotificationChannel.EXPIRATION),
  EXPIRED(AppNotificationChannel.EXPIRATION),
  FOOD_EATEN(AppNotificationChannel.FRIDGE_ACTIVITY),
  ITEM_ADDED(AppNotificationChannel.FRIDGE_ACTIVITY),
  RECEIPT_ADDED(AppNotificationChannel.FRIDGE_ACTIVITY),
}

/**
 * A notification the app wants to show, free of any Android API so that it can be produced and
 * tested on the JVM.
 *
 * @property key Stable identity within the app. Publishing a notification with the same key
 *   replaces the previous one instead of stacking a new one.
 * @property text Optional details when the title does not already convey the whole notification.
 * @property deepLink URI opened when the user taps the notification; see
 *   [com.android.sharemate.ui.navigation.AppDeepLinks].
 */
data class AppNotification(
    val key: String,
    val type: AppNotificationType,
    val title: String,
    val text: String?,
    val deepLink: String,
) {
  val channel: AppNotificationChannel
    get() = type.channel
}
