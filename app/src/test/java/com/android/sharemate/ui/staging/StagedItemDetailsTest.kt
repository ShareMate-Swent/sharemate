// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.staging

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.staging.Prices
import com.android.sharemate.model.staging.StagedItem
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The optional category and expiration date of a receipt row (issue #641). */
@RunWith(RobolectricTestRunner::class)
class StagedItemDetailsTest {
  private val day = ExpirationDates.toDate(LocalDate.of(2027, 3, 14))
  private val milk = StagedItem("milk", "Milk", priceCents = 189)
  private val yogurt =
      StagedItem("yogurt", "Yogurt", 2, 350, category = ItemCategory.DAIRY, expirationDate = day)

  @Test
  fun addingAnItemKeepsTheChosenCategoryAndExpirationDate() {
    val vm = StagingViewModel(listOf(milk))
    vm.startAdding()
    assertNull(vm.state.value.draft?.category)
    assertEquals("", vm.state.value.draft?.expirationDate)
    vm.updateDraftName("Apples")
    vm.updateDraftPrice("2.50")
    vm.updateDraftCategory(ItemCategory.FRUITS)
    vm.updateDraftExpirationDate("2027-03-14")
    vm.saveDraft()

    val added = vm.state.value.items.last()
    assertNull(vm.state.value.draft)
    assertEquals(ItemCategory.FRUITS, added.category)
    assertEquals(day, added.expirationDate)
  }

  @Test
  fun aPastedPriceWithSpacesIsSavedWithItsValue() {
    val vm = StagingViewModel(emptyList())
    vm.startAdding()
    vm.updateDraftName("Milk")

    vm.updateDraftPrice(" ".repeat(6) + "12.99")
    assertEquals("12.99", vm.state.value.draft?.price)
    vm.saveDraft()

    assertEquals(1299L, vm.state.value.items.single().priceCents)
  }

  @Test
  fun aPriceThatIsTooLongIsKeptAsInvalidAndNeverSavedAsAnotherPrice() {
    val vm = StagingViewModel(emptyList())
    vm.startAdding()
    vm.updateDraftName("Milk")
    val longest = "1234567.89"
    assertEquals(longest.length, Prices.MAX_INPUT_LENGTH)

    vm.updateDraftPrice(longest)
    assertEquals(longest, vm.state.value.draft?.price)

    // The valid price is replaced by what was pasted: the old price is not kept silently.
    vm.updateDraftPrice("0".repeat(12) + "123")
    assertEquals("0".repeat(12) + "123", vm.state.value.draft?.price)
    vm.saveDraft()
    assertTrue(vm.state.value.items.isEmpty())
    assertEquals(StagedItemError.INVALID_PRICE, vm.state.value.draft?.error)

    vm.updateDraftPrice("9".repeat(100_000))
    assertEquals("9".repeat(Prices.MAX_INPUT_LENGTH * 2), vm.state.value.draft?.price)
    vm.saveDraft()
    assertTrue(vm.state.value.items.isEmpty())

    vm.updateDraftPrice(longest)
    vm.saveDraft()
    assertEquals(123456789L, vm.state.value.items.single().priceCents)
  }

  @Test
  fun bothFieldsAreOptional() {
    val vm = StagingViewModel(emptyList())
    vm.startAdding()
    vm.updateDraftName("Bread")
    vm.updateDraftPrice("3")
    vm.saveDraft()

    val added = vm.state.value.items.single()
    assertNull(added.category)
    assertNull(added.expirationDate)
  }

  @Test
  fun editingShowsTheRowValuesAndCanRemoveThem() {
    val vm = StagingViewModel(listOf(yogurt))
    vm.startEditing(yogurt.id)
    assertEquals(ItemCategory.DAIRY, vm.state.value.draft?.category)
    assertEquals("2027-03-14", vm.state.value.draft?.expirationDate)

    vm.updateDraftCategory(null)
    vm.updateDraftExpirationDate("")
    vm.saveDraft()

    assertEquals(yogurt.copy(category = null, expirationDate = null), vm.state.value.items.single())
  }

  @Test
  fun editingOtherFieldsKeepsTheCategoryAndDate() {
    val vm = StagingViewModel(listOf(yogurt))
    vm.startEditing(yogurt.id)
    vm.updateDraftName("Greek yogurt")
    vm.saveDraft()

    assertEquals(yogurt.copy(name = "Greek yogurt"), vm.state.value.items.single())
  }

  @Test
  fun cancellingLeavesTheCategoryAndDateUnchanged() {
    val vm = StagingViewModel(listOf(yogurt))
    vm.startEditing(yogurt.id)
    vm.updateDraftCategory(ItemCategory.FROZEN)
    vm.updateDraftExpirationDate("2028-01-01")
    vm.cancelEditing()

    assertEquals(listOf(yogurt), vm.state.value.items)
  }

  @Test
  fun anInvalidDateKeepsTheDraftOpenUntilChanged() {
    val vm = StagingViewModel(listOf(milk))
    vm.startEditing(milk.id)
    vm.updateDraftExpirationDate("2027-02-30")
    vm.saveDraft()

    assertEquals(StagedItemError.INVALID_EXPIRATION_DATE, vm.state.value.draft?.error)
    assertEquals(listOf(milk), vm.state.value.items)

    vm.updateDraftExpirationDate("2027-02-28")
    assertNull(vm.state.value.draft?.error)
    vm.saveDraft()
    assertEquals(
        ExpirationDates.toDate(LocalDate.of(2027, 2, 28)),
        vm.state.value.items.single().expirationDate)
  }

  @Test
  fun earlierErrorsAreReportedBeforeTheDate() {
    val vm = StagingViewModel(emptyList())
    vm.startAdding()
    vm.updateDraftExpirationDate("not a date")
    vm.saveDraft()

    assertEquals(StagedItemError.NAME_REQUIRED, vm.state.value.draft?.error)
  }

  @Test
  fun draftDetailsWithoutAnOpenDraftDoNothing() {
    val vm = StagingViewModel(listOf(yogurt))
    vm.updateDraftCategory(ItemCategory.OTHER)
    vm.updateDraftExpirationDate("2028-01-01")

    assertNull(vm.state.value.draft)
    assertEquals(listOf(yogurt), vm.state.value.items)
  }

  @Test
  fun categoryAndDateSurviveProcessDeath() {
    val saved = SavedStateHandle()
    val vm = StagingViewModel(listOf(milk), savedState = saved)
    vm.startEditing(milk.id)
    vm.updateDraftCategory(ItemCategory.DAIRY)
    vm.updateDraftExpirationDate("2027-03-14")
    vm.saveDraft()

    val restored = StagingViewModel(listOf(milk), savedState = saved)
    assertEquals(
        listOf(
            milk.copy(
                category = ItemCategory.DAIRY, expirationDate = day, categoryExplicit = true)),
        restored.state.value.items)
  }

  @Test
  fun savedRowsRoundTripWithAndWithoutTheFields() {
    val saved = SavedStateHandle()
    val rows =
        listOf(
            milk,
            yogurt,
            yogurt.copy(id = "automatic", categoryExplicit = false),
            yogurt.copy(id = "none", category = null, categoryExplicit = true))
    saved.setStagedRows(KEY, rows)

    assertEquals(rows, saved.getStagedRows(KEY))
  }

  @Test
  fun rowsSavedBeforeTheFieldsExistedHaveNone() {
    val saved = SavedStateHandle()
    saved[KEY] = arrayListOf(legacyRow())

    val row = saved.getStagedRows(KEY)!!.single()
    assertNull(row.category)
    assertNull(row.expirationDate)
  }

  @Test
  fun unreadableSavedValuesAreDropped() {
    val saved = SavedStateHandle()
    saved[KEY] =
        arrayListOf(
            legacyRow().apply {
              putString("category", "fruit")
              putString("expirationDate", "14/03/2027")
            })

    val row = saved.getStagedRows(KEY)!!.single()
    assertNull(row.category)
    assertNull(row.expirationDate)
  }

  private fun legacyRow() =
      Bundle().apply {
        putString("id", "milk")
        putString("name", "Milk")
        putInt("quantity", 1)
        putBoolean("includedInExpense", true)
      }

  private companion object {
    const val KEY = "rows"
  }
}
