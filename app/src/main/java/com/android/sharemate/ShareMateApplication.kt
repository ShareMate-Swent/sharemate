// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate

import android.app.Application
import android.util.Log
import com.android.sharemate.model.FirestoreCacheConfigurator
import com.android.sharemate.model.auth.captureSessionGuard
import com.android.sharemate.model.catalog.FoodCatalog
import com.android.sharemate.model.household.LeftHouseholdMemory
import com.android.sharemate.model.image.CommonsFoodImageRepository
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.image.ReceiptItemImages
import com.android.sharemate.model.recipes.OutlivingRecipeFavorites
import com.android.sharemate.model.recipes.RecipeFavoritesRepository
import com.android.sharemate.model.recipes.SharedPreferencesRecipeFavorites
import com.android.sharemate.model.sync.AndroidNetworkStatusSource
import com.android.sharemate.model.sync.FirestorePendingWritesWaiter
import com.android.sharemate.model.sync.OFFLINE_BANNER_DEBOUNCE_MS
import com.android.sharemate.model.sync.PendingWriteTracker
import com.android.sharemate.model.sync.SyncStatusHost
import com.android.sharemate.model.sync.SyncStatusLog
import com.android.sharemate.model.sync.SyncStatusMonitor
import com.android.sharemate.notifications.LocalNotificationPreferencesRepository
import com.android.sharemate.notifications.NotificationPreferencesRepository
import com.android.sharemate.notifications.push.ForegroundChat
import com.android.sharemate.ui.SYNC_INDICATOR_DELAY_MS
import com.android.sharemate.ui.receipts.ExpenseRecordings
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Owns app-scoped dependencies, configures Firestore at startup, and owns the sync status objects,
 * which must outlive every activity (see [SyncStatusHost]).
 */
open class ShareMateApplication : Application(), SyncStatusHost {
  internal open val notificationPreferences: NotificationPreferencesRepository by lazy {
    LocalNotificationPreferencesRepository(this)
  }

  internal val foregroundChat = ForegroundChat()

  /**
   * The households each user left during this process. It lives here, not in an activity, because a
   * rotation creates a new activity while the household gate keeps the repository of the old one:
   * both must read and write the same memory (#691).
   */
  internal val leftHouseholds = LeftHouseholdMemory()

  /**
   * Favourite recipes on this device. App-scoped so every screen and every activity after a
   * rotation share one in-memory state per user and household.
   */
  internal val recipeFavorites by lazy { SharedPreferencesRecipeFavorites(this, Dispatchers.IO) }

  /** Bundled food metadata shared by forms that need offline lookup. */
  internal val foodCatalog by lazy { FoodCatalog.fromAssets(this) }

  private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  /**
   * Favourite recipes of [userId] in [householdId]. Writes run in the process scope, so a star
   * tapped just before leaving a screen is still saved.
   */
  internal fun recipeFavoritesFor(userId: String, householdId: String): RecipeFavoritesRepository =
      OutlivingRecipeFavorites(recipeFavorites.bind(userId, householdId), processScope)

  internal val foodImageSelector by lazy {
    FoodImageSelector(CommonsFoodImageRepository(), foodCatalog)
  }

  /** Receipt images can be added after navigation or when a worker replays a receipt. */
  internal val receiptItemImages by lazy {
    ReceiptItemImages(processScope, foodCatalog) { ownerId ->
      FirebaseAuth.getInstance().captureSessionGuard(ownerId)
    }
  }

  /** Expense recordings can outlive the receipt screen within the same sign-in (issue #627). */
  internal val expenseRecordings by lazy {
    ExpenseRecordings(processScope) { userId ->
      FirebaseAuth.getInstance().captureSessionGuard(userId)
    }
  }

  override val pendingWriteTracker: PendingWriteTracker by lazy { PendingWriteTracker() }

  override val syncStatusMonitor: SyncStatusMonitor by lazy {
    SyncStatusMonitor(
        network = AndroidNetworkStatusSource(this, ::logSyncError),
        tracker = pendingWriteTracker,
        waiter = FirestorePendingWritesWaiter { FirebaseFirestore.getInstance() },
        scope = processScope,
        offlineDelayMs = OFFLINE_BANNER_DEBOUNCE_MS,
        syncingDelayMs = SYNC_INDICATOR_DELAY_MS,
        logError = ::logSyncError)
  }

  private fun logSyncError(message: String, error: Throwable) {
    Log.w(SyncStatusLog.TAG, message, error)
  }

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
