// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import androidx.core.text.HtmlCompat

/** HTML is converted to plain text, never rendered by a WebView or exposed as clickable markup. */
private fun plain(value: Any?, max: Int = 10000): String? =
    (value as? String)
        ?.takeIf { it.length <= max }
        ?.let {
          HtmlCompat.fromHtml(it, HtmlCompat.FROM_HTML_MODE_LEGACY)
              .toString()
              .trim()
              .takeIf(String::isNotEmpty)
        }

private fun List<*>.bounded(limit: Int): List<*> {
  require(size <= limit)
  return this
}

private fun rows(row: Map<*, *>, key: String, max: Int): List<*> =
    if (row[key] == null) emptyList<Any>()
    else (row[key] as? List<*>)?.bounded(max) ?: error("Invalid detail array")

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
  val sections =
      rows(row, "sections", 50).map { value ->
        val section = value as? Map<*, *> ?: error("Invalid section")
        RecipeDetailSection(
            plain(section["name"], 200),
            rows(section, "steps", 250).map { valueStep ->
              val step = valueStep as? Map<*, *> ?: error("Invalid step")
              val number = (step["number"] as? Number)?.toDouble()
              RecipeDetailStep(
                  number
                      ?.takeIf {
                        it.isFinite() &&
                            it >= 1 &&
                            it <= Int.MAX_VALUE &&
                            it == it.toInt().toDouble()
                      }
                      ?.toInt(),
                  plain(step["text"]) ?: error("Missing step text"))
            })
      }
  require(sections.sumOf { it.steps.size } <= 250)
  return RecipeDetail(
      expectedId,
      title,
      recipeHttpsUrl(row["imageUrl"] as? String),
      ingredients,
      sections,
      plain(row["instructionText"]),
      recipeHttpsUrl(row["sourceUrl"] as? String),
      row["partial"] == true)
}
