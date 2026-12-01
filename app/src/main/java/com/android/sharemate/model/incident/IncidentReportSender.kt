// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.incident

import android.util.Log
import com.android.sharemate.model.chat.ChatRepository
import java.io.File
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends one incident report to the household chat. The incident form calls it while it stays open,
 * so the photo file it passes stays valid until [send] returns. Use one instance per report draft,
 * and never call [send] again before the previous call returns: an implementation may keep what
 * already succeeded for the retry.
 */
fun interface IncidentReportSender {
  /**
   * Sends [description] with the photo in [photo]. Returns true once the incident message is
   * posted, false if the upload or the post failed and the user may retry. The caller keeps [photo]
   * until this returns; it is never modified or deleted here.
   */
  suspend fun send(description: String, photo: File): Boolean
}

/**
 * Uploads the photo with [photos], then posts the incident with [chat] as [senderId] in
 * [householdId]. Firebase Storage keeps retrying an upload for minutes while offline, so an upload
 * longer than [uploadTimeoutMs] fails and the user can retry. A successful upload is kept: if only
 * the post fails, the retry posts again with the same photo instead of uploading it again. A new
 * photo (another file) is uploaded again. Failures are logged and returned as false, so the form
 * shows them.
 */
class ChatIncidentReportSender(
    private val photos: IncidentPhotoRepository,
    private val chat: ChatRepository,
    private val householdId: String,
    private val senderId: String,
    private val senderName: String,
    private val uploadTimeoutMs: Long = UPLOAD_TIMEOUT_MS,
) : IncidentReportSender {
  /** The last photo file uploaded and where it is stored, reused while that file is sent again. */
  private var uploaded: Pair<File, IncidentPhotoReference>? = null

  override suspend fun send(description: String, photo: File): Boolean {
    val reference = uploaded?.takeIf { it.first == photo }?.second ?: upload(photo) ?: return false
    val posted =
        chat.sendIncident(householdId, senderId, senderName, description, reference) != null
    if (!posted) Log.w(TAG, "Incident post failed; a retry reuses the uploaded photo")
    return posted
  }

  private suspend fun upload(photo: File): IncidentPhotoReference? {
    val result = withTimeoutOrNull(uploadTimeoutMs) { photos.upload(householdId, senderId, photo) }
    val reference = result?.getOrNull()
    if (reference == null) {
      Log.w(TAG, "Incident photo upload failed or timed out", result?.exceptionOrNull())
    } else {
      uploaded = photo to reference
    }
    return reference
  }

  private companion object {
    const val TAG = "IncidentReportSender"
  }
}

/**
 * Longest wait for the photo upload before the report fails: enough for 5 MiB on a slow network.
 */
const val UPLOAD_TIMEOUT_MS = 30_000L
