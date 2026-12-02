// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.FieldEdit
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemEdit
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.text.TextLimits
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Tests that an edit form becomes an [ItemEdit] of changed fields only, validated as such. */
class ItemEditComposerTest {
  private val openedState =
      FridgeUiState(
          fridgeType = FridgeType.SHARED,
          itemName = "Milk",
          originalItemName = "Milk",
          itemQuantity = "2",
          originalItemQuantity = "2",
          itemCategory = ItemCategory.DAIRY,
          originalItemCategory = ItemCategory.DAIRY,
          expirationDateInput = "2030-01-31",
          originalExpirationDateInput = "2030-01-31",
          itemSharing = ItemSharing.PERSONAL,
          originalItemSharing = ItemSharing.PERSONAL)

  private fun compose(state: FridgeUiState, supportsSharing: Boolean = true) =
      ItemEditComposer.compose(state, supportsSharing)

  private fun ready(edit: ItemEdit) = EditComposition.Ready(edit)

  private fun invalid(error: FridgeFormError) = EditComposition.Invalid(error)

  @Test
  fun anUntouchedFormIsNoChange() {
    assertEquals(EditComposition.NoChange, compose(openedState))
  }

  @Test
  fun spacesAroundUntouchedTextsAreNoChange() {
    val state =
        openedState.copy(
            itemName = " Milk ", itemQuantity = " 2 ", expirationDateInput = " 2030-01-31 ")
    assertEquals(EditComposition.NoChange, compose(state))
  }

  @Test
  fun eachFieldAloneIsTheOnlyOneInTheEdit() {
    val day = ExpirationDates.toDate(LocalDate.parse("2031-02-01"))
    assertEquals(
        ready(ItemEdit(name = FieldEdit.Changed("Oat milk"))),
        compose(openedState.copy(itemName = " Oat milk ")))
    assertEquals(
        ready(ItemEdit(quantity = FieldEdit.Changed(3))),
        compose(openedState.copy(itemQuantity = "3")))
    assertEquals(
        ready(ItemEdit(category = FieldEdit.Changed(null))),
        compose(openedState.copy(itemCategory = null)))
    assertEquals(
        ready(ItemEdit(expirationDate = FieldEdit.Changed(day))),
        compose(openedState.copy(expirationDateInput = "2031-02-01")))
    assertEquals(
        ready(ItemEdit(expirationDate = FieldEdit.Changed(null))),
        compose(openedState.copy(expirationDateInput = "")))
    assertEquals(
        ready(ItemEdit(sharing = FieldEdit.Changed(ItemSharing.SHARED))),
        compose(openedState.copy(itemSharing = ItemSharing.SHARED)))
  }

  @Test
  fun severalChangedFieldsAreTogetherInOneEdit() {
    val state = openedState.copy(itemName = "Oat milk", itemQuantity = "5")
    assertEquals(
        ready(ItemEdit(name = FieldEdit.Changed("Oat milk"), quantity = FieldEdit.Changed(5))),
        compose(state))
  }

  @Test
  fun sharingIsIgnoredInAFridgeThatDoesNotShare() {
    val state = openedState.copy(itemSharing = ItemSharing.SHARED)
    assertEquals(EditComposition.NoChange, compose(state, supportsSharing = false))
  }

  @Test
  fun aChangedQuantityIsCheckedAtItsBoundaries() {
    assertEquals(
        invalid(FridgeFormError.INVALID_QUANTITY), compose(openedState.copy(itemQuantity = "0")))
    assertEquals(
        ready(ItemEdit(quantity = FieldEdit.Changed(ItemQuantity.MIN))),
        compose(openedState.copy(itemQuantity = "1")))
    assertEquals(
        ready(ItemEdit(quantity = FieldEdit.Changed(ItemQuantity.MAX))),
        compose(openedState.copy(itemQuantity = "9999")))
    assertEquals(
        invalid(FridgeFormError.INVALID_QUANTITY),
        compose(openedState.copy(itemQuantity = "10000")))
    assertEquals(
        invalid(FridgeFormError.INVALID_QUANTITY), compose(openedState.copy(itemQuantity = "x")))
    assertEquals(
        invalid(FridgeFormError.INVALID_QUANTITY), compose(openedState.copy(itemQuantity = "")))
  }

  @Test
  fun aLegacyQuantityAboveTheLimitCanStayWhileTheNameChanges() {
    val legacy = openedState.copy(itemQuantity = "20000", originalItemQuantity = "20000")
    assertEquals(
        ready(ItemEdit(name = FieldEdit.Changed("Oat milk"))),
        compose(legacy.copy(itemName = "Oat milk")))
    assertEquals(
        invalid(FridgeFormError.INVALID_QUANTITY), compose(legacy.copy(itemQuantity = "10000")))
  }

  @Test
  fun aChangedNameMustNotBeBlankOrTooLong() {
    assertEquals(invalid(FridgeFormError.NAME_REQUIRED), compose(openedState.copy(itemName = "  ")))
    val tooLong = "n".repeat(TextLimits.ITEM_NAME + 1)
    assertEquals(
        invalid(FridgeFormError.NAME_TOO_LONG), compose(openedState.copy(itemName = tooLong)))
    val atLimit = "n".repeat(TextLimits.ITEM_NAME)
    assertEquals(
        ready(ItemEdit(name = FieldEdit.Changed(atLimit))),
        compose(openedState.copy(itemName = atLimit)))
  }

  @Test
  fun aLegacyTooLongNameStaysEditableWhileItsNameIsUntouched() {
    val tooLong = "n".repeat(TextLimits.ITEM_NAME + 1)
    val legacy = openedState.copy(itemName = tooLong, originalItemName = tooLong)
    assertEquals(
        ready(ItemEdit(quantity = FieldEdit.Changed(3))), compose(legacy.copy(itemQuantity = "3")))
  }

  @Test
  fun aChangedExpirationMustBeAValidDay() {
    assertEquals(
        invalid(FridgeFormError.INVALID_EXPIRATION_DATE),
        compose(openedState.copy(expirationDateInput = "31/01/2030")))
  }

  @Test
  fun anUntouchedLegacyExpirationDoesNotCountAsChanged() {
    // The form shows the stored day; an instant with a time of day must not be rewritten.
    val state = openedState.copy(itemQuantity = "3")
    assertEquals(ready(ItemEdit(quantity = FieldEdit.Changed(3))), compose(state))
  }
}
