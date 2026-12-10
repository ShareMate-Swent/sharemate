// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.catalog

import android.app.Application
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ItemCategory
import java.time.Instant
import java.time.LocalDate
import java.util.Date
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class FoodCatalogTest {
  private val catalog = FoodCatalog.fromAssets(RuntimeEnvironment.getApplication())

  @Test
  fun resolvesMigrosReceiptAndParserFixtureLabels() {
    val expectedKeys =
        mapOf(
            "Knoblauch" to "garlic",
            "MClass Landjäger ger." to "smoked-landjaeger",
            " MCLASS\u00a0LANDJAGER  GER. " to "smoked-landjaeger",
            "Asiago" to "asiago-cheese",
            "RADIESCHEN" to "red-radish",
            "Léger Aprikosen Konfit" to "sealed-reduced-sugar-apricot-jam",
            "LEGER APRIKOSEN KONFIT" to "sealed-reduced-sugar-apricot-jam",
            "MClass Jog Chocolat" to "chocolate-yogurt",
            "Nissin Soba Classic" to "classic-instant-yakisoba",
            "Aenisstängel" to "swiss-anise-biscuits",
            "Bio Appenzeller" to "appenzeller-cheese",
            "Croissant" to "butter-croissant",
            "Pain complet" to "whole-wheat-bread",
            "Lait 2 litres" to "milk",
            "Eau 6x1.5L" to "sealed-still-mineral-water")

    expectedKeys.forEach { (label, key) ->
      assertEquals(label, key, catalog.lookup(label)?.ingredientKey)
    }
  }

  @Test
  fun everyBundledFridgeAliasResolvesToItsOwnKeyWithTheProductionNormalizer() {
    val context = RuntimeEnvironment.getApplication()
    val source = context.assets.open("foods-v1.json").bufferedReader().use { it.readText() }
    val foods = Json.parseToJsonElement(source).jsonObject.getValue("foods").jsonArray
    val keys = mutableSetOf<String>()
    var fridgeOnlyCount = 0
    var fridgeOnlyWithDurationCount = 0

    for (food in foods) {
      val row = food.jsonObject
      val key = row.getValue("ingredientKey").jsonPrimitive.content
      val aliases = row["fridgeAliases"]?.jsonArray.orEmpty()
      val fridgeOnly = row["searchName"] == null
      val days = row["shelfLifeDays"]?.jsonPrimitive?.content?.toInt()
      assertTrue("Duplicate ingredientKey $key", keys.add(key))

      for (alias in aliases) {
        val label = alias.jsonPrimitive.content
        val entry = checkNotNull(catalog.lookup(label)) { "Unresolved fridge alias $label ($key)" }
        assertEquals(label, key, entry.ingredientKey)
        if (fridgeOnly) {
          assertNull(label, entry.searchName)
          assertTrue("Missing image term for $key", entry.imageSearchName?.isNotBlank() == true)
          assertNotNull("Missing category for $key", entry.category)
          assertEquals("Duration for $key", days, entry.shelfLifeDays)
        }
      }

      if (days != null) {
        assertTrue("Invalid duration for $key", days > 0)
      }
      if (fridgeOnly) {
        assertTrue("Missing fridge aliases for $key", aliases.isNotEmpty())
        fridgeOnlyCount++
        if (days != null) {
          fridgeOnlyWithDurationCount++
        }
      } else {
        val entry = checkNotNull(catalog.lookup(row.getValue("searchName").jsonPrimitive.content))
        assertTrue("Missing image term for $key", entry.imageSearchName?.isNotBlank() == true)
        assertNotNull("Missing category for $key", entry.category)
      }
    }

    assertTrue("Expected at least 1,200 fridge-only entries", fridgeOnlyCount >= 1200)
    assertTrue(
        "Expected at least 1,000 fridge-only entries with a duration",
        fridgeOnlyWithDurationCount >= 1000)
  }

  @Test
  fun chipsResolveWithCaseAccentsAndWhitespace() {
    val chips = checkNotNull(catalog.lookup("chips salee"))

    assertEquals("potato-chips", chips.ingredientKey)
    assertEquals("potato chips", chips.imageSearchName)
    assertEquals(ItemCategory.PANTRY, chips.category)
    assertNull(catalog.defaultExpirationDate("chips salee", LocalDate.of(2026, 12, 9)))
    assertEquals(chips, catalog.lookup("  CHIPS\u00a0  SALÉE  "))
    assertEquals(chips, catalog.lookup("Chips sale\u0301es"))
    assertEquals(chips, catalog.lookup("Potato chips"))
  }

  @Test
  fun saltedAndUnsaltedButterKeepTheirRecipeTermsAndShareTheirImageTerm() {
    val unsalted = checkNotNull(catalog.lookup("beurre doux"))
    val salted = checkNotNull(catalog.lookup("beurre salé"))

    assertEquals("unsalted-butter", unsalted.ingredientKey)
    assertEquals("unsalted butter", unsalted.searchName)
    assertEquals("salted-butter", salted.ingredientKey)
    assertEquals("salted butter", salted.searchName)
    assertEquals("butter", unsalted.imageSearchName)
    assertEquals(unsalted.imageSearchName, salted.imageSearchName)
    assertEquals(ItemCategory.DAIRY, unsalted.category)
    assertEquals(ItemCategory.DAIRY, salted.category)
    assertEquals(unsalted, catalog.lookup("BEURRE NON SALE"))
    assertEquals(salted, catalog.lookup("beurre au sel"))
    assertEquals("butter", catalog.lookup("butter")?.ingredientKey)
  }

  @Test
  fun unknownAndBlankNamesReturnNoEntry() {
    assertNull(catalog.lookup("plat inventé"))
    assertNull(catalog.lookup("chips sal"))
    assertNull(catalog.lookup("  "))
  }

  @Test
  fun previouslyIncompleteRecipeFoodsHaveFridgeMetadata() {
    val added = LocalDate.of(2026, 12, 10)
    val apple = checkNotNull(catalog.lookup("POMME"))

    assertEquals("apple", apple.searchName)
    assertEquals("apple fruit", apple.imageSearchName)
    assertEquals(ItemCategory.FRUITS, apple.category)
    assertEquals(
        ExpirationDates.toDate(added.plusDays(21)), catalog.defaultExpirationDate("POMME", added))
    assertNull(catalog.defaultExpirationDate("PASTA", added))
  }

  @Test
  fun everydayAliasesResolveToExistingFoodEntries() {
    assertEquals("fresh-raspberries", catalog.lookup("RASPBERRY")?.ingredientKey)
    assertEquals("fresh-blueberries", catalog.lookup("BLUEBERRY")?.ingredientKey)
    assertEquals("fresh-whole-ripe-watermelon", catalog.lookup("WATERMELON")?.ingredientKey)
    assertEquals(1, catalog.lookup("THON FRAIS")?.shelfLifeDays)
    assertEquals(1, catalog.lookup("SARDINES FRAÎCHES")?.shelfLifeDays)
  }

  @Test
  fun everydayFridgeFoodsResolveInFrenchAndEnglish() {
    val pear = checkNotNull(catalog.lookup("PEAR"))
    assertEquals(pear, catalog.lookup("POIRES"))
    assertEquals(ItemCategory.FRUITS, pear.category)
    assertEquals(3, pear.shelfLifeDays)

    val yogurt = checkNotNull(catalog.lookup("YOGURT"))
    assertEquals(yogurt, catalog.lookup("YOGHURT"))
    assertEquals(yogurt, catalog.lookup("YAOURT"))
    assertEquals("plain yogurt", yogurt.imageSearchName)
    assertEquals(ItemCategory.DAIRY, yogurt.category)
    assertEquals(5, yogurt.shelfLifeDays)
  }

  @Test
  fun genericReceiptLabelsDoNotAssumeAStorageForm() {
    for (label in listOf("THON", "SARDINES", "POISSON", "SAUCISSES", "CHEESE", "MELON", "FIGUE")) {
      val entry = checkNotNull(catalog.lookup(label))
      assertNotNull(label, entry.imageSearchName)
      assertNotNull(label, entry.category)
      assertNull(label, entry.shelfLifeDays)
    }
    assertEquals(1, catalog.lookup("Thon frais")?.shelfLifeDays)
    assertEquals(1, catalog.lookup("CERISES")?.shelfLifeDays)
  }

  @Test
  fun explicitDryAndCannedLabelsUseTheirOwnDefaults() {
    val added = LocalDate.of(2026, 12, 10)

    assertNull(catalog.defaultExpirationDate("PASTA", added))
    assertEquals(
        ExpirationDates.toDate(added.plusDays(360)),
        catalog.defaultExpirationDate("PÂTES SÈCHES", added))
    assertNull(catalog.defaultExpirationDate("THON", added))
    assertEquals(360, catalog.lookup("THON EN CONSERVE")?.shelfLifeDays)
    assertEquals(360, catalog.lookup("SARDINES EN BOÎTE")?.shelfLifeDays)
  }

  @Test
  fun expiryUsesPurchaseDayOrAddDayAndStoresMidnightUtc() {
    val purchase = LocalDate.of(2026, 12, 28)
    val added = LocalDate.of(2027, 1, 2)

    assertEquals(21, catalog.lookup("beurre doux")?.shelfLifeDays)
    assertEquals(
        Date.from(Instant.parse("2027-01-18T00:00:00Z")),
        catalog.defaultExpirationDate(" BEURRE DOUX ", addedOn = added, purchasedOn = purchase))
    assertEquals(
        ExpirationDates.toDate(LocalDate.of(2027, 1, 23)),
        catalog.defaultExpirationDate("beurre doux", addedOn = added))
  }

  @Test
  fun futurePrintedPurchaseDayFallsBackToAddDay() {
    val added = LocalDate.of(2026, 12, 9)

    assertEquals(
        ExpirationDates.toDate(added.plusDays(1)),
        catalog.defaultExpirationDate("salmon", added, purchasedOn = added.plusYears(2)))
  }

  @Test
  fun purchaseDayThatWouldAddAlreadyExpiredFoodLeavesTheDateBlank() {
    val added = LocalDate.of(2026, 12, 9)

    assertNull(catalog.defaultExpirationDate("salmon", added, added.minusDays(2)))
    assertNull(catalog.defaultExpirationDate("salmon", added, added.minusDays(1)))
    assertNull(catalog.defaultExpirationDate("beurre doux", added, LocalDate.of(2013, 8, 14)))
  }

  @Test
  fun invalidStorageDurationsDoNotDisableLookupOrFillExpiry() {
    val today = LocalDate.of(2026, 12, 9)
    for (value in listOf("null", "0", "-3", "1.5", "\"7\"", "true", "{}", "[]", "2147483648")) {
      val fixture =
          FoodCatalog.fromJson(
              """{"foods":[{"ingredientKey":"food","searchName":"test","shelfLifeDays":$value}]}""")

      assertEquals("food", fixture.lookup("test")?.ingredientKey)
      assertNull("Invalid duration $value", fixture.defaultExpirationDate("test", addedOn = today))
    }
    assertNull(catalog.defaultExpirationDate("beurre doux", LocalDate.of(9999, 12, 31)))
  }

  @Test
  fun blankAliasesAreSkippedAndNullMetadataIsAccepted() {
    val fixture =
        FoodCatalog.fromJson(
            """
            {
              "foods": [
                {
                  "ingredientKey": "food-one",
                  "searchName": null,
                  "imageSearchName": null,
                  "category": null,
                  "fridgeAliases": ["  ", "\u0301", "Un aliment"]
                }
              ]
            }
            """
                .trimIndent())

    val food = checkNotNull(fixture.lookup("Un aliment"))
    assertEquals("food-one", food.ingredientKey)
    assertNull(food.searchName)
    assertNull(food.imageSearchName)
    assertNull(food.category)
    assertNull(fixture.lookup(""))
  }

  @Test
  fun missingRequiredCatalogFieldsAreRejected() {
    assertThrows(SerializationException::class.java) { FoodCatalog.fromJson("{}") }
    assertThrows(SerializationException::class.java) {
      FoodCatalog.fromJson("""{"foods":[{"searchName":"apple"}]}""")
    }
  }

  @Test
  fun foldedAliasesSharedAcrossEntriesAreAmbiguous() {
    val fixture =
        FoodCatalog.fromJson(
            """
            {
              "foods": [
                {
                  "ingredientKey": "food-one",
                  "searchName": "first food",
                  "shelfLifeDays": 7,
                  "aliases": ["Gâteau maison", "Unique"],
                  "fridgeAliases": ["unique"]
                },
                {
                  "ingredientKey": "food-two",
                  "fridgeAliases": ["gateau maison", "second food"]
                },
                {
                  "ingredientKey": "food-three",
                  "fridgeAliases": ["GATEAU MAISON"]
                }
              ]
            }
            """
                .trimIndent())

    assertNull(fixture.lookup("GÂTEAU MAISON"))
    assertNull(fixture.defaultExpirationDate("GÂTEAU MAISON", LocalDate.of(2026, 12, 9)))
    assertEquals("food-one", fixture.lookup("unique")?.ingredientKey)
    val fridgeOnly = fixture.lookup("second food")
    assertNotNull(fridgeOnly)
    assertEquals("food-two", fridgeOnly?.ingredientKey)
    assertNull(fridgeOnly?.searchName)
  }
}
