// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

/** Decodes ascending request positions, or returns null for absent or invalid metadata. */
internal fun matchedIngredientIndexesV1(value: Any?, submittedCount: Int): List<Int>? {
  val entries = value as? List<*> ?: return null
  if (entries.size > submittedCount) return null
  var previous = -1
  return entries.map { entry ->
    val number =
        when (entry) {
          is Int -> entry.toDouble()
          is Long -> entry.toDouble()
          is Double -> entry
          else -> return null
        }
    val index = number.toInt()
    if (number != index.toDouble() || index <= previous || index >= submittedCount) return null
    previous = index
    index
  }
}
