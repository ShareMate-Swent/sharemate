// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.R
import com.android.sharemate.model.item.RefusalReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

/** Checks how refusals are grouped into notices and which message each reason has. */
class FridgeRefusalNoticeTest {
  @Test
  fun refusalsOfOneReasonShareANoticeThatRestartsAndNamesEachItemOnce() {
    val first = emptyList<FridgeRefusalNotice>().withRefusal(RefusalReason.DELETED, "m1", "Milk")

    val second =
        first
            .withRefusal(RefusalReason.DELETED, "b1", "Bread")
            .withRefusal(RefusalReason.DELETED, "m1", "Milk")

    assertEquals(listOf("Milk", "Bread"), second.single().itemNames)
    assertEquals("Milk, Bread", second.single().names)
    assertNotSame(first.single(), second.single())
  }

  @Test
  fun twoDifferentItemsWithTheSameNameAreBothNamed() {
    val notices =
        emptyList<FridgeRefusalNotice>()
            .withRefusal(RefusalReason.DELETED, "m1", "Milk")
            .withRefusal(RefusalReason.DELETED, "m2", "Milk")

    assertEquals(listOf("m1", "m2"), notices.single().items.map { it.id })
    assertEquals("Milk, Milk", notices.single().names)
  }

  @Test
  fun everyReasonHasItsOwnMessage() {
    val expected =
        mapOf(
            RefusalReason.DELETED to R.string.fridge_refused_deleted,
            RefusalReason.NO_LONGER_SHARED to R.string.fridge_refused_no_longer_shared,
            RefusalReason.ALREADY_EATEN to R.string.fridge_refused_already_eaten,
            RefusalReason.ALREADY_DISCARDED to R.string.fridge_refused_already_discarded,
            RefusalReason.EDIT_NOT_SYNCED to R.string.fridge_edit_sync_failed,
            RefusalReason.STATUS_NOT_SYNCED to R.string.fridge_status_sync_failed)

    assertEquals(RefusalReason.values().toSet(), expected.keys)
    expected.forEach { (reason, message) -> assertEquals(message, reason.messageRes) }
  }
}
