// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import android.app.Application
import android.util.Log
import com.android.sharemate.model.FirestoreCacheConfigurator
import com.android.sharemate.notifications.LocalNotificationPreferencesRepository
import com.android.sharemate.notifications.NotificationPreferencesRepository
import com.android.sharemate.notifications.push.ForegroundChat
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore

/** Owns app-scoped dependencies and configures Firestore at startup. */
open class ShareMateApplication : Application() {
  internal open val notificationPreferences: NotificationPreferencesRepository by lazy {
    LocalNotificationPreferencesRepository(this)
  }

  internal val foregroundChat = ForegroundChat()

  override fun onCreate() {
    super.onCreate()
    if (FirebaseApp.initializeApp(this) == null) {
      Log.w("FirestoreCache", "Firebase is unavailable; cache configuration skipped")
      return
    }
    FirestoreCacheConfigurator(FirebaseFirestore.getInstance()) { error ->
          Log.e(
              "FirestoreCache",
              "Could not configure persistent cache; keeping existing Firestore settings",
              error)
        }
        .configure()
  }
}
