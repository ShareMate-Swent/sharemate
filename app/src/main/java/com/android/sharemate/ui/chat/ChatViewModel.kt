// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.chat.ChatRepository
import com.android.sharemate.model.chat.Message
import com.android.sharemate.model.incident.IncidentPhotoReference
import com.android.sharemate.model.incident.IncidentPhotoRepository
import com.android.sharemate.model.profile.UserProfileRepository
import com.android.sharemate.model.profile.supportedPhotoUrl
import com.android.sharemate.ui.PendingIndicators
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the chat screen shows.
 *
 * @property messages The household's messages, oldest first.
 * @property isLoading Whether the first snapshot has not arrived yet.
 * @property draft The text being typed.
 * @property isSending Whether a message is being submitted locally.
 * @property error A loading failure or a failure to queue the draft.
 * @property memberPhotos Profile photo URL of each household member who has a supported one, by
 *   uid.
 * @property incidentPhotos Incident photos requested by the chat, by Storage path, oldest change
 *   first. At most [ChatViewModel.MAX_LOADED_INCIDENT_PHOTOS] are kept downloaded.
 * @property hasRejectedSend A queued text was rejected by the server. Visible until the next send.
 */
data class ChatUiState(
    val messages: List<Message> = emptyList(),
    val isLoading: Boolean = true,
    val draft: String = "",
    val isSending: Boolean = false,
    val error: ChatError? = null,
    val memberPhotos: Map<String, String> = emptyMap(),
    val incidentPhotos: Map<String, IncidentPhotoLoad> = emptyMap(),
    val hasRejectedSend: Boolean = false,
) {
  val canSend: Boolean
    get() = !isSending && Message.isValidText(draft)
}

/** Where the photo of one incident card is in its loading. */
sealed interface IncidentPhotoLoad {
  /** Being downloaded. */
  data object Loading : IncidentPhotoLoad

  /** Downloaded; [bytes] is the image as stored. */
  class Loaded(val bytes: ByteArray) : IncidentPhotoLoad

  /** Could not be downloaded; the card shows a placeholder. */
  data object Failed : IncidentPhotoLoad
}

enum class ChatError {
  LOAD_FAILED,
  SEND_FAILED
}

/**
 * Streams the household chat and sends messages as the current user.
 *
 * It also follows the members' profiles to show their photos next to their messages. Photos are
 * optional: messages never wait for them, and a profile failure only leaves the photos out. Photos
 * from sources ShareMate does not support are dropped (see [supportedPhotoUrl]).
 *
 * @param sendFailures Routes server refusals even after this screen leaves the back stack.
 * @param profileRepository Source of the members' photos; null shows no photos.
 * @param photoBucket Storage bucket of uploaded profile photos; null keeps Google photos only.
 * @param incidentPhotoRepository Source of the incident photos; null shows placeholders.
 * @param nowMillis Monotonic clock in milliseconds for the sending indicators, for example
 *   `SystemClock::elapsedRealtime`.
 */
class ChatViewModel(
    private val chatRepository: ChatRepository,
    private val householdId: String,
    val userId: String,
    private val userName: String,
    private val sendFailures: ChatSendFailures,
    private val profileRepository: UserProfileRepository? = null,
    private val photoBucket: String? = null,
    private val incidentPhotoRepository: IncidentPhotoRepository? = null,
    nowMillis: () -> Long,
) : ViewModel() {
  private val mutableState = MutableStateFlow(ChatUiState())
  val state: StateFlow<ChatUiState> = mutableState.asStateFlow()
  private var draftRevision = 0L

  /**
   * Sending indicators of the messages not yet confirmed by the server, shown only after
   * [com.android.sharemate.ui.SYNC_INDICATOR_DELAY_MS] and only while their row is on screen.
   */
  val pendingIndicators = PendingIndicators(viewModelScope, nowMillis)

  init {
    viewModelScope.launch {
      chatRepository
          .observeMessages(householdId)
          .catch {
            // No confirmation can arrive any more, so pending rows keep their sending indicator
            // rather than looking confirmed.
            mutableState.update { it.copy(isLoading = false, error = ChatError.LOAD_FAILED) }
          }
          .collect { messages ->
            // A rejected message leaves the snapshot, so its indicator is removed here too.
            pendingIndicators.update(messages.filter { it.isPending }.mapTo(HashSet()) { it.id })
            mutableState.update {
              it.copy(
                  messages = messages,
                  isLoading = false,
                  error = it.error.takeIf { error -> error == ChatError.SEND_FAILED })
            }
          }
    }
    profileRepository?.let(::observePhotos)
  }

  private fun observePhotos(repository: UserProfileRepository) {
    viewModelScope.launch {
      try {
        repository.observeMembers(householdId).collect { profiles ->
          val photos =
              profiles
                  .mapNotNull { profile ->
                    supportedPhotoUrl(profile.photoUrl, profile.uid, photoBucket)?.let {
                      profile.uid to it
                    }
                  }
                  .toMap()
          mutableState.update { it.copy(memberPhotos = photos) }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        // The photos may be stale (a member may have left), so drop them: avatars fall back to
        // initials and the chat stays usable.
        mutableState.update { it.copy(memberPhotos = emptyMap()) }
      }
    }
  }

  /**
   * Downloads the incident photo at [reference] once, when its card is first shown. A failure is
   * kept, so the card shows a placeholder instead of retrying while it scrolls in and out. Only the
   * [MAX_LOADED_INCIDENT_PHOTOS] most recently downloaded photos stay in memory; an older one is
   * dropped and downloaded again if its card is shown again.
   */
  fun loadIncidentPhoto(reference: IncidentPhotoReference) {
    val path = reference.path
    if (path in mutableState.value.incidentPhotos) return
    val repository = incidentPhotoRepository
    if (repository == null) {
      setIncidentPhoto(path, IncidentPhotoLoad.Failed)
      return
    }
    setIncidentPhoto(path, IncidentPhotoLoad.Loading)
    viewModelScope.launch {
      val load =
          try {
            repository
                .load(reference)
                .fold({ IncidentPhotoLoad.Loaded(it) }, { IncidentPhotoLoad.Failed })
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            IncidentPhotoLoad.Failed
          }
      setIncidentPhoto(path, load)
    }
  }

  private fun setIncidentPhoto(path: String, load: IncidentPhotoLoad) {
    mutableState.update { state ->
      // Moved to the end, so the photo just set is the newest and never the one dropped.
      val photos = state.incidentPhotos - path + (path to load)
      val loaded = photos.filterValues { it is IncidentPhotoLoad.Loaded }.keys
      val dropped = loaded.take((loaded.size - MAX_LOADED_INCIDENT_PHOTOS).coerceAtLeast(0))
      state.copy(incidentPhotos = photos - dropped.toSet())
    }
  }

  /** Updates the draft, cut to [Message.MAX_TEXT_LENGTH], and clears a failure to queue it. */
  fun onDraftChange(text: String) {
    draftRevision++
    mutableState.update {
      it.copy(
          draft = text.take(Message.MAX_TEXT_LENGTH),
          error = it.error.takeIf { error -> error == ChatError.LOAD_FAILED })
    }
  }

  internal fun observeSendFailures(): () -> Unit =
      sendFailures.observe(userId, householdId) {
        mutableState.update { it.copy(hasRejectedSend = true) }
      }

  /**
   * Submits a valid draft, keeping it if the request cannot be queued. Once queued, a later refusal
   * leaves the current draft alone and stays visible through edits until another send starts.
   */
  fun send() {
    val current = mutableState.value
    if (!current.canSend) return
    val text = current.draft
    val submittedRevision = draftRevision
    mutableState.update { it.copy(isSending = true, error = null, hasRejectedSend = false) }
    viewModelScope.launch {
      try {
        val write = chatRepository.sendMessage(householdId, userId, userName, text)
        mutableState.update {
          if (write == null) it.copy(error = ChatError.SEND_FAILED)
          else it.copy(draft = if (draftRevision == submittedRevision) "" else it.draft)
        }
        if (write != null) sendFailures.track(userId, householdId, write)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        mutableState.update { it.copy(error = ChatError.SEND_FAILED) }
      } finally {
        mutableState.update { it.copy(isSending = false) }
      }
    }
  }

  companion object {
    /**
     * Most incident photos kept downloaded at once. A photo is at most 5 MiB, so this bounds the
     * memory of a long chat history while keeping the cards on screen loaded.
     */
    const val MAX_LOADED_INCIDENT_PHOTOS = 8
  }
}
