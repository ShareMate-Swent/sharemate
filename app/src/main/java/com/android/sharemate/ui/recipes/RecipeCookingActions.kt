// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.recipes.CookingItem
import com.android.sharemate.model.recipes.RecipeCooking
import com.android.sharemate.model.recipes.defaultCookedItems
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningReduce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The "I cooked this" sheet: the recipe's fridge food and the items the user chose to mark as
 * eaten.
 *
 * @property items The recipe's food still in the fridge, soonest expiry first; an item eaten or
 *   deleted elsewhere leaves this list.
 * @property selectedIds The listed items that confirming marks as eaten.
 */
data class RecipeCookingSheet(
    val items: List<CookingItem> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
) {
  /** Whether confirming would mark at least one item as eaten. */
  val canConfirm: Boolean
    get() = selectedIds.isNotEmpty()
}

/**
 * What the recipe details show about cooking the loaded recipe.
 *
 * @property canCook Whether the "I cooked this" button is shown: the details are loaded and the
 *   recipe uses food that is in the fridge.
 * @property sheet The open sheet, or null when it is closed.
 * @property eatenCount How many items the last confirmation marked as eaten (queued), or null for
 *   no message.
 * @property notEaten Names of the items that were not marked as eaten (rejected at once, or refused
 *   by the server later), by the title of the recipe they were cooked for, so a late refusal shown
 *   under another recipe still says where it came from. Empty for no message.
 */
data class RecipeCookingUiState(
    val canCook: Boolean = false,
    val sheet: RecipeCookingSheet? = null,
    val eatenCount: Int? = null,
    val notEaten: Map<String, List<String>> = emptyMap(),
)

/** An item [name] that was not marked as eaten when cooking the recipe [recipe]. */
private data class NotEatenFood(val recipe: String, val name: String)

/** The messages of the last confirmations; see [RecipeCookingUiState]. */
private data class CookingOutcome(
    val eatenCount: Int? = null,
    val notEaten: List<NotEatenFood> = emptyList(),
)

/**
 * Cooking state and actions of the recipe details: which fridge items the loaded recipe uses, the
 * sheet that picks the ones to mark as eaten, and the confirmation message.
 *
 * @param scope The owning ViewModel's scope; the fridge items are collected and the server's
 *   answers awaited in it.
 * @param cooking Finds the recipe's food in the fridge and marks it as eaten.
 * @param loadedRecipeId The id of the recipe whose details are loaded, or null while none is.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RecipeCookingActions(
    private val scope: CoroutineScope,
    private val cooking: RecipeCooking,
    loadedRecipeId: Flow<String?>,
) {
  private val loaded = loadedRecipeId.distinctUntilChanged()
  private val sheetRecipeId = MutableStateFlow<String?>(null)
  private val selected = MutableStateFlow<Set<String>>(emptySet())
  private val outcome = MutableStateFlow(CookingOutcome())
  private var sheetTitle = ""

  /** The recipe the sheet is open for, else the loaded one: the open sheet outlives a reload. */
  private val target = combine(loaded, sheetRecipeId) { recipe, sheet -> sheet ?: recipe }

  /** The target's fridge food, tagged with its recipe so a switch never shows the old food. */
  private val used: StateFlow<UsedItems> =
      target
          .distinctUntilChanged()
          .flatMapLatest { id ->
            if (id == null) flowOf(UsedItems(null, emptyList()))
            else cooking.usedItems(id).map { UsedItems(id, it) }
          }
          .stateIn(scope, SharingStarted.Eagerly, UsedItems(null, emptyList()))

  /** What the details show; see [RecipeCookingUiState]. */
  val state: StateFlow<RecipeCookingUiState> =
      combine(loaded, sheetRecipeId, selected, outcome, used) { recipe, sheet, ids, done, food ->
            val items = food.of(sheet ?: recipe)
            RecipeCookingUiState(
                canCook = recipe != null && sheet == null && items.isNotEmpty(),
                sheet = sheet?.let { RecipeCookingSheet(items, ids.visibleIn(items)) },
                eatenCount = done.eatenCount,
                notEaten = done.notEaten.groupBy({ it.recipe }, { it.name }))
          }
          .stateIn(scope, SharingStarted.Eagerly, RecipeCookingUiState())

  /**
   * Opens the sheet for the loaded recipe with one item per ingredient selected, the one that
   * expires first; [recipeTitle] names the recipe in the messages about it. Does nothing while the
   * sheet is open or unless the recipe uses fridge food.
   */
  fun start(recipeTitle: String) {
    if (sheetRecipeId.value != null || !state.value.canCook) return
    val food = used.value
    val recipe = food.recipeId ?: return
    if (food.items.isEmpty()) return
    selected.value = defaultCookedItems(food.items)
    outcome.value = CookingOutcome()
    sheetTitle = recipeTitle
    sheetRecipeId.value = recipe
  }

  /** Selects [itemId] when [checked] is true and unselects it otherwise; only while open. */
  fun toggle(itemId: String, checked: Boolean) {
    if (openItems().none { it.id == itemId }) return
    selected.value = if (checked) selected.value + itemId else selected.value - itemId
  }

  /**
   * Marks the selected items still in the fridge as eaten, closes the sheet and reports how many
   * were queued. An item rejected at once is reported now, one the server refuses once it answers
   * (possibly after a reconnection, even if the user moved on, so no refusal goes unreported). Does
   * nothing while nothing listed is selected.
   */
  fun confirm() {
    val names = openItems().associate { it.id to NotEatenFood(sheetTitle, it.name) }
    val ids = selected.value.filter { it in names }
    if (ids.isEmpty()) return
    val writes = cooking.markEaten(ids)
    close()
    val queuedCount = ids.count { writes[it] is ItemWrite.Queued }
    outcome.value =
        CookingOutcome(
            eatenCount = queuedCount.takeIf { it > 0 },
            notEaten = ids.filter { writes[it] !is ItemWrite.Queued }.mapNotNull { names[it] })
    ids.forEach { id ->
      val write = writes[id]
      if (write is ItemWrite.Queued) awaitRefusal(write, names.getValue(id))
    }
  }

  /** Reports [food] as not eaten if the server refuses its queued [write]. */
  private fun awaitRefusal(write: ItemWrite.Queued, food: NotEatenFood) {
    scope.launch {
      val refused =
          try {
            write.confirmation.await().isFailure
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            true
          }
      if (refused) outcome.update { it.copy(notEaten = it.notEaten + food) }
    }
  }

  /** Closes the sheet without changing anything. */
  fun dismiss() = close()

  /** Closes the sheet and clears the message, for another recipe, a lost access or leaving. */
  fun reset() {
    close()
    outcome.value = CookingOutcome()
  }

  private fun close() {
    sheetRecipeId.value = null
    selected.value = emptySet()
  }

  /** The open sheet's items, or none while it is closed. */
  private fun openItems(): List<CookingItem> = sheetRecipeId.value?.let(used.value::of).orEmpty()

  private fun Set<String>.visibleIn(used: List<CookingItem>): Set<String> =
      used.mapNotNullTo(linkedSetOf()) { item -> item.id.takeIf { it in this } }
}

/** Fridge items [items] used by [recipeId], or none for no recipe. */
private data class UsedItems(val recipeId: String?, val items: List<CookingItem>) {
  /** [items] when they belong to [id], else none (they are still being read). */
  fun of(id: String?): List<CookingItem> = if (id != null && id == recipeId) items else emptyList()
}

/**
 * Keeps the last non-empty set of names: a recipe's matched fridge names do not change, but the
 * suggestions drop them when they go offline, and the open details must still find the food.
 */
internal fun Flow<Set<String>>.keepingLastKnown(): Flow<Set<String>> =
    runningReduce { last, names -> names.ifEmpty { last } }.distinctUntilChanged()
