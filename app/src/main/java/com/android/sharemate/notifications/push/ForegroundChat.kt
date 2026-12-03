// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications.push

import java.util.concurrent.atomic.AtomicReference

/** Tracks the resumed chat entry for the push service, which reads it off the UI thread. */
internal class ForegroundChat {
  private data class Chat(val userId: String, val householdId: String)

  private val current = AtomicReference<Chat?>(null)

  /** Marks a chat visible and returns a callback that clears only that registration. */
  fun show(userId: String, householdId: String): () -> Unit {
    val chat = Chat(userId, householdId)
    current.set(chat)
    return { current.compareAndSet(chat, null) }
  }

  /** Returns whether the given account is currently viewing this household chat. */
  fun isShowing(userId: String, householdId: String): Boolean =
      current.get() == Chat(userId, householdId)
}
