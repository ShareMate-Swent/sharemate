// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import org.junit.Assert.assertEquals
import org.junit.Test

class ReceiptSaveExitTest {
  @Test
  fun queuedSaveLeavesAtOnce() {
    assertEquals(ReceiptSaveExit.LEAVE_NOW, receiptSaveExit(true, InventorySavePhase.PENDING))
  }

  @Test
  fun confirmedSaveShowsTheMessageBeforeLeaving() {
    assertEquals(
        ReceiptSaveExit.LEAVE_AFTER_MESSAGE, receiptSaveExit(true, InventorySavePhase.CONFIRMED))
  }

  @Test
  fun failureAndUnfinishedPhasesStayOnReview() {
    val stay =
        listOf(
            InventorySavePhase.LOADING,
            InventorySavePhase.READY,
            InventorySavePhase.SUBMITTING,
            InventorySavePhase.FAILED,
            InventorySavePhase.RECOVERY_FAILED,
            null)
    for (phase in stay) {
      assertEquals(ReceiptSaveExit.STAY, receiptSaveExit(true, phase))
    }
  }

  @Test
  fun neverLeavesWhenSaveWasNotPressedHere() {
    for (phase in InventorySavePhase.values()) {
      assertEquals(ReceiptSaveExit.STAY, receiptSaveExit(false, phase))
    }
  }
}
