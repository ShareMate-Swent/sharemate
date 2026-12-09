// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.android.sharemate.R
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.staging.Prices
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.ui.TextLengthCounter
import com.android.sharemate.ui.fridge.CategoryPicker
import com.android.sharemate.ui.fridge.ExpirationDatePicker
import com.android.sharemate.ui.receipts.PurchaseBarcodeTestTags
import com.android.sharemate.ui.theme.Dimens

/** Stable Compose test tags for [StagedItemEditDialog]. */
object StagedItemEditTestTags {
  const val DIALOG = "staged_item_edit_dialog"
  const val NAME = "staged_item_edit_name"
  const val QUANTITY = "staged_item_edit_quantity"
  const val PRICE = "staged_item_edit_price"
  const val ERROR = "staged_item_edit_error"
  const val SAVE = "staged_item_edit_save"
  const val CANCEL = "staged_item_edit_cancel"
  const val COST_SHARING = "staged_item_edit_cost_sharing"
  /** Scans a product barcode instead of typing the new item; same tag as before it moved here. */
  const val SCAN_BARCODE = PurchaseBarcodeTestTags.ADD
}

/**
 * Dialog to add or edit the name, quantity, price and the optional category and expiration date of
 * a staged item, with the same pickers as the fridge form. It only shows [draft] and reports what
 * the user does; the ViewModel validates the values when [onSave] is called.
 *
 * When [onScanBarcode] is set, a button at the top of the form scans a product barcode instead.
 */
@Composable
fun StagedItemEditDialog(
    draft: StagedItemDraft,
    onNameChange: (String) -> Unit,
    onQuantityChange: (String) -> Unit,
    onPriceChange: (String) -> Unit,
    onCategoryChange: (ItemCategory?) -> Unit,
    onExpirationDateChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onCostSharingChange: ((Boolean) -> Unit)? = null,
    onScanBarcode: (() -> Unit)? = null,
) {
  AlertDialog(
      containerColor = MaterialTheme.colorScheme.surface,
      modifier = Modifier.testTag(StagedItemEditTestTags.DIALOG),
      onDismissRequest = onCancel,
      title = {
        Text(
            stringResource(
                if (draft.itemId == null) R.string.staging_add_item
                else R.string.receipt_edit_item))
      },
      text = {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
          onScanBarcode?.let {
            Button(
                onClick = it,
                modifier = Modifier.fillMaxWidth().testTag(StagedItemEditTestTags.SCAN_BARCODE)) {
                  Text(stringResource(R.string.purchase_barcode_scanner))
                }
          }
          OutlinedTextField(
              value = draft.name,
              onValueChange = onNameChange,
              label = { Text(stringResource(R.string.fridge_item_name)) },
              supportingText = { TextLengthCounter(draft.name, TextLimits.ITEM_NAME) },
              isError = draft.error == StagedItemError.NAME_REQUIRED,
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag(StagedItemEditTestTags.NAME),
          )
          OutlinedTextField(
              value = draft.quantity,
              onValueChange = onQuantityChange,
              label = { Text(stringResource(R.string.fridge_quantity)) },
              isError = draft.error == StagedItemError.INVALID_QUANTITY,
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier.fillMaxWidth().testTag(StagedItemEditTestTags.QUANTITY),
          )
          OutlinedTextField(
              value = draft.price,
              onValueChange = onPriceChange,
              label = { Text(stringResource(R.string.staging_price_label)) },
              suffix = { Text(stringResource(R.string.staging_currency)) },
              supportingText = {
                Text(
                    stringResource(
                        if (draft.includedInExpense) R.string.staging_price_hint
                        else R.string.staging_optional_price_hint))
              },
              isError = draft.error == StagedItemError.INVALID_PRICE,
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              modifier = Modifier.fillMaxWidth().testTag(StagedItemEditTestTags.PRICE),
          )
          CategoryPicker(
              selected = draft.category,
              onSelect = onCategoryChange,
              enabled = true,
              modifier = Modifier.fillMaxWidth())
          ExpirationDatePicker(
              input = draft.expirationDate,
              onDateChange = onExpirationDateChange,
              enabled = true,
              isError = draft.error == StagedItemError.INVALID_EXPIRATION_DATE,
              modifier = Modifier.fillMaxWidth())
          if (onCostSharingChange != null) {
            CostSharingToggle(
                draft.includedInExpense,
                onCostSharingChange,
                enabled = true,
                Modifier.testTag(StagedItemEditTestTags.COST_SHARING))
          }
          draft.error?.let { error ->
            Text(
                text = stagedItemErrorText(error),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(StagedItemEditTestTags.ERROR),
            )
          }
        }
      },
      confirmButton = {
        Button(
            onClick = onSave,
            enabled = draft.acceptsPrice(Prices.parse(draft.price)),
            modifier = Modifier.testTag(StagedItemEditTestTags.SAVE)) {
              Text(
                  stringResource(
                      if (draft.itemId == null) R.string.staging_add_item
                      else R.string.receipt_save_changes))
            }
      },
      dismissButton = {
        TextButton(onClick = onCancel, modifier = Modifier.testTag(StagedItemEditTestTags.CANCEL)) {
          Text(stringResource(R.string.fridge_cancel))
        }
      },
  )
}

/** The message of [error], including the quantity range for [StagedItemError.INVALID_QUANTITY]. */
@Composable
private fun stagedItemErrorText(error: StagedItemError): String =
    when (error) {
      StagedItemError.NAME_REQUIRED -> stringResource(R.string.fridge_name_required)
      StagedItemError.INVALID_QUANTITY ->
          stringResource(R.string.fridge_quantity_invalid, ItemQuantity.MIN, ItemQuantity.MAX)
      StagedItemError.INVALID_PRICE -> stringResource(R.string.staging_price_invalid)
      StagedItemError.INVALID_EXPIRATION_DATE -> stringResource(R.string.fridge_date_invalid)
    }
