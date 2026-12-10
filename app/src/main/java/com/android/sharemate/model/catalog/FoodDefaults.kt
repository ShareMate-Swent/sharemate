// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.catalog

import java.time.LocalDate
import java.util.Date

/** Catalog-based expiry defaults for add and review forms. */
interface FoodDefaults {
  /** Returns an expiry day at midnight UTC when the catalog can supply one. */
  fun defaultExpirationDate(name: String, addedOn: LocalDate, purchasedOn: LocalDate? = null): Date?
}
