package com.android.sharemate.ui.chat

import androidx.annotation.MainThread
import com.android.sharemate.model.chat.QueuedChatMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Routes text refusals for this app process. Pending writes hold only their account and household
 * IDs, so they can outlive the chat screen. Refusals wait until the activity can show them.
 */
class ChatSendFailures {
  private data class Destination(val userId: String, val householdId: String)

  private class Refusal(val destination: Destination)

  private class VisibleChat(val destination: Destination, val showError: () -> Unit)

  private val refusals = MutableStateFlow<List<Refusal>>(emptyList())
  internal val hasRefusals = refusals.map { it.isNotEmpty() }
  private var visibleChat: VisibleChat? = null

  internal fun track(userId: String, householdId: String, write: QueuedChatMessage) {
    val refusal = Refusal(Destination(userId, householdId))
    write.confirmation.invokeOnCompletion { failure ->
      if (failure != null) refusals.update { it + refusal }
    }
  }

  @MainThread
  internal fun observe(userId: String, householdId: String, showError: () -> Unit): () -> Unit {
    val observer = VisibleChat(Destination(userId, householdId), showError)
    visibleChat = observer
    return { if (visibleChat === observer) visibleChat = null }
  }

  @MainThread
  internal fun deliverPending(currentUserId: String?, showFallback: () -> Unit) {
    while (true) {
      val refusal = refusals.value.firstOrNull() ?: return
      // Only the foreground activity consumes the queue. Completion callbacks may append to it.
      refusals.update { it.drop(1) }
      if (refusal.destination.userId == currentUserId) {
        val chat = visibleChat
        if (chat?.destination == refusal.destination) chat.showError() else showFallback()
      }
    }
  }
}
