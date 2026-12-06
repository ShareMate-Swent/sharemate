// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

/**
 * What the app tells the user about its link with the server (policy 4). It is decided in one
 * place, [SyncStatusMonitor]; screens only read it and never decide on their own.
 */
sealed interface SyncStatus {
  /** Nothing to report: the connection is usable and no local write is waiting. */
  data object Online : SyncStatus

  /** The connection is usable and at least one local write has not been confirmed yet. */
  data object Syncing : SyncStatus

  /** There is no usable connection; reads come from the cache and writes are queued. */
  data object Offline : SyncStatus
}

/** Whether the app can reach the server, which is the opposite of [SyncStatus.Offline]. */
val SyncStatus.isOnline: Boolean
  get() = this !is SyncStatus.Offline
