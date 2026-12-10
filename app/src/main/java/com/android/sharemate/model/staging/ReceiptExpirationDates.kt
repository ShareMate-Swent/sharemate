// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.staging

import com.android.sharemate.model.catalog.FoodCatalog
import java.time.LocalDate

/** Resolves missing row dates at confirmation, before the receipt enters the durable queue. */
internal fun FoodCatalog.withDefaultExpirationDates(
    items: List<StagedItem>,
    addedOn: LocalDate,
    purchasedOn: LocalDate?,
): List<StagedItem> =
    items.map { row ->
      if (row.expirationDate != null) row
      else {
        val expiration = defaultExpirationDate(row.name, addedOn, purchasedOn)
        if (expiration == null) row else row.copy(expirationDate = expiration)
      }
    }
