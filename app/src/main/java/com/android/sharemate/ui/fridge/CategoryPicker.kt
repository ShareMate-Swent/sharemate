// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.android.sharemate.R
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.resources.C
import com.android.sharemate.ui.components.AppDropdownField

/** The translated name of the category. */
@StringRes
internal fun ItemCategory.labelRes(): Int =
    when (this) {
      ItemCategory.FRUITS -> R.string.fridge_category_fruits
      ItemCategory.VEGETABLES -> R.string.fridge_category_vegetables
      ItemCategory.DAIRY -> R.string.fridge_category_dairy
      ItemCategory.MEAT_FISH -> R.string.fridge_category_meat_fish
      ItemCategory.DRINKS -> R.string.fridge_category_drinks
      ItemCategory.PANTRY -> R.string.fridge_category_pantry
      ItemCategory.FROZEN -> R.string.fridge_category_frozen
      ItemCategory.OTHER -> R.string.fridge_category_other
    }

/** The translated name of the category, or "No category" for null. */
@StringRes
internal fun ItemCategory?.labelOrNoneRes(): Int = this?.labelRes() ?: R.string.fridge_category_none

/**
 * The optional category field of the item form: it shows the picked category and opens the fixed
 * list, starting with "No category".
 *
 * @param selected The picked category; null is "No category".
 * @param onSelect Called with the category the user picked, or null for "No category".
 * @param enabled Whether the field can be opened.
 * @param modifier Applied to the field.
 */
@Composable
internal fun CategoryPicker(
    selected: ItemCategory?,
    onSelect: (ItemCategory?) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
  AppDropdownField(
      options = listOf(null) + ItemCategory.entries,
      selected = selected,
      value = stringResource(selected.labelOrNoneRes()),
      optionLabel = { stringResource(it.labelOrNoneRes()) },
      onSelect = onSelect,
      fieldTag = C.Tag.fridge_category_input,
      modifier = modifier,
      enabled = enabled,
      label = stringResource(R.string.fridge_item_category_optional),
      optionTag = { C.Tag.fridgeCategoryOption(it) })
}
