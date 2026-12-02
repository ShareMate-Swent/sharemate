// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications.push

import android.util.Log
import com.android.sharemate.notifications.AndroidNotificationPublisher
import com.android.sharemate.notifications.AppNotificationType
import com.android.sharemate.notifications.LocalNotificationPreferencesRepository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlin.coroutines.cancellation.CancellationException

/** Receives data pushes and token refreshes even when there is no foreground activity. */
class PushMessagingService : FirebaseMessagingService() {
  override fun onMessageReceived(message: RemoteMessage) {
    try {
      val userId = FirebaseCurrentUserIdProvider(FirebaseAuth.getInstance()).currentUserId()
      val data = message.data
      val recipientId = data[PushNotificationFormatter.RECIPIENT_ID]
      if (userId.isNullOrBlank() || (!recipientId.isNullOrBlank() && recipientId != userId)) return

      val notification = PushNotificationFormatter(resources).format(data, userId)
      if (notification == null) {
        Log.w(TAG, "Ignoring malformed household push")
        return
      }
      val disabledTypes =
          LocalNotificationPreferencesRepository(applicationContext).disabledTypes(userId)
      if (notification.type in disabledTypes) return
      if (notification.type == AppNotificationType.CHAT_MESSAGE &&
          ForegroundChat.isShowing(userId, data.getValue(PushNotificationFormatter.HOUSEHOLD_ID))) {
        return
      }
      AndroidNotificationPublisher.from(applicationContext).publish(notification)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: RuntimeException) {
      Log.w(TAG, "Unable to display household push", error)
    }
  }

  override fun onNewToken(token: String) {
    super.onNewToken(token)
    PushTokenRefreshScheduler.enqueue(applicationContext, token)
  }

  private companion object {
    const val TAG = "PushMessagingService"
  }
}
