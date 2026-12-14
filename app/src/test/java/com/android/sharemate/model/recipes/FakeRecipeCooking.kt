// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * In-memory [RecipeCooking]: [items] holds each recipe's fridge items, and [markEaten] removes the
 * marked items from every recipe, as the fridge would once they are no longer active.
 */
class FakeRecipeCooking(initial: Map<String, List<CookingItem>> = emptyMap()) : RecipeCooking {
  /** Fridge items used by each recipe id. */
  val items = MutableStateFlow(initial)

  /** Every call to [markEaten], in order. */
  val eaten = mutableListOf<Set<String>>()

  override fun usedItems(recipeId: String): Flow<List<CookingItem>> =
      items.map { it[recipeId].orEmpty() }

  override fun markEaten(itemIds: Collection<String>) {
    val ids = itemIds.toSet()
    eaten += ids
    items.value = items.value.mapValues { (_, used) -> used.filterNot { it.id in ids } }
  }
}
