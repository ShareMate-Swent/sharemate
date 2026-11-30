// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.incident

import com.android.sharemate.model.incident.IncidentReportSender
import java.io.File
import kotlinx.coroutines.CompletableDeferred

/** Records each report and finishes it only when the test completes [pending]. */
internal class FakeIncidentReportSender : IncidentReportSender {
  val calls = mutableListOf<Pair<String, File>>()
  var pending = CompletableDeferred<Boolean>()

  override suspend fun send(description: String, photo: File): Boolean {
    calls += description to photo
    return pending.await()
  }
}
