// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.android.sharemate.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AndroidNotificationPublisherTest {
  private val context = ApplicationProvider.getApplicationContext<Application>()
  private val manager = context.getSystemService(NotificationManager::class.java)
  private val publisher =
      AndroidNotificationPublisher(
          context, MainActivity::class.java, NotificationChannelRegistrar.from(context))

  private fun notification(
      key: String = "expiration",
      text: String = "2 items expired.",
      type: AppNotificationType = AppNotificationType.EXPIRATION,
  ) =
      AppNotification(
          key = key,
          type = type,
          title = "Check your fridge",
          text = text,
          deepLink = "sharemate://app/fridge")

  @Test
  fun postsOnItsChannelWithTheDeepLinkAsTapTarget() {
    shadowOf(context).grantPermissions(NotificationPermission.PERMISSION)

    publisher.publish(notification())

    val posted = shadowOf(manager).allNotifications.single()
    assertEquals("Check your fridge", posted.extras.getString("android.title"))
    assertEquals(AppNotificationChannel.EXPIRATION.id, posted.channelId)
    assertNotNull(manager.getNotificationChannel(AppNotificationChannel.EXPIRATION.id))
    val tapIntent: Intent = shadowOf(posted.contentIntent).savedIntent
    assertEquals(Intent.ACTION_VIEW, tapIntent.action)
    assertEquals("sharemate://app/fridge", tapIntent.data.toString())
    assertEquals(MainActivity::class.java.name, tapIntent.component?.className)
  }

  @Test
  fun postsAChatNotificationOnTheChatChannelAndNotOnExpiration() {
    shadowOf(context).grantPermissions(NotificationPermission.PERMISSION)

    publisher.publish(notification(key = "chat", type = AppNotificationType.CHAT_MESSAGE))

    val posted = shadowOf(manager).allNotifications.single()
    assertEquals(AppNotificationChannel.CHAT.id, posted.channelId)
    assertNotNull(manager.getNotificationChannel(AppNotificationChannel.CHAT.id))
    assertTrue((posted.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
  }

  @Test
  fun postsAnItemAdditionAsOneLineOnTheHighImportanceChannel() {
    shadowOf(context).grantPermissions(NotificationPermission.PERMISSION)
    publisher.publish(
        notification(type = AppNotificationType.ITEM_ADDED)
            .copy(title = "Elouan added tacos", text = null))

    val posted = shadowOf(manager).allNotifications.single()
    assertEquals(AppNotificationChannel.FRIDGE_ACTIVITY.id, posted.channelId)
    assertEquals(
        NotificationManager.IMPORTANCE_HIGH,
        manager.getNotificationChannel(posted.channelId).importance)
    assertEquals("Elouan added tacos", posted.extras.getString(Notification.EXTRA_TITLE))
    assertNull(posted.extras.getCharSequence(Notification.EXTRA_TEXT))
  }

  @Test
  fun republishingAnExpirationReminderReplacesItAndCanAlertAgain() {
    shadowOf(context).grantPermissions(NotificationPermission.PERMISSION)

    publisher.publish(notification(text = "first"))
    publisher.publish(notification(text = "second"))

    val posted = shadowOf(manager).allNotifications.single()
    assertEquals("second", posted.extras.getString("android.text"))
    assertFalse((posted.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
  }

  @Test
  fun doesNotPostWithoutThePermission() {
    shadowOf(context).denyPermissions(NotificationPermission.PERMISSION)

    publisher.publish(notification())

    assertTrue(shadowOf(manager).allNotifications.isEmpty())
  }
}
