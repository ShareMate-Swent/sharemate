// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications

internal class FakeNotificationPreferencesRepository : NotificationPreferencesRepository {
  private val disabledByUser = mutableMapOf<String, Set<AppNotificationType>>()

  override fun disabledTypes(userId: String): Set<AppNotificationType> =
      disabledByUser[userId].orEmpty()

  override suspend fun setEnabled(
      userId: String,
      types: Set<AppNotificationType>,
      enabled: Boolean,
  ) {
    val disabled = disabledTypes(userId)
    disabledByUser[userId] = if (enabled) disabled - types else disabled + types
  }
}
