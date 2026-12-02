// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat

/**
 * Creates the system notification channels described by [AppNotificationChannel].
 *
 * A channel must exist before a notification targets it, and only an existing channel shows up in
 * the system settings where the user can mute it. Creating a channel again is harmless: Android
 * keeps the existing one, so the user's own choices (mute, importance) are never reset.
 */
class NotificationChannelRegistrar(
    private val context: Context,
    private val manager: NotificationManagerCompat,
) {
  /**
   * Returns the Android channel ID to post to, creating it if needed. Any creation failure
   * propagates to the publisher.
   */
  @SuppressLint("WrongConstant") // The importance is always one of the NotificationManager values.
  fun register(channel: AppNotificationChannel): String {
    if (channel == AppNotificationChannel.FRIDGE_ACTIVITY &&
        manager.getNotificationChannel(channel.id) == null) {
      val legacy = manager.getNotificationChannel(LEGACY_FRIDGE_ACTIVITY_ID)
      // Android cannot raise an existing channel's importance. Use the new channel for the
      // default configuration, but keep the old ID when the user configured its alerts.
      if (legacy != null && hasCustomFridgeAlerts(legacy)) return legacy.id
    }
    val systemChannel =
        NotificationChannel(channel.id, context.getString(channel.nameRes), channel.importance)
            .apply { description = context.getString(channel.descriptionRes) }
    manager.createNotificationChannel(systemChannel)
    return channel.id
  }

  private fun hasCustomFridgeAlerts(channel: NotificationChannel): Boolean =
      channel.importance != NotificationManagerCompat.IMPORTANCE_DEFAULT ||
          channel.sound != Settings.System.DEFAULT_NOTIFICATION_URI ||
          channel.shouldVibrate() ||
          (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && channel.hasUserSetImportance()) ||
          (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && channel.hasUserSetSound())

  /**
   * Creates every channel at app start. A channel that cannot be created is logged and skipped
   * without stopping the others or the app: publishing a notification creates its channel again.
   */
  fun registerAll() {
    AppNotificationChannel.entries.forEach { channel ->
      try {
        register(channel)
      } catch (error: RuntimeException) {
        Log.e(TAG, "Unable to create the notification channel ${channel.id}", error)
      }
    }
  }

  /** Builds the registrar used by the app itself. */
  companion object {
    private const val LEGACY_FRIDGE_ACTIVITY_ID = "fridge_activity"

    /** Log tag of the channel creation failures. */
    const val TAG = "NotificationChannels"

    /** Wires a registrar on the system notification manager of [context]. */
    fun from(context: Context): NotificationChannelRegistrar =
        NotificationChannelRegistrar(context, NotificationManagerCompat.from(context))
  }
}
