// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.catalog

import android.app.Application
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ItemCategory
import java.time.Instant
import java.time.LocalDate
import java.util.Date
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
  fun chipsResolveWithCaseAccentsAndWhitespace() {
    val chips = checkNotNull(catalog.lookup("chips salee"))

    assertEquals("potato-chips", chips.ingredientKey)
    assertEquals("potato chips", chips.imageSearchName)
    assertEquals(ItemCategory.PANTRY, chips.category)
    assertEquals(ItemCategory.PANTRY, catalog.category("  CHIPS SALEE  "))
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
    assertNull(catalog.category("plat inventé"))
  }

  @Test
  fun metadataIsOptionalForARecognizedFood() {
    val apple = checkNotNull(catalog.lookup("pomme"))

    assertEquals("apple", apple.ingredientKey)
    assertNull(apple.imageSearchName)
    assertNull(apple.category)
    assertNull(apple.shelfLifeDays)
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
