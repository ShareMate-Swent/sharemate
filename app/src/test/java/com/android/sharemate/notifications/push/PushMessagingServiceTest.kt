// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications.push

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.android.sharemate.notifications.AppNotificationChannel
import com.android.sharemate.notifications.NotificationPermission
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.messaging.RemoteMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PushMessagingServiceTest {
  @Test
  fun aPushForTheSignedInAccountPostsAChatNotification() {
    val context = ApplicationProvider.getApplicationContext<Application>()
    shadowOf(context).grantPermissions(NotificationPermission.PERMISSION)

    receiveChatPushAs("alice")

    val posted =
        shadowOf(context.getSystemService(NotificationManager::class.java))
            .allNotifications
            .single()
    assertEquals(AppNotificationChannel.CHAT.id, posted.channelId)
    assertEquals("Inès", posted.extras.getCharSequence(Notification.EXTRA_TITLE))
    assertEquals("Do we need milk?", posted.extras.getCharSequence(Notification.EXTRA_TEXT))
    assertEquals(
        "sharemate://app/chat?householdId=home",
        shadowOf(posted.contentIntent).savedIntent.dataString)
  }

  @Test
  fun aPushForAnotherAccountIsIgnored() {
    val context = ApplicationProvider.getApplicationContext<Application>()
    shadowOf(context).grantPermissions(NotificationPermission.PERMISSION)

    receiveChatPushAs("bob")

    assertTrue(
        shadowOf(context.getSystemService(NotificationManager::class.java))
            .allNotifications
            .isEmpty())
  }

  private fun receiveChatPushAs(userId: String) {
    val auth = mock(FirebaseAuth::class.java)
    val user = mock(FirebaseUser::class.java)
    `when`(user.uid).thenReturn(userId)
    `when`(auth.currentUser).thenReturn(user)
    val message =
        RemoteMessage.Builder("sharemate")
            .setData(
                mapOf(
                    "type" to "CHAT_MESSAGE",
                    "recipientId" to "alice",
                    "householdId" to "home",
                    "eventId" to "message-1",
                    "senderName" to "Inès",
                    "text" to "Do we need milk?"))
            .build()

    mockStatic(FirebaseAuth::class.java).use { firebase ->
      firebase.`when`<FirebaseAuth> { FirebaseAuth.getInstance() }.thenReturn(auth)
      Robolectric.setupService(PushMessagingService::class.java).onMessageReceived(message)
    }
  }

  @Test
  fun aNewTokenSchedulesTheRegistrationJob() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    WorkManagerTestInitHelper.initializeTestWorkManager(context)

    Robolectric.setupService(PushMessagingService::class.java).onNewToken("token-1")

    val jobs =
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(PushTokenRefreshScheduler.WORK_NAME)
            .get()
    assertEquals(WorkInfo.State.ENQUEUED, jobs.single().state)
  }
}
