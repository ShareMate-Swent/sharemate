// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications.push

import com.android.sharemate.notifications.AndroidNotificationPublisher
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/** Receives data pushes and token refreshes even when there is no foreground activity. */
class PushMessagingService : FirebaseMessagingService() {
  override fun onMessageReceived(message: RemoteMessage) {
    val userId = FirebaseCurrentUserIdProvider(FirebaseAuth.getInstance()).currentUserId()
    val notification = PushNotificationFormatter(resources).format(message.data, userId) ?: return
    AndroidNotificationPublisher.from(applicationContext).publish(notification)
  }

  override fun onNewToken(token: String) {
    super.onNewToken(token)
    PushTokenRefreshScheduler.enqueue(applicationContext, token)
  }
}
