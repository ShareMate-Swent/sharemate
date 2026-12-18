// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.incident

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.chat.Message
import com.android.sharemate.model.incident.IncidentReportSender
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.text.limitedTo
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Rules of the incident report form. Both a photo and a description are required, because the chat
 * rules and `ChatRepository.sendIncident` refuse an incident without either.
 */
object IncidentReportRules {
  /** Most characters of a description once trimmed; the same limit as a chat message. */
  const val MAX_DESCRIPTION_LENGTH = Message.MAX_TEXT_LENGTH

  /** Most characters the field keeps: more than the limit so the "too long" count still shows. */
  const val MAX_DESCRIPTION_INPUT_LENGTH = MAX_DESCRIPTION_LENGTH * TextLimits.OVERFLOW_FACTOR

  /** Whether [description] is not blank and at most [MAX_DESCRIPTION_LENGTH] once trimmed. */
  fun isValidDescription(description: String): Boolean = Message.isValidText(description)

  /** Whether [description] is longer than [MAX_DESCRIPTION_LENGTH] once trimmed. */
  fun isTooLong(description: String): Boolean =
      Message.normalizeText(description).length > MAX_DESCRIPTION_LENGTH

  /**
   * Whether the report can be sent: [photo] holds a confirmed attachment that is not being replaced
   * and [description] is valid.
   */
  fun canSend(description: String, photo: IncidentPhotoState): Boolean =
      photo.file != null && !photo.importing && isValidDescription(description)
}

/** Where one incident report is in its sending. */
enum class IncidentSendStatus {
  /** Not sent yet. */
  IDLE,

  /** Being sent; the form is locked so the report is sent once and its photo is kept. */
  SENDING,

  /** The last attempt failed; the draft is kept and the user can retry. */
  FAILED,

  /** Posted in the chat; the form can close. */
  SENT;

  /** Whether the draft can no longer change: it is being sent or already sent. */
  val locksDraft: Boolean
    get() = this == SENDING || this == SENT
}

/**
 * Holds one incident report draft and sends it with [sender]. Scope it to the form's navigation
 * entry, like [IncidentPhotoViewModel], so the draft survives rotation and is dropped when the form
 * closes. The form stays open while sending, so the photo is not deleted during the upload; leaving
 * the form cancels a report in progress.
 */
class IncidentReportViewModel(private val sender: IncidentReportSender) : ViewModel() {
  private val mutableDescription = MutableStateFlow("")
  private val mutableStatus = MutableStateFlow(IncidentSendStatus.IDLE)

  /** The description as typed, before trimming. */
  val description = mutableDescription.asStateFlow()

  /** Where the report is in its sending. */
  val status = mutableStatus.asStateFlow()

  /** Replaces the description with [text], unless the report is being sent or already sent. */
  fun onDescriptionChange(text: String) {
    if (!status.value.locksDraft) {
      mutableDescription.value = text.limitedTo(IncidentReportRules.MAX_DESCRIPTION_INPUT_LENGTH)
    }
  }

  /**
   * Sends the trimmed description with [photo]. Ignored while a send is in progress, once the
   * report is sent, or when the description is invalid, so a double tap never posts twice.
   */
  fun send(photo: File) {
    val text = Message.normalizeText(description.value)
    if (status.value.locksDraft || !IncidentReportRules.isValidDescription(text)) return
    mutableStatus.value = IncidentSendStatus.SENDING
    viewModelScope.launch {
      val sent =
          try {
            sender.send(text, photo)
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            false
          }
      mutableStatus.value = if (sent) IncidentSendStatus.SENT else IncidentSendStatus.FAILED
    }
  }
}
