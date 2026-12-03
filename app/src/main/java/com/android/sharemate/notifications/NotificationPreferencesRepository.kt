// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Notification switches are stored on this device, separately for each ShareMate account. */
interface NotificationPreferencesRepository {
  /** Returns the types explicitly muted by this account. Missing or invalid choices are enabled. */
  fun disabledTypes(userId: String): Set<AppNotificationType>

  /** Stores one switch change for all the given types of this account. */
  suspend fun setEnabled(userId: String, types: Set<AppNotificationType>, enabled: Boolean)
}

/** Stores account notification switches in this app's private Android preferences. */
class LocalNotificationPreferencesRepository(context: Context) : NotificationPreferencesRepository {
  private val writes = Mutex()
  private val preferences =
      context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

  /** Reads the current switches, treating any value other than Boolean false as enabled. */
  override fun disabledTypes(userId: String): Set<AppNotificationType> {
    val stored = preferences.all
    return AppNotificationType.entries.filterTo(mutableSetOf()) { stored[key(userId, it)] == false }
  }

  /** Writes a switch change off the main thread and logs a failure to persist it. */
  override suspend fun setEnabled(
      userId: String,
      types: Set<AppNotificationType>,
      enabled: Boolean,
  ) {
    // Finish queued writes even if the settings screen has already closed.
    withContext(NonCancellable) {
      writes.withLock {
        withContext<Unit>(Dispatchers.IO) {
          val editor = preferences.edit()
          for (type in types) {
            editor.putBoolean(key(userId, type), enabled)
          }
          if (!editor.commit()) {
            Log.w(TAG, "Unable to save notification preferences")
          }
        }
      }
    }
  }

  private fun key(userId: String, type: AppNotificationType) = "$userId:${type.name}"

  private companion object {
    const val TAG = "NotificationPreferences"
    const val FILE_NAME = "notification_type_preferences"
  }
}
