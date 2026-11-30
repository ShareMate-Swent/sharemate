// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.incident

import com.android.sharemate.model.chat.ChatRepository
import java.io.File
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends one incident report to the household chat. The incident form calls it while it stays open,
 * so the photo file it passes stays valid until [send] returns.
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
 * longer than [uploadTimeoutMs] fails and the user can retry. A retry uploads the photo again;
 * keeping a successful upload for the retry of the post is issue #362.
 */
class ChatIncidentReportSender(
    private val photos: IncidentPhotoRepository,
    private val chat: ChatRepository,
    private val householdId: String,
    private val senderId: String,
    private val senderName: String,
    private val uploadTimeoutMs: Long = UPLOAD_TIMEOUT_MS,
) : IncidentReportSender {
  override suspend fun send(description: String, photo: File): Boolean {
    val upload = withTimeoutOrNull(uploadTimeoutMs) { photos.upload(householdId, senderId, photo) }
    val reference = upload?.getOrNull() ?: return false
    return chat.sendIncident(householdId, senderId, senderName, description, reference) != null
  }
}

/**
 * Longest wait for the photo upload before the report fails: enough for 5 MiB on a slow network.
 */
const val UPLOAD_TIMEOUT_MS = 30_000L
