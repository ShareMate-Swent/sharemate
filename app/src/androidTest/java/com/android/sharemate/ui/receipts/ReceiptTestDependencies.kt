// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.InventorySubmissionStatus
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemAdd
import com.android.sharemate.model.item.ItemEdit
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemImageUpdateResult
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemServerRead
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.receipt.ReceiptCloudEntry
import com.android.sharemate.model.receipt.ReceiptCloudRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

internal object UnusedReceiptCloud : ReceiptCloudRepository {
  override fun observe(ownerId: String, householdId: String) = emptyFlow<List<ReceiptCloudEntry>>()

  override fun observeDeleted(ownerId: String, householdId: String) = emptyFlow<Set<String>>()
}

internal object UnusedReceiptExpenses : ExpenseSubmissionRepository {
  override suspend fun recordExpense(expense: SharedExpense, submitterId: String): SharedExpense =
      error("Unexpected expense write")
}

/** An item repository for receipt tests that must not read or write the inventory. */
internal object UnusedReceiptItems : ItemRepository {
  override suspend fun readItemFromServer(itemId: String): ItemServerRead = error("Not used")

  override suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item> =
      error("Server inventory reads are not used in this test")

  override fun getFridgeItems(householdId: String, userId: String): Flow<List<Item>> = emptyFlow()

  override fun addItem(item: Item): ItemAdd = error("No inventory write expected")

  override fun addItems(submission: InventorySubmission): ItemWrite =
      error("No inventory write expected")

  override fun observeSubmission(submission: InventorySubmission): Flow<InventorySubmissionStatus> =
      emptyFlow()

  override suspend fun updateItemImageIfAbsent(
      itemId: String,
      expectedName: String?,
      image: ItemImage
  ): ItemImageUpdateResult = error("No image update expected")

  override fun updateItem(itemId: String, edit: ItemEdit): ItemWrite =
      error("No item update expected")

  override fun setItemStatus(itemId: String, status: ItemStatus): ItemWrite =
      error("No status update expected")

  override fun deleteItemQueued(itemId: String): ItemWrite = error("No item delete expected")
}
