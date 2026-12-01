// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import android.app.Application
import android.util.Log
import com.android.sharemate.model.FirestoreCacheConfigurator
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore

/** Configures Firestore before an activity, worker, or push service can use it. */
class ShareMateApplication : Application() {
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
