// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications.expiration

import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.notifications.AppNotification
import com.android.sharemate.notifications.AppNotificationType
import com.android.sharemate.notifications.NotificationPreferencesRepository
import com.android.sharemate.notifications.NotificationRecipientProvider
import com.android.sharemate.notifications.NotificationSource
import com.android.sharemate.ui.navigation.AppDeepLinks
import com.android.sharemate.ui.navigation.TopLevelDestination
import java.time.LocalDate
import kotlinx.coroutines.flow.first

/**
 * Sends one fridge reminder for all expired and soon-to-expire items that are due. If the user's
 * preferences cannot be read, the reminder uses the default preferences.
 */
class ExpirationNotificationSource(
    private val itemRepository: ItemRepository,
    private val recipientProvider: NotificationRecipientProvider,
    private val preferencesProvider: ExpirationPreferencesProvider,
    private val notificationPreferences: NotificationPreferencesRepository,
    private val formatter: ExpirationNotificationFormatter,
    private val today: () -> LocalDate = { LocalDate.now() },
) : NotificationSource {

  override suspend fun dueNotifications(): List<AppNotification> {
    val recipient = recipientProvider.current() ?: return emptyList()
    val type = AppNotificationType.EXPIRATION
    if (type in notificationPreferences.disabledTypes(recipient.userId)) return emptyList()
    val items = itemRepository.getFridgeItems(recipient.householdId, recipient.userId).first()
    val preferences = preferencesProvider.get(recipient.userId)
    val summary = ExpirationSummary.of(items, today(), preferences)
    // The user may mute reminders while the fridge or reminder settings are loading.
    if (summary.isEmpty || type in notificationPreferences.disabledTypes(recipient.userId)) {
      return emptyList()
    }
    val text = formatter.format(summary)
    return listOf(
        AppNotification(
            key = "expiration",
            type = type,
            title = text.title,
            text = text.text,
            deepLink = AppDeepLinks.uri(TopLevelDestination.FRIDGE, recipient.householdId)))
  }
}
