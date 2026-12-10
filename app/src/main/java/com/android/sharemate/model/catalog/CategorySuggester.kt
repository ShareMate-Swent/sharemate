// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.catalog

import com.android.sharemate.model.item.ItemCategory

/** Looks up a default category without changing the supplied food name. */
fun interface CategorySuggester {
  /** Returns a category for a recognized food, or null when there is no category to suggest. */
  fun suggest(name: String): ItemCategory?

  /** Preserves an explicit choice, including an explicit null. */
  fun suggestUnlessExplicit(
      name: String,
      category: ItemCategory?,
      explicit: Boolean
  ): ItemCategory? = if (explicit) category else suggest(name)
}
