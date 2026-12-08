// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.model.item.RefusalReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

/** Checks how refusals are grouped into notices. */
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
}
