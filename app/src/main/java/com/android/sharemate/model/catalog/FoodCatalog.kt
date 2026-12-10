// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.catalog

import android.content.Context
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ItemCategory
import java.text.Normalizer
import java.time.LocalDate
import java.util.Date
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer

/**
 * Catalog metadata for an exact food match. The caller keeps the original item name.
 *
 * @property searchName Recipe search term. Null marks a fridge-only entry.
 * @property shelfLifeDays Default storage duration in calendar days, when available.
 */
data class FoodCatalogEntry(
    val ingredientKey: String,
    val searchName: String? = null,
    val imageSearchName: String? = null,
    val category: ItemCategory? = null,
    val aliases: List<String> = emptyList(),
    val fridgeAliases: List<String> = emptyList(),
    val shelfLifeDays: Int? = null,
)

/** An in-memory index of the bundled food catalog for offline lookup. */
class FoodCatalog private constructor(private val byAlias: Map<String, FoodCatalogEntry?>) :
    CategorySuggester, FoodDefaults {
  /** Returns the uniquely matching entry, or null when the name is unknown or ambiguous. */
  fun lookup(name: String): FoodCatalogEntry? = byAlias[normalizeAlias(name)]

  /** Returns true when the name is indexed, including aliases shared by multiple entries. */
  internal fun containsAlias(name: String): Boolean = byAlias.containsKey(normalizeAlias(name))

  override fun suggest(name: String): ItemCategory? = lookup(name)?.category

  override fun defaultExpirationDate(
      name: String,
      addedOn: LocalDate,
      purchasedOn: LocalDate?,
  ): Date? {
    val days = lookup(name)?.shelfLifeDays ?: return null
    val startDay = purchasedOn?.takeUnless { it.isAfter(addedOn) } ?: addedOn
    val expiryDay = startDay.plusDays(days.toLong())
    // Firestore timestamps and the expiry form support four-digit years.
    return expiryDay
        .takeIf { it.year in 1..9999 && it.isAfter(addedOn) }
        ?.let(ExpirationDates::toDate)
  }

  companion object {
    private const val ASSET_NAME = "foods-v1.json"
    private val marks = Regex("\\p{M}+")
    private val spaces = Regex("[\\s\\p{Z}]+")
    private val text = String.serializer()
    private val optionalText = text.nullable
    private val optionalCategory = serializer<ItemCategory?>()
    private val names = ListSerializer(text)

    /** Loads the bundled catalog and builds the alias index without accessing the network. */
    fun fromAssets(context: Context): FoodCatalog =
        context.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use {
          fromJson(it.readText())
        }

    internal fun fromJson(source: String): FoodCatalog {
      val foods = Json.parseToJsonElement(source).jsonObject.required("foods").jsonArray
      val index =
          buildMap<String, FoodCatalogEntry?> {
            for (food in foods) {
              val entry = food.jsonObject.readEntry()
              val aliases = listOfNotNull(entry.searchName) + entry.aliases + entry.fridgeAliases
              val normalized = aliases.map(::normalizeAlias).filter(String::isNotEmpty).distinct()
              for (alias in normalized) {
                put(alias, if (containsKey(alias)) null else entry)
              }
            }
          }
      return FoodCatalog(index)
    }

    private fun JsonObject.readEntry(): FoodCatalogEntry =
        FoodCatalogEntry(
            ingredientKey = Json.decodeFromJsonElement(text, required("ingredientKey")),
            searchName = readIfPresent("searchName", optionalText),
            imageSearchName = readIfPresent("imageSearchName", optionalText),
            category = readIfPresent("category", optionalCategory),
            aliases = readIfPresent("aliases", names) ?: emptyList(),
            fridgeAliases = readIfPresent("fridgeAliases", names) ?: emptyList(),
            shelfLifeDays =
                (get("shelfLifeDays") as? JsonPrimitive)
                    ?.takeUnless { it.isString }
                    ?.intOrNull
                    ?.takeIf { it > 0 },
        )

    private fun JsonObject.required(name: String) =
        get(name) ?: throw SerializationException("Missing catalog field: $name")

    private fun <T> JsonObject.readIfPresent(
        name: String,
        deserializer: DeserializationStrategy<T>
    ) = get(name)?.let { Json.decodeFromJsonElement(deserializer, it) }

    private fun normalizeAlias(name: String): String =
        Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD)
            .replace(marks, "")
            .replace(spaces, " ")
            .trim()
  }
}
