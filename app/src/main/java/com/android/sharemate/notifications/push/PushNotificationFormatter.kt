// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications.push

import android.content.res.Resources
import com.android.sharemate.R
import com.android.sharemate.model.chat.MessageType
import com.android.sharemate.notifications.AppNotification
import com.android.sharemate.notifications.AppNotificationType
import com.android.sharemate.ui.navigation.AppDeepLinks
import com.android.sharemate.ui.navigation.TopLevelDestination

/** Turns a data-only FCM payload into a localized notification for the signed-in recipient. */
internal class PushNotificationFormatter(private val resources: Resources) {
  /** Formats a valid push for [userId], returning null for other recipients or unsupported data. */
  fun format(data: Map<String, String>, userId: String?): AppNotification? {
    if (userId.isNullOrBlank() || data[RECIPIENT_ID] != userId) return null
    val householdId = data[HOUSEHOLD_ID]?.takeIf(String::isNotBlank) ?: return null
    val eventId = data[EVENT_ID]?.takeIf(String::isNotBlank) ?: return null
    val type = AppNotificationType.entries.firstOrNull { it.name == data[TYPE] } ?: return null
    val content =
        when (type) {
          AppNotificationType.CHAT_MESSAGE -> chatContent(data)
          AppNotificationType.FOOD_EATEN -> eatenContent(data)
          AppNotificationType.ITEM_ADDED -> itemContent(data)
          AppNotificationType.RECEIPT_ADDED -> receiptContent(data)
          AppNotificationType.EXPIRATION -> null
        } ?: return null
    return AppNotification(
        key = "${type.name}:$householdId:$eventId",
        type = type,
        title = content.title,
        text = content.text,
        deepLink = AppDeepLinks.uri(content.destination, householdId))
  }

  private data class Content(
      val title: String,
      val destination: TopLevelDestination,
      val text: String? = null,
  )

  /**
   * A chat message shows its sender and a preview. An incident reuses it, with a title saying who
   * reported it and its description as the preview.
   */
  private fun chatContent(data: Map<String, String>): Content {
    val title =
        if (data[MESSAGE_TYPE] == MessageType.INCIDENT.name) {
          resources.getString(R.string.notification_incident_title, sender(data))
        } else {
          sender(data)
        }
    return Content(title, TopLevelDestination.CHAT, preview(data[TEXT].orEmpty()))
  }

  private fun eatenContent(data: Map<String, String>): Content? {
    val count = positiveCount(data) ?: return null
    return Content(
        resources.getQuantityString(R.plurals.notification_food_eaten_title, count, count),
        TopLevelDestination.CHAT)
  }

  private fun itemContent(data: Map<String, String>): Content? {
    val item = data[ITEM_NAME]?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return Content(
        resources.getString(R.string.notification_item_added_title, sender(data), item),
        TopLevelDestination.FRIDGE)
  }

  private fun receiptContent(data: Map<String, String>): Content? {
    val count = positiveCount(data) ?: return null
    return Content(
        resources.getQuantityString(
            R.plurals.notification_receipt_added_title, count, sender(data), count),
        TopLevelDestination.FRIDGE)
  }

  private fun sender(data: Map<String, String>) =
      data[SENDER_NAME]?.trim()?.takeIf { it.isNotEmpty() && EMAIL_SEPARATOR !in it }
          ?: resources.getString(R.string.chat_default_sender_name)

  private fun positiveCount(data: Map<String, String>) =
      data[COUNT]?.toIntOrNull()?.takeIf { it > 0 }

  private fun preview(raw: String): String {
    val text = raw.trim().replace(WHITESPACE, " ")
    if (text.isEmpty()) return resources.getString(R.string.notification_chat_empty_preview)
    if (text.codePointCount(0, text.length) <= PREVIEW_LENGTH) return text
    val end = text.offsetByCodePoints(0, PREVIEW_LENGTH - 1)
    return resources.getString(R.string.notification_chat_truncated_preview, text.substring(0, end))
  }

  companion object {
    // Payload fields mirror functions/household-notifications.js.
    const val RECIPIENT_ID = "recipientId"
    const val HOUSEHOLD_ID = "householdId"
    private const val EVENT_ID = "eventId"
    private const val TYPE = "type"
    private const val MESSAGE_TYPE = "messageType"
    private const val SENDER_NAME = "senderName"
    private const val COUNT = "count"
    private const val TEXT = "text"
    private const val ITEM_NAME = "itemName"
    private const val EMAIL_SEPARATOR = '@'
    private const val PREVIEW_LENGTH = 120
    private val WHITESPACE = Regex("\\s+")
  }
}
