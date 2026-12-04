// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.annotation.StringRes
import com.android.sharemate.R
import java.text.Collator
import java.util.Locale

/**
 * Registry of local title-sort options only; this story does not ship filters or other transforms.
 * Null selection preserves the default response order. New title-sort entries need no screen edits.
 */
enum class RecipePresentationOption(
    /**
     * Stable UI/test identity, independent of enum renaming and translated labels; not persisted.
     */
    val id: String,
    @StringRes val label: Int,
    private val descending: Boolean,
) {
  TITLE_ASCENDING("title_ascending", R.string.recipes_sort_title_ascending, false),
  TITLE_DESCENDING("title_descending", R.string.recipes_sort_title_descending, true);

  /**
   * Locale-aware, case-insensitive title order; equal titles preserve input order. A fresh collator
   * avoids shared mutable locale state. Tests may supply their own locale/strength explicitly.
   */
  fun apply(
      recipes: List<RecipeCardData>,
      collator: Collator =
          Collator.getInstance(Locale.getDefault()).apply { strength = Collator.SECONDARY },
  ): List<RecipeCardData> {
    val byTitle = Comparator<RecipeCardData> { a, b -> collator.compare(a.title, b.title) }
    return recipes.sortedWith(if (descending) byTitle.reversed() else byTitle)
  }
}
