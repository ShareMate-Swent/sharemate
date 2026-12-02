// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications.push

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.android.sharemate.notifications.AppNotificationChannel
import com.android.sharemate.notifications.AppNotificationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PushNotificationFormatterTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val formatter = PushNotificationFormatter(context.resources)
  private val chat =
      mapOf(
          "type" to "CHAT_MESSAGE",
          "recipientId" to "alice",
          "householdId" to "home",
          "eventId" to "message",
          "senderName" to "Inès",
          "text" to " Is there\n still milk? ")

  @Test
  fun displaysTheSenderAndPreviewOnTheChatChannel() {
    val notification = checkNotNull(formatter.format(chat, "alice"))

    assertEquals(AppNotificationType.CHAT_MESSAGE, notification.type)
    assertEquals(AppNotificationChannel.CHAT, notification.channel)
    assertEquals("Inès", notification.title)
    assertEquals("Is there still milk?", notification.text)
    assertEquals("sharemate://app/chat?householdId=home", notification.deepLink)
  }

  @Test
  fun truncatesLongMessagesWithoutSplittingAnEmoji() {
    val preview = checkNotNull(formatter.format(chat + ("text" to "🥕".repeat(121)), "alice")).text

    assertEquals("🥕".repeat(119) + "…", preview)
  }

  @Test
  fun usesResourceFallbacksForBlankMessagesAndNames() {
    val notification =
        checkNotNull(formatter.format(chat + mapOf("text" to "  \n ", "senderName" to ""), "alice"))

    assertEquals("Member", notification.title)
    assertEquals("New message", notification.text)
  }

  @Test
  fun routesGroupedActivityAndGroceriesToTheirDestinations() {
    val eaten =
        checkNotNull(
            formatter.format(chat + mapOf("type" to "FOOD_EATEN", "count" to "3"), "alice"))
    val receipt =
        checkNotNull(
            formatter.format(chat + mapOf("type" to "RECEIPT_ADDED", "count" to "2"), "alice"))
    val item =
        checkNotNull(
            formatter.format(chat + mapOf("type" to "ITEM_ADDED", "itemName" to "milk"), "alice"))

    assertEquals(AppNotificationChannel.FRIDGE_ACTIVITY, eaten.channel)
    assertEquals("3 items were marked as eaten", eaten.title)
    assertNull(eaten.text)
    assertEquals("sharemate://app/chat?householdId=home", eaten.deepLink)
    assertEquals("Inès added 2 items from a receipt", receipt.title)
    assertNull(receipt.text)
    assertEquals("Inès added milk", item.title)
    assertNull(item.text)
    assertEquals("sharemate://app/fridge?householdId=home", receipt.deepLink)
    assertEquals(receipt.deepLink, item.deepLink)
    assertEquals(3, setOf(eaten.key, receipt.key, item.key).size)
  }

  @Test
  fun ignoresInvalidPayloadsAndMessagesForAnotherAccount() {
    assertNull(formatter.format(chat, "bob"))
    assertNull(formatter.format(chat, null))
    assertNull(formatter.format(chat - "householdId", "alice"))
    assertNull(formatter.format(chat + ("type" to "FOOD_EATEN"), "alice"))
    assertNull(formatter.format(chat + ("type" to "EXPIRING_SOON"), "alice"))
  }
}
