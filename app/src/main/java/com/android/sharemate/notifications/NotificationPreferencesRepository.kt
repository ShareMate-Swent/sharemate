// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications

import android.content.Context

/** Notification switches are stored on this device, separately for each ShareMate account. */
interface NotificationPreferencesRepository {
  fun disabledTypes(userId: String): Set<AppNotificationType>

  fun setEnabled(userId: String, types: Set<AppNotificationType>, enabled: Boolean)
}

class LocalNotificationPreferencesRepository(context: Context) : NotificationPreferencesRepository {
  private val preferences =
      context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

  override fun disabledTypes(userId: String): Set<AppNotificationType> {
    val stored = preferences.all
    return AppNotificationType.entries.filterTo(mutableSetOf()) { stored[key(userId, it)] == false }
  }

  override fun setEnabled(userId: String, types: Set<AppNotificationType>, enabled: Boolean) {
    val editor = preferences.edit()
    for (type in types) {
      editor.putBoolean(key(userId, type), enabled)
    }
    editor.apply()
  }

  private fun key(userId: String, type: AppNotificationType) = "$userId:${type.name}"

  private companion object {
    const val FILE_NAME = "notification_type_preferences"
  }
}
