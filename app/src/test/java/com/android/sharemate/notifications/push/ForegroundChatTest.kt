// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications.push

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundChatTest {
  @Test
  fun closingAnEarlierChatDoesNotClearTheCurrentChat() {
    val foregroundChat = ForegroundChat()
    val closeFirst = foregroundChat.show("alice", "first")
    val closeSecond = foregroundChat.show("alice", "second")

    closeFirst()

    assertFalse(foregroundChat.isShowing("alice", "first"))
    assertTrue(foregroundChat.isShowing("alice", "second"))

    closeSecond()
    assertFalse(foregroundChat.isShowing("alice", "second"))
  }
}
