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
    private val comparator: (Collator) -> Comparator<RecipeCardData>,
) {
  TITLE_ASCENDING(
      "title_ascending",
      R.string.recipes_sort_title_ascending,
      { collator -> compareBy(collator) { it.title } }),
  TITLE_DESCENDING(
      "title_descending",
      R.string.recipes_sort_title_descending,
      { collator -> compareByDescending(collator) { it.title } }),
  // Provisional safety policy: expired-only and unknown usage never gain priority.
  EXPIRING_FIRST(
      "expiring_first",
      R.string.recipes_sort_expiring_first,
      { compareByDescending { it.usesExpiresSoonIngredients } });

  /**
   * Title options use locale-aware, case-insensitive order. Expiry priority is a stable partition.
   * Equal keys preserve input order. A fresh collator avoids shared mutable locale state. Tests may
   * supply their own locale/strength explicitly.
   */
  fun apply(
      recipes: List<RecipeCardData>,
      collator: Collator =
          Collator.getInstance(Locale.getDefault()).apply { strength = Collator.SECONDARY },
  ): List<RecipeCardData> {
    return recipes.sortedWith(comparator(collator))
  }
}
