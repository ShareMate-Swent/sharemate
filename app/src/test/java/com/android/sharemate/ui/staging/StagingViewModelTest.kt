// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import com.android.sharemate.model.catalog.FoodCatalog
import com.android.sharemate.model.finance.FinanceAmounts
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.model.text.TextLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StagingViewModelTest {
  private val foodCatalog =
      FoodCatalog.fromJson(
          """
          {"foods": [
            {"ingredientKey": "chips", "aliases": ["chips salée", "beurre"], "category": "PANTRY"},
            {"ingredientKey": "butter", "aliases": ["beurre doux", "beurre"], "category": "DAIRY"},
            {"ingredientKey": "oats", "aliases": ["avoine"]}
          ]}
          """
              .trimIndent())

  @Test
  fun newReviewStartsWithSuggestionsAndPreservesPrefilledCategories() {
    val rows =
        listOf(
            StagedItem("scan-1", "chips salee"),
            StagedItem("scan-2", "beurre doux", category = ItemCategory.OTHER),
            StagedItem("scan-3", "beurre"),
            StagedItem("scan-4", "avoine"))
    val vm = StagingViewModel(rows, categorySuggester = foodCatalog)
    assertEquals(
        listOf(ItemCategory.PANTRY, ItemCategory.OTHER, null, null),
        vm.state.value.items.map { it.category })
    assertFalse(vm.state.value.items.first().categoryExplicit)
    vm.startEditing("scan-2")
    vm.updateDraftName("chips salee")
    assertEquals(ItemCategory.OTHER, vm.state.value.draft?.category)
    assertNull(StagingViewModel(rows).state.value.items.first().category)
  }

  @Test
  fun manualRowRecalculatesUntilTheUserPicksEvenTheSameCategory() {
    val vm = StagingViewModel(emptyList(), categorySuggester = foodCatalog)
    vm.startAdding()
    vm.updateDraftName("chips salee")
    assertEquals(ItemCategory.PANTRY, vm.state.value.draft?.category)
    vm.updateDraftName("produit inconnu")
    assertNull(vm.state.value.draft?.category)
    vm.updateDraftName("beurre doux")
    assertEquals(ItemCategory.DAIRY, vm.state.value.draft?.category)
    vm.updateDraftCategory(ItemCategory.DAIRY)
    vm.updateDraftName("chips salee")
    vm.updateDraftPrice("1")
    vm.saveDraft()

    val item = vm.confirmedItems()!!.single()
    assertEquals("chips salee", item.name)
    assertEquals(ItemCategory.DAIRY, item.category)
    assertTrue(item.categoryExplicit)
  }

  @Test
  fun barcodeRowsGetAnAutomaticCategoryAndKeepAnyPrefilledChoice() {
    val vm = StagingViewModel(emptyList(), categorySuggester = foodCatalog)
    val chips = StagedItem("barcode-1", "chips salee", priceCents = 100)
    val prefilled =
        chips.copy(id = "barcode-2", category = ItemCategory.OTHER, categoryExplicit = true)
    vm.appendBarcode(chips)
    vm.appendBarcode(prefilled)

    assertEquals(
        listOf(chips.copy(category = ItemCategory.PANTRY, categoryExplicit = false), prefilled),
        vm.confirmedItems())
  }

  @Test
  fun renamingReopenedRowsChangesOnlyTheAutomaticCategory() {
    val automatic =
        StagedItem(
            "first",
            "chips salee",
            priceCents = 100,
            category = ItemCategory.PANTRY,
            categoryExplicit = false)
    val cleared = automatic.copy(id = "second", category = null, categoryExplicit = true)
    val vm = StagingViewModel(listOf(automatic, cleared), categorySuggester = foodCatalog)

    vm.startEditing(automatic.id)
    vm.updateDraftName("beurre doux")
    vm.saveDraft()
    vm.startEditing(cleared.id)
    vm.updateDraftName("beurre doux")
    vm.saveDraft()

    assertEquals(
        listOf(
            automatic.copy(name = "beurre doux", category = ItemCategory.DAIRY),
            cleared.copy(name = "beurre doux")),
        vm.confirmedItems())
  }

  @Test
  fun privateReceiptTotalTracksEditsWithoutSharingAndDoesNotMultiplyRowPrices() {
    val vm =
        StagingViewModel(
            listOf(StagedItem("drinks", "Drinks", 2, 760), StagedItem("curry", "Curry", 1, 1750)))
    assertNull(vm.state.value.purchase)
    assertEquals(2510L, vm.state.value.totalCents)
    vm.startAdding()
    vm.updateDraftName("Rolls")
    vm.updateDraftPrice("9.80")
    vm.saveDraft()
    assertEquals(3490L, vm.state.value.totalCents)
    vm.deleteItem("drinks")
    assertEquals(2730L, vm.state.value.totalCents)
    assertNull(StagingUiState(listOf(StagedItem("unknown", "Unknown"))).totalCents)
    assertNull(StagingUiState().totalCents)
  }

  @Test
  fun standaloneTotalIsUnavailableForUnpricedPersonalRowsOrOverflow() {
    val priced = StagedItem("priced", "Priced", priceCents = Long.MAX_VALUE)
    val personal = StagedItem("personal", "Personal", includedInExpense = false)
    assertNull(StagingUiState(listOf(priced, personal)).totalCents)
    assertNull(StagingUiState(listOf(priced, personal.copy(priceCents = 1))).totalCents)
  }

  @Test
  fun restoredDraftSharingSurvivesInitialMemberLoading() {
    val vm =
        StagingViewModel(
            emptyList(),
            PurchaseReview(
                members = emptyMap(),
                paidBy = "bob",
                participants = setOf("alice", "bob"),
                currentUserId = "alice",
                membersAvailable = false))
    vm.updatePurchaseMembers(emptyMap(), false)
    vm.updatePurchaseMembers(mapOf("alice" to "Alice", "bob" to "Bob"))
    assertEquals("bob", vm.state.value.purchase?.paidBy)
    assertEquals(setOf("alice", "bob"), vm.state.value.purchase?.participants)
    vm.updatePurchaseMembers(mapOf("alice" to "Alice"))
    assertNull(vm.state.value.purchase?.paidBy)
    assertEquals(setOf("alice"), vm.state.value.purchase?.participants)
  }

  private val milk = StagedItem("milk", "Milk", quantity = 2, priceCents = 189)
  private val bread = StagedItem("bread", "Bread")

  private fun viewModel(vararg items: StagedItem) = StagingViewModel(items.toList())

  @Test
  fun changingSharedRowsUpdatesTotalsAndKeepsEveryInventoryRow() {
    val shared = milk.copy(priceCents = 1800)
    val personal = bread.copy(priceCents = 1200)
    val review = PurchaseReview.forUser("alice", mapOf("alice" to "Alice", "bob" to "Bob"))
    val vm = StagingViewModel(listOf(shared, personal), review)
    vm.toggleParticipant("alice")
    vm.toggleParticipant("bob")
    assertEquals(ReceiptTotals(3000, 3000, 0), vm.state.value.receiptTotals)

    vm.setIncludedInExpense(personal.id, false)
    assertEquals(ReceiptTotals(3000, 1800, 1200), vm.state.value.receiptTotals)
    assertEquals(
        ReviewedPurchase(
            listOf(shared, personal.copy(includedInExpense = false)),
            "alice",
            1800,
            mapOf("alice" to 900L, "bob" to 900L)),
        vm.confirmedPurchase())

    vm.setIncludedInExpense(shared.id, false)
    assertEquals(ReceiptTotals(3000, 0, 3000), vm.state.value.receiptTotals)
    assertNull(vm.confirmedPurchase())
    assertEquals(listOf(shared.id, personal.id), vm.confirmedItems()?.map { it.id })
  }

  @Test
  fun unavailablePricesOnlyAffectTheirOwnSubtotalAndTheFullTotal() {
    val personal = bread.copy(includedInExpense = false)
    val review = PurchaseReview.forUser("alice", mapOf("alice" to "Alice"))
    fun totals(vararg items: StagedItem) =
        StagingUiState(items.toList(), purchase = review).receiptTotals

    assertEquals(ReceiptTotals(null, 189, null), totals(milk, personal))
    assertEquals(
        ReceiptTotals(null, Long.MAX_VALUE, 1),
        totals(milk.copy(priceCents = Long.MAX_VALUE), personal.copy(priceCents = 1)))
    assertEquals(
        ReceiptTotals(null, null, 0),
        totals(milk.copy(priceCents = Long.MAX_VALUE), bread.copy(priceCents = 1)))
  }

  @Test
  fun showsTheInitialItems() {
    val state = viewModel(milk, bread).state.value

    assertEquals(listOf(milk, bread), state.items)
    assertNull(state.draft)
    assertFalse(state.canConfirm)
    assertTrue(state.hasMissingPrices)
  }

  @Test
  fun restoreItemPutsADeletedItemBackAtItsIndexOnce() {
    val eggs = StagedItem("eggs", "Eggs", 6, 420, includedInExpense = false)
    val vm = viewModel(milk, eggs, bread)

    vm.deleteItem("eggs")
    vm.restoreItem(eggs, 1)
    vm.restoreItem(eggs, 1)

    assertEquals(listOf(milk, eggs, bread), vm.state.value.items)
  }

  @Test
  fun restoreItemGoesLastWhenTheListGotShorter() {
    val vm = viewModel(milk, bread)

    vm.deleteItem("bread")
    vm.deleteItem("milk")
    vm.restoreItem(bread, 1)

    assertEquals(listOf(bread), vm.state.value.items)
  }

  @Test(expected = IllegalArgumentException::class)
  fun rejectsDuplicateIds() {
    viewModel(milk, milk.copy(name = "Other milk"))
  }

  @Test
  fun startEditingFillsTheDraftWithCurrentValues() {
    val viewModel = viewModel(milk, bread)

    viewModel.startEditing("milk")
    assertEquals(StagedItemDraft("milk", "Milk", "2", "1.89"), viewModel.state.value.draft)

    viewModel.startEditing("bread")
    assertEquals(StagedItemDraft("bread", "Bread", "1", ""), viewModel.state.value.draft)
  }

  @Test
  fun startEditingUnknownItemDoesNothing() {
    val viewModel = viewModel(milk)

    viewModel.startEditing("missing")

    assertNull(viewModel.state.value.draft)
  }

  @Test
  fun priceTextIsCutToTheAmountLimitSoAPasteCannotExceedIt() {
    val viewModel = viewModel(milk)
    viewModel.startEditing("milk")

    viewModel.updateDraftPrice("1".repeat(5_000))
    assertEquals(FinanceAmounts.MAX_INPUT_LENGTH, viewModel.state.value.draft?.price?.length)

    viewModel.updateDraftPrice("1234567.89")
    assertEquals("1234567.89", viewModel.state.value.draft?.price)
  }

  @Test
  fun savingAValidDraftUpdatesOnlyThatItem() {
    val viewModel = viewModel(milk.copy(includedInExpense = false), bread)
    viewModel.startEditing("milk")
    viewModel.updateDraftName("  Oat milk ")
    viewModel.updateDraftQuantity(" 3 ")
    viewModel.updateDraftPrice("2,40")

    viewModel.saveDraft()

    val state = viewModel.state.value
    assertEquals(
        listOf(StagedItem("milk", "Oat milk", 3, 240, includedInExpense = false), bread),
        state.items)
    assertNull(state.draft)
  }

  @Test
  fun clearingThePriceKeepsTheDraftOpen() {
    val viewModel = viewModel(milk)
    viewModel.startEditing("milk")
    viewModel.updateDraftPrice("")

    viewModel.saveDraft()

    assertEquals(StagedItemError.INVALID_PRICE, viewModel.state.value.draft?.error)
    assertEquals(189L, viewModel.state.value.items.single().priceCents)
  }

  @Test
  fun addingAnItemWithTheSameNameAppendsAnIndependentRow() {
    val viewModel = viewModel(milk)
    viewModel.startAdding()
    viewModel.updateDraftName(" Milk ")
    viewModel.updateDraftQuantity("3")
    viewModel.updateDraftPrice("2,40")
    assertNull(viewModel.confirmedItems())

    viewModel.saveDraft()

    val (original, added) = requireNotNull(viewModel.confirmedItems())
    assertEquals(milk, original)
    assertTrue(added.id != original.id)
    assertEquals(StagedItem(added.id, "Milk", 3, 240), added)

    viewModel.startEditing(added.id)
    viewModel.updateDraftQuantity("4")
    viewModel.saveDraft()
    assertEquals(listOf(milk, added.copy(quantity = 4)), viewModel.confirmedItems())
    viewModel.deleteItem(added.id)
    assertEquals(listOf(milk), viewModel.confirmedItems())
  }

  @Test
  fun addingWithInvalidValuesLeavesTheListUnchangedUntilCorrected() {
    val viewModel = viewModel(milk)
    viewModel.startAdding()
    viewModel.saveDraft()
    assertEquals(StagedItemError.NAME_REQUIRED, viewModel.state.value.draft?.error)
    assertEquals(listOf(milk), viewModel.state.value.items)

    viewModel.updateDraftName("Bread")
    viewModel.updateDraftQuantity("0")
    viewModel.saveDraft()
    assertEquals(StagedItemError.INVALID_QUANTITY, viewModel.state.value.draft?.error)
    assertEquals(listOf(milk), viewModel.state.value.items)

    viewModel.updateDraftQuantity("2")
    viewModel.updateDraftPrice("-1")
    viewModel.saveDraft()
    assertEquals(StagedItemError.INVALID_PRICE, viewModel.state.value.draft?.error)
    assertEquals(listOf(milk), viewModel.state.value.items)
    assertNull(viewModel.confirmedItems())

    viewModel.updateDraftPrice("2.50")
    viewModel.saveDraft()
    val added = requireNotNull(viewModel.confirmedItems()).last()
    assertEquals(StagedItem(added.id, "Bread", 2, 250), added)
  }

  @Test
  fun cancellingAnAdditionDoesNotChangeAnEmptyListAndItCanBeRepopulated() {
    val viewModel = viewModel()
    viewModel.startAdding()
    viewModel.updateDraftName("Discard me")
    viewModel.updateDraftQuantity("3")
    viewModel.updateDraftPrice("1.25")
    viewModel.cancelEditing()
    assertNull(viewModel.state.value.draft)
    assertNull(viewModel.confirmedItems())

    viewModel.startAdding()
    viewModel.updateDraftName("Bread")
    viewModel.updateDraftPrice("1.00")
    viewModel.saveDraft()

    val added = requireNotNull(viewModel.confirmedItems()).single()
    assertEquals(StagedItem(added.id, "Bread", 1, 100), added)
  }

  @Test
  fun invalidValuesKeepTheDraftOpenWithAnError() {
    val cases =
        listOf(
            Triple(" ", "1", "") to StagedItemError.NAME_REQUIRED,
            Triple("Milk", "0", "") to StagedItemError.INVALID_QUANTITY,
            Triple("Milk", "-2", "") to StagedItemError.INVALID_QUANTITY,
            Triple("Milk", "two", "") to StagedItemError.INVALID_QUANTITY,
            Triple("Milk", "1", "1.234") to StagedItemError.INVALID_PRICE,
            Triple("Milk", "1", "-1") to StagedItemError.INVALID_PRICE,
        )
    for ((values, error) in cases) {
      val viewModel = viewModel(milk)
      viewModel.startEditing("milk")
      viewModel.updateDraftName(values.first)
      viewModel.updateDraftQuantity(values.second)
      viewModel.updateDraftPrice(values.third)

      viewModel.saveDraft()

      val state = viewModel.state.value
      assertEquals(values.toString(), error, state.draft?.error)
      assertEquals(listOf(milk), state.items)
    }
  }

  @Test
  fun nameErrorIsReportedBeforeOtherErrors() {
    val viewModel = viewModel(milk)
    viewModel.startEditing("milk")
    viewModel.updateDraftName("")
    viewModel.updateDraftQuantity("0")
    viewModel.updateDraftPrice("x")

    viewModel.saveDraft()

    assertEquals(StagedItemError.NAME_REQUIRED, viewModel.state.value.draft?.error)
  }

  @Test
  fun typingClearsTheError() {
    val viewModel = viewModel(milk)
    viewModel.startEditing("milk")
    viewModel.updateDraftPrice("x")
    viewModel.saveDraft()

    viewModel.updateDraftPrice("1.00")
    assertNull(viewModel.state.value.draft?.error)

    viewModel.updateDraftQuantity("0")
    viewModel.saveDraft()
    viewModel.updateDraftQuantity("1")
    assertNull(viewModel.state.value.draft?.error)

    viewModel.updateDraftName("")
    viewModel.saveDraft()
    viewModel.updateDraftName("Milk")
    assertNull(viewModel.state.value.draft?.error)
  }

  @Test
  fun cancelEditingLeavesTheItemUnchanged() {
    val viewModel = viewModel(milk)
    viewModel.startEditing("milk")
    viewModel.updateDraftName("Juice")

    viewModel.cancelEditing()

    assertEquals(listOf(milk), viewModel.state.value.items)
    assertNull(viewModel.state.value.draft)
  }

  @Test
  fun draftActionsWithoutAnOpenDraftDoNothing() {
    val viewModel = viewModel(milk)
    val before = viewModel.state.value

    viewModel.updateDraftName("Juice")
    viewModel.updateDraftQuantity("5")
    viewModel.updateDraftPrice("1")
    viewModel.saveDraft()

    assertEquals(before, viewModel.state.value)
  }

  @Test
  fun deletingRemovesOnlyThatItem() {
    val viewModel = viewModel(milk, bread)

    viewModel.deleteItem("milk")

    assertEquals(listOf(bread), viewModel.state.value.items)
  }

  @Test
  fun deletingUnknownItemDoesNothing() {
    val viewModel = viewModel(milk)

    viewModel.deleteItem("missing")

    assertEquals(listOf(milk), viewModel.state.value.items)
  }

  @Test
  fun deletingTheEditedItemClosesItsDraft() {
    val viewModel = viewModel(milk, bread)
    viewModel.startEditing("milk")

    viewModel.deleteItem("milk")

    assertNull(viewModel.state.value.draft)
  }

  @Test
  fun deletingAnotherItemKeepsTheDraft() {
    val viewModel = viewModel(milk, bread)
    viewModel.startEditing("milk")

    viewModel.deleteItem("bread")

    assertEquals("milk", viewModel.state.value.draft?.itemId)
  }

  @Test
  fun confirmReturnsTheEditedList() {
    val viewModel = viewModel(milk, bread)
    viewModel.startEditing("bread")
    viewModel.updateDraftPrice("2")
    viewModel.saveDraft()
    viewModel.deleteItem("milk")

    assertEquals(listOf(StagedItem("bread", "Bread", 1, 200)), viewModel.confirmedItems())
  }

  @Test
  fun cannotConfirmAnEmptyList() {
    val viewModel = viewModel(milk)
    viewModel.deleteItem("milk")

    assertFalse(viewModel.state.value.canConfirm)
    assertNull(viewModel.confirmedItems())
    assertNull(viewModel(*emptyArray()).confirmedItems())
  }

  @Test
  fun cannotConfirmWhileEditing() {
    val viewModel = viewModel(milk)
    viewModel.startEditing("milk")

    assertFalse(viewModel.state.value.canConfirm)
    assertNull(viewModel.confirmedItems())

    viewModel.cancelEditing()
    assertEquals(listOf(milk), viewModel.confirmedItems())
  }

  @Test
  fun pastedNameIsCutToTheItemNameLimit() {
    val viewModel = viewModel(milk)
    viewModel.startEditing("milk")

    viewModel.updateDraftName("a".repeat(TextLimits.ITEM_NAME * 10))
    assertEquals("a".repeat(TextLimits.ITEM_NAME), viewModel.state.value.draft?.name)
    viewModel.saveDraft()

    assertEquals("a".repeat(TextLimits.ITEM_NAME), viewModel.confirmedItems()?.single()?.name)
  }

  @Test
  fun nameAtTheLimitIsKeptAndEmojiAreNotSplit() {
    val viewModel = viewModel(milk)
    viewModel.startAdding()

    viewModel.updateDraftName("🍎".repeat(TextLimits.ITEM_NAME))
    assertEquals("🍎".repeat(TextLimits.ITEM_NAME), viewModel.state.value.draft?.name)
    viewModel.updateDraftName("🍎".repeat(TextLimits.ITEM_NAME + 1))
    assertEquals("🍎".repeat(TextLimits.ITEM_NAME), viewModel.state.value.draft?.name)
  }

  @Test
  fun updatingTheNameWithoutAnOpenDraftDoesNothing() {
    val viewModel = viewModel(milk)

    viewModel.updateDraftName("a".repeat(TextLimits.ITEM_NAME + 1))

    assertNull(viewModel.state.value.draft)
  }

  @Test
  fun quantityIsCutAndMustBeWithinTheItemQuantityRange() {
    val viewModel = viewModel(milk)
    viewModel.startEditing("milk")

    viewModel.updateDraftQuantity("9".repeat(30))
    assertEquals("9".repeat(ItemQuantity.MAX_INPUT_LENGTH), viewModel.state.value.draft?.quantity)
    viewModel.saveDraft()
    assertEquals(StagedItemError.INVALID_QUANTITY, viewModel.state.value.draft?.error)

    viewModel.updateDraftQuantity("10000")
    viewModel.saveDraft()
    assertEquals(StagedItemError.INVALID_QUANTITY, viewModel.state.value.draft?.error)

    viewModel.updateDraftQuantity(ItemQuantity.MAX.toString())
    viewModel.saveDraft()
    assertEquals(ItemQuantity.MAX, viewModel.confirmedItems()?.single()?.quantity)
  }
}
