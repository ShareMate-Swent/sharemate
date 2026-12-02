// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications.push

import java.util.concurrent.atomic.AtomicReference

/** Tracks the resumed chat entry for the push service, which reads it off the UI thread. */
internal object ForegroundChat {
  private data class Chat(val userId: String, val householdId: String)

  private val current = AtomicReference<Chat?>(null)

  fun show(userId: String, householdId: String): () -> Unit {
    val chat = Chat(userId, householdId)
    current.set(chat)
    return { current.compareAndSet(chat, null) }
  }

  fun isShowing(userId: String, householdId: String): Boolean =
      current.get() == Chat(userId, householdId)
}
