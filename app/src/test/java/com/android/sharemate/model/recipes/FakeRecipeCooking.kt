// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import com.android.sharemate.model.item.ItemWrite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * In-memory [RecipeCooking]: [items] holds each recipe's fridge items, and [markEaten] removes the
 * queued items from every recipe, as the fridge would once they are no longer active, and rejects
 * the ids in [rejected].
 */
class FakeRecipeCooking(initial: Map<String, List<CookingItem>> = emptyMap()) : RecipeCooking {
  /** Fridge items used by each recipe id. */
  val items = MutableStateFlow(initial)

  /** Every call to [markEaten], in order. */
  val eaten = mutableListOf<Set<String>>()

  override fun usedItems(recipeId: String): Flow<List<CookingItem>> =
      items.map { it[recipeId].orEmpty() }

  /** Ids whose write is rejected at once, as when the item is no longer in the fridge. */
  val rejected = mutableSetOf<String>()

  override fun markEaten(itemIds: Collection<String>): Map<String, ItemWrite> {
    val ids = itemIds.toSet()
    eaten += ids
    val queued = ids - rejected
    items.value = items.value.mapValues { (_, used) -> used.filterNot { it.id in queued } }
    return ids.associateWith {
      if (it in rejected) ItemWrite.Rejected(IllegalStateException("Item not found: $it"))
      else ItemWrite.Queued(CompletableDeferred(Result.success(Unit)))
    }
  }
}
