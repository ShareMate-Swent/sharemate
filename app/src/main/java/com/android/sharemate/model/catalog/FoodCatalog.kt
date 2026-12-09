// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.catalog

import android.content.Context
import com.android.sharemate.model.item.ItemCategory
import java.text.Normalizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Catalog metadata for an exact food match. The caller keeps the original item name. */
@Serializable
data class FoodCatalogEntry(
    val ingredientKey: String,
    val searchName: String? = null,
    val imageSearchName: String? = null,
    val category: ItemCategory? = null,
    internal val aliases: List<String> = emptyList(),
    internal val fridgeAliases: List<String> = emptyList(),
)

@Serializable private data class FoodCatalogData(val foods: List<FoodCatalogEntry>)

/** An in-memory index of the bundled food catalog for offline lookup. */
class FoodCatalog private constructor(private val byAlias: Map<String, FoodCatalogEntry?>) {
  /** Returns the uniquely matching entry, or null when the name is unknown or ambiguous. */
  fun lookup(name: String): FoodCatalogEntry? = byAlias[normalizeAlias(name)]

  companion object {
    private const val ASSET_NAME = "foods-v1.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val marks = Regex("\\p{M}+")
    private val spaces = Regex("[\\s\\p{Z}]+")

    /** Loads the bundled catalog and builds the alias index without accessing the network. */
    fun fromAssets(context: Context): FoodCatalog =
        context.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use {
          fromJson(it.readText())
        }

    internal fun fromJson(source: String): FoodCatalog {
      val index =
          buildMap<String, FoodCatalogEntry?> {
            for (entry in json.decodeFromString<FoodCatalogData>(source).foods) {
              val aliases = listOfNotNull(entry.searchName) + entry.aliases + entry.fridgeAliases
              val normalized = aliases.map(::normalizeAlias).filter(String::isNotEmpty).distinct()
              for (alias in normalized) {
                put(alias, if (containsKey(alias)) null else entry)
              }
            }
          }
      return FoodCatalog(index)
    }

    private fun normalizeAlias(name: String): String =
        Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD)
            .replace(marks, "")
            .replace(spaces, " ")
            .trim()
  }
}
