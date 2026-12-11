// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: OpenAI ChatGPT <noreply@openai.com>
package com.android.sharemate.model.image

import com.android.sharemate.model.catalog.FoodCatalog
import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.staging.StagedItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReceiptItemImagesTest {
  @Test
  fun receiptSearchOnlyStripsBareCountsFromKnownFoods() = runTest {
    val catalog =
        FoodCatalog.fromJson(
            """
            {"foods":[
              {"ingredientKey":"numeric-brand","fridgeAliases":["7 Up"],"imageSearchName":"lemon soda"},
              {"ingredientKey":"up","fridgeAliases":["Up"]},
              {"ingredientKey":"apple","searchName":"apple","imageSearchName":"apple fruit"},
              {"ingredientKey":"cream-one","fridgeAliases":["cream","2 apple soda"]},
              {"ingredientKey":"cream-two","fridgeAliases":["cream","2 apple soda"]},
              {"ingredientKey":"apple-soda","fridgeAliases":["apple soda"]}
            ]}
            """)
    val cases =
        listOf(
            "2 APPLE" to listOf("apple fruit", "APPLE"),
            "2 x APPLE" to listOf("apple fruit", "APPLE"),
            "2\u00a0APPLE 150 G" to listOf("apple fruit", "APPLE"),
            "99 APPLE" to listOf("apple fruit", "APPLE"),
            "0 APPLE" to listOf("0 APPLE"),
            "02 APPLE" to listOf("02 APPLE"),
            "100 APPLE" to listOf("100 APPLE"),
            "2 UNKNOWN" to listOf("2 UNKNOWN"),
            "2 CREAM" to listOf("2 CREAM"),
            "2 APPLE SODA" to listOf("2 APPLE SODA"),
            "7 Up 150 G" to listOf("lemon soda", "7 Up"),
            "2 x 7 Up 500 ML" to listOf("lemon soda", "7 Up"),
            "7 Up 2 x 150 G" to listOf("lemon soda", "7 Up"),
            "7 Up 150 G x 3" to listOf("lemon soda", "7 Up"),
            "1.69 x Président camembert 2" to listOf("Président camembert 2"),
            "1664 BLANC 500 ML" to listOf("1664 BLANC"),
            "Lait 1.5% 1 L" to listOf("Lait 1.5%"),
            "CHF 1.69 7 Up 150 G" to listOf("lemon soda", "7 Up"),
            "7 Up 150 G 1.69 CHF" to listOf("lemon soda", "7 Up"))
    for ((label, expectedTerms) in cases) {
      val terms = mutableListOf<String>()
      val images =
          object : FoodImageRepository {
            override suspend fun searchByTitle(title: String): FoodImageSearchResult {
              terms += title
              return FoodImageSearchResult.Failure(FoodImageSearchResult.Reason.HTTP, 403)
            }
          }
      val storage = FakeItemRepository()
      val repository =
          object : ItemRepository by storage {
            override fun addItems(submission: InventorySubmission): ItemWrite =
                ItemWrite.Queued(CompletableDeferred(Result.success(Unit)))
          }
      val selector = FoodImageSelector(images, catalog)
      val wrapped =
          ReceiptItemImages(backgroundScope, catalog) { { true } }.wrap(repository, selector)
      val receipt =
          InventorySubmission(
              "b3babbc3-725a-4980-a1a2-63cc377f4232",
              "owner",
              "home",
              listOf(StagedItem("0", label)))
      wrapped.addItems(receipt)
      runCurrent()
      assertEquals(label, expectedTerms, terms)
    }
  }

  @Test
  fun aLateImageRespectsBothAnAddedPhotoAndARenamedItem() = runTest {
    val storage = FakeItemRepository()
    val write = ItemWrite.Queued(CompletableDeferred(Result.success(Unit)))
    val repository =
        object : ItemRepository by storage {
          override fun addItems(submission: InventorySubmission): ItemWrite = write
        }
    val terms = mutableListOf<String>()
    val response = CompletableDeferred<FoodImageSearchResult>()
    val images =
        object : FoodImageRepository {
          override suspend fun searchByTitle(title: String): FoodImageSearchResult {
            terms += title
            return response.await()
          }
        }
    val catalog = imageCatalogFixture()
    val selector = FoodImageSelector(images, catalog)
    val wrapped =
        ReceiptItemImages(backgroundScope, catalog) { { true } }.wrap(repository, selector)
    val receipt =
        InventorySubmission(
            "b3babbc3-725a-4980-a1a2-63cc377f4232",
            "owner",
            "home",
            listOf(
                StagedItem("0", "CHIPS SALEE 150 G"),
                StagedItem("1", "CHIPS SALEE 150 G"),
                StagedItem("2", "2 CHIPS SALEE 150 G")))
    val saved =
        receipt.items.mapIndexed { index, item ->
          Item(
              id = receipt.itemId(index),
              name = item.name,
              ownerId = receipt.ownerId,
              householdId = receipt.householdId)
        }
    storage.emitItems(saved)
    assertSame(write, wrapped.addItems(receipt))
    runCurrent()
    assertEquals(listOf("potato chips"), terms)

    val photo = ItemImage(reference = "itemPhotos/user-photo")
    val withPhoto = saved[0].copy(image = photo)
    val renamed = saved[1].copy(name = "Autres chips")
    storage.emitItems(listOf(withPhoto, renamed, saved[2]))
    response.complete(
        FoodImageSearchResult.Found(
            FoodImage(
                url = "https://example.org/chips.jpg",
                author = "Jane Doe",
                sourceName = "Wikimedia Commons",
                sourceUrl = "https://example.org/chips",
                title = "Potato chips",
                license = "cc0",
                licenseUrl = "https://creativecommons.org/publicdomain/zero/1.0/",
                licenseVersion = "1.0",
                authorUrl = "https://example.org/jane")))
    runCurrent()

    val actual = storage.getFridgeItemsFromServer(receipt.householdId, receipt.ownerId)
    assertEquals(withPhoto, actual[0])
    assertEquals(renamed, actual[1])
    assertNull(actual[1].image)
    assertEquals(saved[2].name, actual[2].name)
    assertNotNull(actual[2].image)
    assertEquals(listOf("potato chips"), terms)
  }
}
