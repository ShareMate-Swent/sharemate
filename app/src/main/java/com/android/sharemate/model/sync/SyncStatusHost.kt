// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

/**
 * Owner of the sync status objects for the whole life of the process. They must outlive any
 * activity: a ViewModel that is kept across a rotation keeps reporting to the tracker it was given,
 * and the monitor keeps its state and its network callback while the activity is recreated.
 */
interface SyncStatusHost {
  /** What the active listeners report; shared by every activity of the process. */
  val pendingWriteTracker: PendingWriteTracker

  /** The one class that decides [SyncStatus]; reads [pendingWriteTracker]. */
  val syncStatusMonitor: SyncStatusMonitor
}
