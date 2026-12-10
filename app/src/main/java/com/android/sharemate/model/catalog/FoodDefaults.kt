// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.catalog

import com.android.sharemate.model.item.ItemCategory
import java.time.LocalDate
import java.util.Date

/** Food defaults available to add and review forms. */
interface FoodDefaults {
  /** Returns the catalog category for a unique match. */
  fun category(name: String): ItemCategory?

  /** Returns an expiry day at midnight UTC when the catalog can supply one. */
  fun defaultExpirationDate(name: String, addedOn: LocalDate, purchasedOn: LocalDate? = null): Date?
}
