// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.staging

import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.lifecycle.SavedStateHandle
import com.android.sharemate.model.staging.StagedItem

/**
 * Reads rows stored at [key], or returns null if it is absent. A missing sharing flag defaults to
 * shared.
 *
 * @throws IllegalStateException if a row bundle has no id or name.
 */
internal fun SavedStateHandle.getStagedRows(key: String): List<StagedItem>? =
    get<ArrayList<Bundle>>(key)?.map {
      StagedItem(
          id = checkNotNull(it.getString(ID)),
          name = checkNotNull(it.getString(NAME)),
          quantity = it.getInt(QUANTITY),
          priceCents = if (it.containsKey(PRICE)) it.getLong(PRICE) else null,
          includedInExpense = it.getBoolean(INCLUDED_IN_EXPENSE, true))
    }

/** Stores the ordered [items] at [key], including each row's price and cost-sharing choice. */
internal fun SavedStateHandle.setStagedRows(key: String, items: List<StagedItem>) {
  this[key] =
      ArrayList(
          items.map {
            bundleOf(ID to it.id, NAME to it.name, QUANTITY to it.quantity).apply {
              it.priceCents?.let { cents -> putLong(PRICE, cents) }
              putBoolean(INCLUDED_IN_EXPENSE, it.includedInExpense)
            }
          })
}

private const val ID = "id"
private const val NAME = "name"
private const val QUANTITY = "quantity"
private const val PRICE = "price"
private const val INCLUDED_IN_EXPENSE = "includedInExpense"
