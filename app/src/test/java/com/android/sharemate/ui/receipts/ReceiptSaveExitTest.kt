// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import org.junit.Assert.assertEquals
import org.junit.Test

class ReceiptSaveExitTest {
  @Test
  fun queuedSaveWhileOfflineLeavesAtOnce() {
    assertEquals(
        ReceiptSaveExit.LEAVE_NOW, receiptSaveExit(true, InventorySavePhase.PENDING, false))
  }

  @Test
  fun confirmedSaveShowsMessageOnlineAndOffline() {
    for (online in listOf(true, false, null)) {
      assertEquals(
          ReceiptSaveExit.LEAVE_AFTER_MESSAGE,
          receiptSaveExit(true, InventorySavePhase.CONFIRMED, online))
    }
  }

  @Test
  fun pendingWhileOnlineOrUnknownKeepsWaitingForConfirmation() {
    for (online in listOf(true, null)) {
      assertEquals(ReceiptSaveExit.STAY, receiptSaveExit(true, InventorySavePhase.PENDING, online))
    }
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
      assertEquals(ReceiptSaveExit.STAY, receiptSaveExit(true, phase, false))
    }
  }

  @Test
  fun neverLeavesWhenSaveWasNotPressedHere() {
    for (phase in InventorySavePhase.values()) {
      for (online in listOf(true, false, null)) {
        assertEquals(ReceiptSaveExit.STAY, receiptSaveExit(false, phase, online))
      }
    }
  }
}
