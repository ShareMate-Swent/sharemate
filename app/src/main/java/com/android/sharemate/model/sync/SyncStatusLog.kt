// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

/** Receives an error of the sync status machinery so that it is logged, never swallowed. */
typealias SyncErrorLogger = (message: String, error: Throwable) -> Unit

/** Log tag and messages of the sync status machinery, defined once. */
object SyncStatusLog {
  /** Tag of every log line of the sync status machinery. */
  const val TAG = "SyncStatus"

  /** The Android network state cannot be read; the snapshot metadata alone is used instead. */
  const val NETWORK_UNREADABLE = "Network state unreadable; falling back to snapshot metadata"

  /** Waiting for the pending writes failed; it is asked again at the next reconnection. */
  const val PENDING_WAIT_FAILED = "Waiting for pending writes failed; retrying at reconnection"
}
