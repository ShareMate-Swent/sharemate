// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.incident

/**
 * Whether an incident report may be sent given the network (policy 1.4 and 3). The photo goes to
 * Storage, which has no offline queue, so sending is blocked offline. A network state that is not
 * known yet is treated as online: the failure message of the form stays the safety net.
 */
object IncidentSendAvailability {
  /** Whether the device is known to be offline; null (not known yet) is not offline. */
  fun isOffline(isOnline: Boolean?): Boolean = isOnline == false

  /**
   * Whether the send button is enabled: the form allows sending ([formAllowsSend]) and the device
   * is not known to be offline.
   */
  fun canSend(formAllowsSend: Boolean, isOnline: Boolean?): Boolean =
      formAllowsSend && !isOffline(isOnline)
}
