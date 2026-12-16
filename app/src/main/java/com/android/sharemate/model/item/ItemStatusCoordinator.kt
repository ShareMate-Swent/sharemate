// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import android.util.Log
import com.android.sharemate.model.chat.ChatRepository
import com.android.sharemate.model.chat.MessageType
import com.android.sharemate.model.chat.PendingFridgeActivity
import com.android.sharemate.model.chat.PendingFridgeActivityStore
import com.android.sharemate.model.household.FridgeType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val TAG = "ItemStatusCoordinator"
private const val ACTIVITY_SEND_FAILURE_MESSAGE = "Fridge activity message could not be sent"
private const val PENDING_ACTIVITY_ID_SEPARATOR = ':'

/**
 * Queues terminal item status changes and publishes confirmed shared-fridge activity.
 *
 * The owner supplies its current fridge items and forwards the existing sync snapshots. All calls
 * and callbacks run on the owner's main scope, for one user and household. The owner cancels that
 * scope and clears [confirmations] when it is destroyed.
 */
internal class ItemStatusCoordinator(
    private val itemRepository: ItemRepository,
    private val refusalExplainer: RefusedWriteExplainer,
    private val scope: CoroutineScope,
    private val confirmations: ItemWriteConfirmations,
    private val householdId: String,
    private val userId: String,
    private val fridgeType: FridgeType,
    private val chatRepository: ChatRepository?,
    private val activitySenderName: String,
    private val pendingActivityStore: PendingFridgeActivityStore?,
    private val currentItems: () -> List<Item>,
    private val onStatusError: (String) -> Unit,
    private val onRefusal: (RefusalReason, String, String) -> Unit,
) {
  private val latestStatusWrites = mutableMapOf<String, Any>()
  private val pendingActivityDispatches = mutableSetOf<String>()
  // Activities whose status write was issued by this coordinator: their own confirmation handler
  // publishes or drops them, so replay must not touch them while the write is in flight. Once the
  // handler is done the claim is released, so one that failed transiently is retried by the replay
  // of the next sync snapshot, such as the one a reconnect emits.
  private val inFlightActivityIds = mutableSetOf<String>()
  // Busy activities a sync snapshot had to skip. Each is replayed alone once it is free, so a
  // transient failure is retried even when the reconnect snapshot came during the send. Only a
  // snapshot records a skip, so retries never schedule each other.
  private val skippedActivityIds = mutableSetOf<String>()
  private var latestSync: FridgeSyncSnapshot? = null

  /** Replays durable activities using the same snapshot that supplies pending write metadata. */
  fun onFridgeSync(sync: FridgeSyncSnapshot, beforeReplay: () -> Unit = {}) {
    latestSync = sync
    beforeReplay()
    scope.launch { flushPendingActivities() }
  }

  /**
   * Queues a terminal [status] for an active [item] already accepted by the caller's screen guards.
   * [onSubmissionStarted] acquires the screen lock before the activity is claimed.
   * [onSubmissionFinished] releases it as soon as local submission ends.
   */
  fun changeStatus(
      item: Item,
      status: ItemStatus,
      onSubmissionStarted: () -> Unit = {},
      onSubmissionFinished: () -> Unit,
  ) {
    val itemId = item.id
    // Invalidate older confirmations as soon as this action is accepted, before launching it.
    val operation = Any()
    latestStatusWrites[itemId] = operation
    onSubmissionStarted()
    val pendingActivity = pendingActivity(itemId, item.name, status, item.sharing)
    // Claimed before anything is persisted so a concurrent replay never drops this entry.
    pendingActivity?.let { inFlightActivityIds += it.id }
    var confirmationTracked = false
    scope.launch {
      try {
        if (currentItems().none {
          it.id == itemId && it.householdId == householdId && it.status == ItemStatus.ACTIVE
        })
            return@launch
        pendingActivity?.let { persistPendingActivity(it) }
        when (val write = itemRepository.setItemStatus(itemId, status)) {
          is ItemWrite.Rejected -> {
            if (write.cause is CancellationException) throw write.cause
            pendingActivity?.let { removePendingActivity(it) }
            onStatusError(item.name)
          }
          is ItemWrite.Queued -> {
            confirmationTracked = true
            confirmations.track(
                write,
                onComplete = {
                  pendingActivity?.let {
                    inFlightActivityIds -= it.id
                    replayIfSkipped(it.id)
                  }
                },
                onFailure = {
                  scope.launch { pendingActivity?.let { removePendingActivity(it) } }
                  explainRefusal(itemId, item.name, operation)
                },
                onSuccess = {
                  if (latestStatusWrites[itemId] === operation) postActivity(itemId, status)
                })
          }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        pendingActivity?.let { removePendingActivity(it) }
        onStatusError(item.name)
      } finally {
        if (!confirmationTracked) pendingActivity?.let { inFlightActivityIds -= it.id }
        onSubmissionFinished()
      }
    }
  }

  /**
   * Publishes a confirmed action. A transient send failure keeps its entry, which the next sync
   * snapshot's replay retries.
   */
  private suspend fun postActivity(itemId: String, status: ItemStatus) {
    if (chatRepository == null) return
    val item =
        currentItems().firstOrNull { it.id == itemId && it.householdId == householdId }
            ?: run {
              removePendingActivity(buildPendingActivity(itemId, "", status))
              return
            }
    if (fridgeType != FridgeType.SHARED) return
    val expectedStatus = if (status == ItemStatus.EATEN) ItemStatus.EATEN else ItemStatus.DISCARDED
    if (item.status != expectedStatus || item.sharing != ItemSharing.SHARED) {
      removePendingActivity(buildPendingActivity(itemId, item.name, status))
      return
    }
    val pending = pendingActivity(itemId, item.name, status, item.sharing) ?: return
    sendPendingActivity(pending, item.name)
  }

  private fun pendingActivity(
      itemId: String,
      itemName: String,
      status: ItemStatus,
      sharing: ItemSharing,
  ): PendingFridgeActivity? {
    if (fridgeType != FridgeType.SHARED ||
        sharing != ItemSharing.SHARED ||
        itemId.isBlank() ||
        itemName.isBlank()) {
      return null
    }
    return buildPendingActivity(itemId, itemName.trim(), status)
  }

  private fun buildPendingActivity(
      itemId: String,
      itemName: String,
      status: ItemStatus,
  ): PendingFridgeActivity {
    val type = if (status == ItemStatus.EATEN) MessageType.EATEN else MessageType.THROWN
    return PendingFridgeActivity(
        id = "$itemId$PENDING_ACTIVITY_ID_SEPARATOR${type.name}",
        householdId = householdId,
        userId = userId,
        type = type,
        itemName = itemName,
    )
  }

  private suspend fun persistPendingActivity(activity: PendingFridgeActivity) {
    val store = pendingActivityStore ?: return
    try {
      store.save(activity)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, "Unable to persist pending fridge activity", failure)
    }
  }

  private suspend fun removePendingActivity(activity: PendingFridgeActivity) {
    val store = pendingActivityStore ?: return
    try {
      store.remove(activity)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, "Unable to remove pending fridge activity", failure)
    }
  }

  /**
   * Replays the queued activities against the latest snapshot, or only the one with [onlyId]. A
   * full replay records the busy activities it skips; a single retry leaves a busy one to the send
   * that holds it.
   */
  private suspend fun flushPendingActivities(onlyId: String? = null) {
    val store = pendingActivityStore ?: return
    if (fridgeType != FridgeType.SHARED) return
    val sync = latestSync ?: return
    try {
      store.list(householdId, userId).forEach { activity ->
        when {
          onlyId != null && activity.id != onlyId -> Unit
          !isActivityBusy(activity.id) -> replayPendingActivity(activity, sync)
          onlyId == null -> skippedActivityIds += activity.id
        }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, "Unable to load pending fridge activities", failure)
    }
  }

  /** Whether a status write or a send of this coordinator is still handling the activity. */
  private fun isActivityBusy(activityId: String) =
      activityId in inFlightActivityIds || activityId in pendingActivityDispatches

  /** Replays [activityId] alone once it is free, if a snapshot skipped it meanwhile. */
  private fun replayIfSkipped(activityId: String) {
    if (isActivityBusy(activityId) || !skippedActivityIds.remove(activityId)) return
    scope.launch { flushPendingActivities(onlyId = activityId) }
  }

  /**
   * Publishes [activity] only if [sync] shows its status confirmed by the server. An item whose
   * write is still unconfirmed keeps its entry; any other state means the action did not happen.
   */
  private suspend fun replayPendingActivity(
      activity: PendingFridgeActivity,
      sync: FridgeSyncSnapshot,
  ) {
    val itemId = activity.id.substringBefore(PENDING_ACTIVITY_ID_SEPARATOR)
    if (itemId in sync.pendingWriteIds) return
    val expectedStatus =
        when (activity.type) {
          MessageType.EATEN -> ItemStatus.EATEN
          MessageType.THROWN -> ItemStatus.DISCARDED
          else -> null
        }
    val item =
        expectedStatus?.let { status ->
          sync.confirmedItems.firstOrNull {
            it.id == itemId &&
                it.householdId == householdId &&
                it.status == status &&
                it.sharing == ItemSharing.SHARED
          }
        }
    if (item == null) {
      removePendingActivity(activity)
      return
    }
    sendPendingActivity(activity, item.name)
  }

  /** Sends [activity] and drops its entry, unless a transient failure keeps it for a retry. */
  private suspend fun sendPendingActivity(activity: PendingFridgeActivity, itemName: String) {
    val repository = chatRepository ?: return
    pendingActivityDispatches += activity.id
    try {
      // A null result is permanent: drop the entry. A thrown failure is transient: keep it.
      if (repository.sendActivity(
          activity.householdId,
          activity.userId,
          activitySenderName,
          activity.type,
          itemName,
          activityId = activity.id,
      ) == null) {
        Log.w(TAG, ACTIVITY_SEND_FAILURE_MESSAGE)
      }
      removePendingActivity(activity)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, ACTIVITY_SEND_FAILURE_MESSAGE, failure)
    } finally {
      pendingActivityDispatches -= activity.id
      replayIfSkipped(activity.id)
    }
  }

  // A superseded refusal must not start a read or publish a notice after one completes.
  private fun explainRefusal(itemId: String, name: String, operation: Any) {
    if (latestStatusWrites[itemId] !== operation) return
    scope.launch {
      val reason = refusalExplainer.explain(itemId, RefusedWrite.STATUS)
      if (latestStatusWrites[itemId] === operation) onRefusal(reason, itemId, name)
    }
  }

  /** Drops process-local operation identities after the owner's scope has been cancelled. */
  fun clear() {
    latestStatusWrites.clear()
  }
}
