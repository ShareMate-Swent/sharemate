// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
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
  fun anIncidentNamesItsReporterAndPreviewsTheDescriptionInTheChat() {
    val incident = chat + mapOf("messageType" to "INCIDENT", "text" to " The sink\n is leaking ")
    val notification = checkNotNull(formatter.format(incident, "alice"))

    assertEquals(AppNotificationType.CHAT_MESSAGE, notification.type)
    assertEquals(AppNotificationChannel.CHAT, notification.channel)
    assertEquals("Inès reported an incident", notification.title)
    assertEquals("The sink is leaking", notification.text)
    assertEquals("sharemate://app/chat?householdId=home", notification.deepLink)
  }

  @Test
  fun anIncidentFromAnUnnamedReporterUsesTheMemberFallback() {
    val incident = chat + mapOf("messageType" to "INCIDENT", "senderName" to " ")

    assertEquals("Member reported an incident", formatter.format(incident, "alice")?.title)
  }

  @Test
  fun aTextOrUnknownMessageTypeKeepsTheSenderAsTitle() {
    for (messageType in listOf("TEXT", "SOMETHING_NEW")) {
      val notification = formatter.format(chat + ("messageType" to messageType), "alice")

      assertEquals("Inès", notification?.title)
    }
  }

  @Test
  fun preservesMessagesUpTo120CodePoints() {
    for (length in listOf(119, 120)) {
      val message = "🥕".repeat(length)
      val notification = checkNotNull(formatter.format(chat + ("text" to message), "alice"))

      assertEquals(message, notification.text)
    }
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
  fun usesResourceFallbacksForAnEmailSenderAndMissingMessage() {
    val payload = (chat - "text") + ("senderName" to "alice@example.org")
    val notification = checkNotNull(formatter.format(payload, "alice"))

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
    for (field in listOf("recipientId", "householdId", "eventId", "type")) {
      assertNull("Missing $field", formatter.format(chat - field, "alice"))
      assertNull("Blank $field", formatter.format(chat + (field to " "), "alice"))
    }
    assertNull(formatter.format(chat + ("type" to "EXPIRATION"), "alice"))
  }

  @Test
  fun ignoresFridgeActivityWithMissingOrInvalidDetails() {
    val itemAdded = chat + ("type" to "ITEM_ADDED")
    assertNull(formatter.format(itemAdded, "alice"))
    assertNull(formatter.format(itemAdded + ("itemName" to " "), "alice"))

    for (type in listOf("FOOD_EATEN", "RECEIPT_ADDED")) {
      val payload = chat + ("type" to type)
      assertNull(formatter.format(payload, "alice"))
      for (count in listOf("0", "many")) {
        assertNull(
            "Invalid count $count for $type",
            formatter.format(payload + ("count" to count), "alice"))
      }
    }
  }
}
