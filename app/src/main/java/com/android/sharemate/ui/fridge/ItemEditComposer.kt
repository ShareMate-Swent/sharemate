// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ExpirationInput
import com.android.sharemate.model.item.FieldEdit
import com.android.sharemate.model.item.ItemEdit
import com.android.sharemate.model.item.ItemQuantity
import java.util.Date

/** The outcome of reading an edit form against the values it opened with. */
internal sealed interface EditComposition {
  /** The user changed nothing: nothing is sent and the form closes. */
  data object NoChange : EditComposition

  /** [edit] holds only the fields the user changed. */
  data class Ready(val edit: ItemEdit) : EditComposition

  /** A changed field is not valid; [error] is shown in the form and nothing is sent. */
  data class Invalid(val error: FridgeFormError) : EditComposition
}

/**
 * Turns an edit form into an [ItemEdit] of changed fields only (policy 2.2, 2.3). A field counts as
 * changed when its text differs from the text the form opened with, not from a live snapshot, so
 * another member's change made while the form was open is never overwritten. Only changed fields
 * are validated: an item saved before the limits existed can still be edited elsewhere.
 */
internal object ItemEditComposer {
  /**
   * Reads [state], an open edit form. Sharing counts only when [supportsSharing], and only the
   * fields that differ from their `original*` value in [state] are in the result.
   */
  fun compose(state: FridgeUiState, supportsSharing: Boolean): EditComposition {
    firstError(state)?.let {
      return EditComposition.Invalid(it)
    }
    val edit =
        ItemEdit(
            name = nameEdit(state),
            quantity = quantityEdit(state),
            category =
                changedOrNot(state.itemCategory != state.originalItemCategory, state.itemCategory),
            expirationDate = expirationEdit(state),
            sharing =
                if (supportsSharing && state.itemSharing != state.originalItemSharing) {
                  FieldEdit.Changed(state.itemSharing)
                } else {
                  FieldEdit.Unchanged
                })
    return if (edit.isEmpty) EditComposition.NoChange else EditComposition.Ready(edit)
  }

  private fun <T> changedOrNot(changed: Boolean, value: T): FieldEdit<T> =
      if (changed) FieldEdit.Changed(value) else FieldEdit.Unchanged

  private fun nameChanged(state: FridgeUiState) =
      state.itemName.trim() != state.originalItemName?.trim()

  private fun quantityChanged(state: FridgeUiState) =
      state.itemQuantity.trim() != state.originalItemQuantity?.trim()

  private fun expirationChanged(state: FridgeUiState) =
      state.expirationDateInput.trim() != state.originalExpirationDateInput?.trim()

  private fun firstError(state: FridgeUiState): FridgeFormError? {
    val name = state.itemName.trim()
    return when {
      nameChanged(state) && name.isEmpty() -> FridgeFormError.NAME_REQUIRED
      nameChanged(state) && validateItemTexts(name) != null -> validateItemTexts(name)
      expirationChanged(state) &&
          ExpirationDates.parse(state.expirationDateInput) == ExpirationInput.Invalid ->
          FridgeFormError.INVALID_EXPIRATION_DATE
      quantityChanged(state) && ItemQuantity.parse(state.itemQuantity) == null ->
          FridgeFormError.INVALID_QUANTITY
      else -> null
    }
  }

  private fun nameEdit(state: FridgeUiState): FieldEdit<String> =
      changedOrNot(nameChanged(state), state.itemName.trim())

  private fun quantityEdit(state: FridgeUiState): FieldEdit<Int> {
    val quantity = ItemQuantity.parse(state.itemQuantity)
    return if (quantityChanged(state) && quantity != null) FieldEdit.Changed(quantity)
    else FieldEdit.Unchanged
  }

  private fun expirationEdit(state: FridgeUiState): FieldEdit<Date?> {
    if (!expirationChanged(state)) return FieldEdit.Unchanged
    return when (val parsed = ExpirationDates.parse(state.expirationDateInput)) {
      ExpirationInput.Empty -> FieldEdit.Changed(null)
      is ExpirationInput.Valid -> FieldEdit.Changed(parsed.date)
      ExpirationInput.Invalid -> FieldEdit.Unchanged
    }
  }
}
