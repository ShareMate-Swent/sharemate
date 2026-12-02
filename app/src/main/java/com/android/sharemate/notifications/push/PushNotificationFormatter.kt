// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications.push

import android.content.res.Resources
import com.android.sharemate.R
import com.android.sharemate.notifications.AppNotification
import com.android.sharemate.notifications.AppNotificationType
import com.android.sharemate.ui.navigation.AppDeepLinks
import com.android.sharemate.ui.navigation.TopLevelDestination

/** Turns a data-only FCM payload into a localized notification for the signed-in recipient. */
internal class PushNotificationFormatter(private val resources: Resources) {
  fun format(data: Map<String, String>, userId: String?): AppNotification? {
    if (userId.isNullOrBlank() || data["recipientId"] != userId) return null
    val householdId = data["householdId"]?.takeIf(String::isNotBlank) ?: return null
    val eventId = data["eventId"]?.takeIf(String::isNotBlank) ?: return null
    val type = AppNotificationType.entries.firstOrNull { it.name == data["type"] } ?: return null
    val sender =
        data["senderName"]?.trim()?.takeIf { it.isNotEmpty() && '@' !in it }
            ?: resources.getString(R.string.chat_default_sender_name)
    val count = data["count"]?.toIntOrNull()?.takeIf { it > 0 }
    val (title, body, destination) =
        when (type) {
          AppNotificationType.CHAT_MESSAGE ->
              Triple(
                  resources.getString(R.string.notification_chat_title, sender),
                  preview(data["text"].orEmpty()),
                  TopLevelDestination.CHAT)
          AppNotificationType.FOOD_EATEN -> {
            count ?: return null
            Triple(
                resources.getQuantityString(R.plurals.notification_food_eaten_title, count, count),
                null,
                TopLevelDestination.CHAT)
          }
          AppNotificationType.ITEM_ADDED -> {
            val item = data["itemName"]?.trim()?.takeIf(String::isNotEmpty) ?: return null
            Triple(
                resources.getString(R.string.notification_item_added_title, sender, item),
                null,
                TopLevelDestination.FRIDGE)
          }
          AppNotificationType.RECEIPT_ADDED -> {
            count ?: return null
            Triple(
                resources.getQuantityString(
                    R.plurals.notification_receipt_added_title, count, sender, count),
                null,
                TopLevelDestination.FRIDGE)
          }
          AppNotificationType.EXPIRING_SOON,
          AppNotificationType.EXPIRED -> return null
        }
    return AppNotification(
        key = "${type.name}:$householdId:$eventId",
        type = type,
        title = title,
        text = body,
        deepLink = AppDeepLinks.uri(destination, householdId))
  }

  private fun preview(raw: String): String {
    val text = raw.trim().replace(WHITESPACE, " ")
    if (text.isEmpty()) return resources.getString(R.string.notification_chat_empty_preview)
    if (text.codePointCount(0, text.length) <= PREVIEW_LENGTH) return text
    val end = text.offsetByCodePoints(0, PREVIEW_LENGTH - 1)
    return resources.getString(R.string.notification_chat_truncated_preview, text.substring(0, end))
  }

  private companion object {
    const val PREVIEW_LENGTH = 120
    val WHITESPACE = Regex("\\s+")
  }
}
