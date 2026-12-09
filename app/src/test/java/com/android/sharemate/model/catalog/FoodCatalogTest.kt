// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.catalog

import android.app.Application
import com.android.sharemate.model.item.ItemCategory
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
  fun metadataIsOptionalForARecognizedFood() {
    val apple = checkNotNull(catalog.lookup("pomme"))

    assertEquals("apple", apple.ingredientKey)
    assertNull(apple.imageSearchName)
    assertNull(apple.category)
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
    assertEquals("food-one", fixture.lookup("unique")?.ingredientKey)
    val fridgeOnly = fixture.lookup("second food")
    assertNotNull(fridgeOnly)
    assertEquals("food-two", fridgeOnly?.ingredientKey)
    assertNull(fridgeOnly?.searchName)
  }
}
