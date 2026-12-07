// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.incident

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests of [IncidentSendAvailability]: offline blocks, unknown and online do not. */
class IncidentSendAvailabilityTest {
  @Test fun offlineIsOffline() = assertTrue(IncidentSendAvailability.isOffline(false))

  @Test fun onlineIsNotOffline() = assertFalse(IncidentSendAvailability.isOffline(true))

  @Test fun unknownIsNotOffline() = assertFalse(IncidentSendAvailability.isOffline(null))

  @Test
  fun validFormCanSendOnlineAndWhenUnknown() {
    assertTrue(IncidentSendAvailability.canSend(true, true))
    assertTrue(IncidentSendAvailability.canSend(true, null))
  }

  @Test
  fun validFormCannotSendOffline() = assertFalse(IncidentSendAvailability.canSend(true, false))

  @Test
  fun invalidFormCannotSendWhateverTheNetwork() {
    listOf(true, false, null).forEach { assertFalse(IncidentSendAvailability.canSend(false, it)) }
  }
}
