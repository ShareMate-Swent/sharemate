// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import androidx.core.text.HtmlCompat

private const val MAX_STEP_TEXT = 10000

/** HTML is converted to plain text, never rendered by a WebView or exposed as clickable markup. */
private fun plain(value: Any?, max: Int = MAX_STEP_TEXT): String? =
    (value as? String)
        ?.takeIf { it.length <= max }
        ?.let {
          HtmlCompat.fromHtml(it, HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim().ifEmpty {
            null
          }
        }

private fun rows(row: Map<*, *>, key: String, max: Int): List<*> =
    if (row[key] == null) emptyList<Any>()
    else (row[key] as? List<*>)?.also { require(it.size <= max) } ?: error("Invalid detail array")

/** Strict callable structure and identity; invalid optional scalars are treated as absent. */
internal fun decodeRecipeDetail(response: Any?, expectedId: String): RecipeDetail {
  val row = response as? Map<*, *> ?: error("Missing detail")
  require(row["id"] == expectedId && isRecipeDetailId(expectedId))
  val title = plain(row["title"], 200) ?: error("Missing detail title")
  val ingredients =
      rows(row, "ingredients", 250).map { value ->
        val item = value as? Map<*, *> ?: error("Invalid ingredient")
        RecipeDetailIngredient(
            plain(item["name"], 200) ?: error("Missing ingredient name"),
            (item["amount"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 },
            plain(item["unit"], 80),
            plain(item["original"], 1000))
      }
  var partial = row["partial"] == true
  var stepBudget = 250
  val sections =
      rows(row, "sections", 50).map { value ->
        val section = value as? Map<*, *> ?: error("Invalid section")
        val steps = rows(section, "steps", stepBudget)
        stepBudget -= steps.size
        RecipeDetailSection(
            plain(section["name"], 200),
            steps.mapNotNull { valueStep ->
              val step = valueStep as? Map<*, *> ?: error("Invalid step")
              val raw = step["text"] as? String ?: error("Missing step text")
              require(raw.length <= MAX_STEP_TEXT)
              val text = plain(raw)
              if (text == null) {
                partial = true
                return@mapNotNull null
              }
              val number = (step["number"] as? Number)?.toDouble()
              RecipeDetailStep(number?.toInt()?.takeIf { it > 0 && it.toDouble() == number }, text)
            })
      }
  return RecipeDetail(
      expectedId,
      title,
      recipeHttpsUrl(row["imageUrl"] as? String),
      ingredients,
      sections,
      plain(row["instructionText"]),
      recipeHttpsUrl(row["sourceUrl"] as? String),
      partial)
}
