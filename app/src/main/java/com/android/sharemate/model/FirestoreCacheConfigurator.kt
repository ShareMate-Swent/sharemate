// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings

/** The persistent Firestore cache threshold, matching the Android SDK default of 100 MiB. */
internal const val FIRESTORE_CACHE_SIZE_BYTES = 100L * 1024 * 1024

/**
 * Applies persistent cache settings once, before the injected Firestore instance is used.
 *
 * The size is an approximate cleanup threshold. Firestore may remove older cached documents after
 * reaching it, but never pending writes. If settings are rejected because the instance was already
 * used, the failure is logged and the SDK's default persistent cache remains available.
 */
class FirestoreCacheConfigurator(
    private val firestore: FirebaseFirestore,
    private val logFailure: (IllegalStateException) -> Unit,
) {
  private var attempted = false

  /**
   * Applies the settings on the first call; subsequent calls do nothing, including after failure.
   */
  @Synchronized
  fun configure() {
    if (attempted) return
    attempted = true
    val cache =
        PersistentCacheSettings.newBuilder().setSizeBytes(FIRESTORE_CACHE_SIZE_BYTES).build()
    val settings = FirebaseFirestoreSettings.Builder().setLocalCacheSettings(cache).build()
    try {
      firestore.firestoreSettings = settings
    } catch (error: IllegalStateException) {
      logFailure(error)
    }
  }
}
