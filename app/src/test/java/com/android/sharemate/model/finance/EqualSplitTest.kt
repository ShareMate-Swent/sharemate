// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.finance

import org.junit.Assert.assertEquals
import org.junit.Test

class EqualSplitTest {
  @Test
  fun givesRemainderCentsToTheFirstMembersInUserIdOrder() {
    assertEquals(
        mapOf("a" to 334L, "b" to 333L, "c" to 333L),
        EqualSplit.shares(1000, listOf("c", "a", "b")))
  }

  @Test
  fun handlesOneMemberOneCentDuplicatesAndNoMembers() {
    assertEquals(mapOf("a" to 1000L), EqualSplit.shares(1000, listOf("a")))
    assertEquals(mapOf("a" to 1L, "b" to 0L), EqualSplit.shares(1, listOf("b", "a")))
    assertEquals(mapOf("a" to 50L, "b" to 50L), EqualSplit.shares(100, listOf("a", "b", "a")))
    assertEquals(emptyMap<String, Long>(), EqualSplit.shares(100, emptyList()))
  }
}
