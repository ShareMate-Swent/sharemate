// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.android.sharemate.MainActivity
import com.android.sharemate.R

/** Shows notifications to the user. */
interface NotificationPublisher {
  /** Shows [notification], replacing any earlier one with the same key. */
  fun publish(notification: AppNotification)
}

/**
 * Publishes through the system notification manager. Tapping a notification opens [entryActivity]
 * on the notification's deep link. The channel of each notification is created through [channels]
 * before it is posted, in case the creation at app start did not happen.
 */
class AndroidNotificationPublisher(
    private val context: Context,
    private val entryActivity: Class<*>,
    private val channels: NotificationChannelRegistrar,
) : NotificationPublisher {
  private val manager = NotificationManagerCompat.from(context)

  @SuppressLint("MissingPermission") // Checked by canPost().
  override fun publish(notification: AppNotification) {
    if (!canPost()) return
    channels.register(notification.channel)
    manager.notify(notification.key, NOTIFICATION_ID, build(notification))
  }

  private fun canPost(): Boolean {
    val permitted =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
    return permitted && manager.areNotificationsEnabled()
  }

  private fun build(notification: AppNotification) =
      NotificationCompat.Builder(context, notification.channel.id)
          .setSmallIcon(R.drawable.ic_notification)
          .setContentTitle(notification.title)
          .apply {
            notification.text?.let { details ->
              setContentText(details)
              setStyle(NotificationCompat.BigTextStyle().bigText(details))
            }
          }
          .setContentIntent(contentIntent(notification))
          .setAutoCancel(true)
          .setOnlyAlertOnce(notification.type != AppNotificationType.EXPIRATION)
          .build()

  // SINGLE_TOP and CLEAR_TOP deliver a tap to the running activity via onNewIntent.
  private fun contentIntent(notification: AppNotification): PendingIntent {
    val intent = notificationTapIntent(context, entryActivity, notification.deepLink)
    return PendingIntent.getActivity(
        context,
        notification.key.hashCode(),
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  }

  companion object {
    fun from(context: Context): NotificationPublisher =
        AndroidNotificationPublisher(
            context, MainActivity::class.java, NotificationChannelRegistrar.from(context))

    // Identity comes from the tag (the notification key); the numeric id is unused.
    private const val NOTIFICATION_ID = 0
  }
}

internal fun notificationTapIntent(
    context: Context,
    entryActivity: Class<*>,
    deepLink: String
): Intent =
    Intent(Intent.ACTION_VIEW, Uri.parse(deepLink), context, entryActivity)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
