// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.staging

import androidx.lifecycle.SavedStateHandle
import com.android.sharemate.model.staging.StagedItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StagingSavedStateTest {
  private val milk = StagedItem("milk", "Milk", priceCents = 189)
  private val bread = StagedItem("bread", "Bread")

  @Test
  fun restoresUnsavedPhotoManualAndBarcodeRowsAndTheirChoices() {
    val saved = SavedStateHandle()
    val initial = listOf(milk)
    val review = PurchaseReview.forUser("alice", mapOf("alice" to "Alice"))
    val vm = StagingViewModel(initial, review, saved)
    vm.setIncludedInExpense(milk.id, false)
    vm.startAdding()
    vm.updateDraftName("Apples")
    vm.updateDraftCostSharing(false)
    vm.updateDraftPrice("-1")
    vm.saveDraft()
    assertEquals(StagedItemError.INVALID_PRICE, vm.state.value.draft?.error)
    vm.updateDraftPrice("")
    vm.saveDraft()
    vm.appendBarcode(bread)
    vm.setIncludedInExpense(bread.id, false)

    val restored = StagingViewModel(initial, review, saved)
    assertEquals(vm.confirmedItems(), restored.confirmedItems())
    assertEquals(listOf("Milk", "Apples", "Bread"), restored.confirmedItems()?.map { it.name })
    assertTrue(restored.confirmedItems().orEmpty().none { it.includedInExpense })
    restored.setIncludedInExpense(bread.id, true)
    assertTrue(restored.state.value.hasMissingPrices)
    assertNull(restored.confirmedItems())
    restored.deleteItem(bread.id)
    assertEquals(
        listOf("Milk", "Apples"),
        StagingViewModel(initial, review, saved).confirmedItems()?.map { it.name })
  }
}
