// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.staging

import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.lifecycle.SavedStateHandle
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ExpirationInput
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.staging.StagedItem

/**
 * Reads rows stored at [key], or returns null if it is absent. A missing sharing flag defaults to
 * shared; a missing or unreadable category or expiration date, as in rows saved before they
 * existed, is none.
 *
 * @throws IllegalStateException if a row bundle has no id or name.
 */
internal fun SavedStateHandle.getStagedRows(key: String): List<StagedItem>? =
    get<ArrayList<Bundle>>(key)?.map {
      val category =
          ItemCategory.entries.firstOrNull { entry -> entry.name == it.getString(CATEGORY) }
      StagedItem(
          id = checkNotNull(it.getString(ID)),
          name = checkNotNull(it.getString(NAME)),
          quantity = it.getInt(QUANTITY),
          priceCents = if (it.containsKey(PRICE)) it.getLong(PRICE) else null,
          includedInExpense = it.getBoolean(INCLUDED_IN_EXPENSE, true),
          category = category,
          expirationDate =
              (it.getString(EXPIRATION_DATE)?.let(ExpirationDates::parse) as? ExpirationInput.Valid)
                  ?.date,
          categoryExplicit = it.getBoolean(CATEGORY_EXPLICIT, category != null))
    }

/**
 * Stores the ordered [items] at [key], including each row's price, cost-sharing choice, category
 * with its source, and expiration date.
 */
internal fun SavedStateHandle.setStagedRows(key: String, items: List<StagedItem>) {
  this[key] =
      ArrayList(
          items.map {
            bundleOf(ID to it.id, NAME to it.name, QUANTITY to it.quantity).apply {
              it.priceCents?.let { cents -> putLong(PRICE, cents) }
              putBoolean(INCLUDED_IN_EXPENSE, it.includedInExpense)
              it.category?.let { category -> putString(CATEGORY, category.name) }
              putBoolean(CATEGORY_EXPLICIT, it.categoryExplicit)
              it.expirationDate?.let { date ->
                putString(EXPIRATION_DATE, ExpirationDates.formatInput(date))
              }
            }
          })
}

private const val ID = "id"
private const val NAME = "name"
private const val QUANTITY = "quantity"
private const val PRICE = "price"
private const val INCLUDED_IN_EXPENSE = "includedInExpense"
private const val CATEGORY = "category"
private const val CATEGORY_EXPLICIT = "categoryExplicit"
private const val EXPIRATION_DATE = "expirationDate"
