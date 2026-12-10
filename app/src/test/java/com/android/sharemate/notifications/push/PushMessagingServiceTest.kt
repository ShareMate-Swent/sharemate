// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications.push

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.android.sharemate.ShareMateApplication
import com.android.sharemate.notifications.AppNotificationChannel
import com.android.sharemate.notifications.AppNotificationType
import com.android.sharemate.notifications.FakeNotificationPreferencesRepository
import com.android.sharemate.notifications.NotificationPermission
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowNotificationManager

@RunWith(RobolectricTestRunner::class)
@Config(application = PushMessagingServiceTest.TestApplication::class)
class PushMessagingServiceTest {
  class TestApplication : ShareMateApplication() {
    internal override val notificationPreferences = FakeNotificationPreferencesRepository()
  }

  private val context = ApplicationProvider.getApplicationContext<TestApplication>()
  private val postedNotifications
    get() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

  private val chat =
      mapOf(
          "type" to "CHAT_MESSAGE",
          "recipientId" to "alice",
          "householdId" to "home",
          "eventId" to "message-1",
          "senderName" to "Inès",
          "text" to "Do we need milk?")

  @Before
  fun grantNotificationPermission() {
    shadowOf(context).grantPermissions(NotificationPermission.PERMISSION)
  }

  @Test
  fun aPushForTheSignedInAccountPostsAChatNotification() {
    receiveChatPushAs("alice")

    val posted = postedNotifications.single()
    assertEquals(AppNotificationChannel.CHAT.id, posted.channelId)
    assertEquals("Inès", posted.extras.getCharSequence(Notification.EXTRA_TITLE))
    assertEquals("Do we need milk?", posted.extras.getCharSequence(Notification.EXTRA_TEXT))
    assertEquals(
        "sharemate://app/chat?householdId=home",
        shadowOf(posted.contentIntent).savedIntent.dataString)
  }

  @Test
  fun anIncidentPushPostsAChatNotificationThatOpensTheChat() {
    receiveChatPushAs(
        "alice", chat + mapOf("messageType" to "INCIDENT", "text" to "The sink is leaking"))

    val posted = postedNotifications.single()
    assertEquals(AppNotificationChannel.CHAT.id, posted.channelId)
    assertEquals(
        "Inès reported an incident", posted.extras.getCharSequence(Notification.EXTRA_TITLE))
    assertEquals("The sink is leaking", posted.extras.getCharSequence(Notification.EXTRA_TEXT))
    assertEquals(
        "sharemate://app/chat?householdId=home",
        shadowOf(posted.contentIntent).savedIntent.dataString)
  }

  @Test
  fun allPushTypesHonorTheirOwnToggle() = runTest {
    val preferences = context.notificationPreferences
    val pushes =
        mapOf(
            AppNotificationType.CHAT_MESSAGE to chat,
            AppNotificationType.FOOD_EATEN to
                (chat + mapOf("type" to "FOOD_EATEN", "count" to "2")),
            AppNotificationType.ITEM_ADDED to
                (chat + mapOf("type" to "ITEM_ADDED", "itemName" to "Milk")),
            AppNotificationType.RECEIPT_ADDED to
                (chat + mapOf("type" to "RECEIPT_ADDED", "count" to "2")))

    for ((type, payload) in pushes) {
      preferences.setEnabled("alice", setOf(type), false)
      receiveChatPushAs("alice", payload)
      assertTrue("Muted $type was posted", postedNotifications.isEmpty())

      preferences.setEnabled("alice", setOf(type), true)
      receiveChatPushAs("alice", payload)
      assertEquals(type.channel.id, postedNotifications.single().channelId)
      context.getSystemService(NotificationManager::class.java).cancelAll()
    }
  }

  @Test
  fun aMuteForAnotherAccountDoesNotSilenceChat() = runTest {
    context.notificationPreferences.setEnabled(
        "bob", setOf(AppNotificationType.CHAT_MESSAGE), false)

    receiveChatPushAs("alice")
    assertEquals(AppNotificationChannel.CHAT.id, postedNotifications.single().channelId)
  }

  @Test
  fun onlyTheVisibleHouseholdChatIsSilentUntilItCloses() {
    val hideChat = context.foregroundChat.show("alice", "home")
    try {
      receiveChatPushAs("alice")
      assertTrue(postedNotifications.isEmpty())

      receiveChatPushAs("alice", chat + ("householdId" to "another-home"))
      assertEquals(1, postedNotifications.size)
    } finally {
      hideChat()
    }

    receiveChatPushAs("alice")
    assertEquals(2, postedNotifications.size)
  }

  @Test
  fun aPushForAnotherAccountIsIgnored() {
    receiveChatPushAs("bob")

    assertTrue(postedNotifications.isEmpty())
    assertTrue(ShadowLog.getLogsForTag("PushMessagingService").isEmpty())
  }

  @Test
  fun aMalformedPushIsLoggedWithoutPostingANotification() {
    receiveChatPushAs("alice", chat - "eventId")
    receiveChatPushAs("alice", chat - "recipientId")

    assertTrue(postedNotifications.isEmpty())
    assertEquals(
        List(2) { "Ignoring malformed household push" },
        ShadowLog.getLogsForTag("PushMessagingService").map { it.msg })
  }

  @Test
  @Config(shadows = [FailingNotificationManager::class])
  fun aChannelCreationFailureIsLoggedWithoutCrashingTheService() {
    receiveChatPushAs("alice")

    assertTrue(postedNotifications.isEmpty())
    val warning = ShadowLog.getLogsForTag("PushMessagingService").single()
    assertEquals("Unable to display household push", warning.msg)
    assertEquals("Channel unavailable", warning.throwable?.message)
  }

  @Implements(NotificationManager::class)
  class FailingNotificationManager : ShadowNotificationManager() {
    @Implementation
    override fun createNotificationChannel(channel: NotificationChannel) {
      throw IllegalStateException("Channel unavailable")
    }
  }

  private fun receiveChatPushAs(userId: String, data: Map<String, String> = chat) {
    val auth = mock(FirebaseAuth::class.java)
    val user = mock(FirebaseUser::class.java)
    `when`(user.uid).thenReturn(userId)
    `when`(auth.currentUser).thenReturn(user)
    val message = RemoteMessage.Builder("sharemate").setData(data).build()

    mockStatic(FirebaseAuth::class.java).use { firebase ->
      firebase.`when`<FirebaseAuth> { FirebaseAuth.getInstance() }.thenReturn(auth)
      Robolectric.setupService(PushMessagingService::class.java).onMessageReceived(message)
    }
  }

  @Test
  fun aNewTokenSchedulesTheRegistrationJob() {
    WorkManagerTestInitHelper.initializeTestWorkManager(context)

    Robolectric.setupService(PushMessagingService::class.java).onNewToken("token-1")

    val jobs =
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(PushTokenRefreshScheduler.WORK_NAME)
            .get()
    assertEquals(WorkInfo.State.ENQUEUED, jobs.single().state)
  }
}
