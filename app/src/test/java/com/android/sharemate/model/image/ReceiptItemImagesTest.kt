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
  fun receiptSearchPreservesNumericProductNames() = runTest {
    val catalog =
        FoodCatalog.fromJson(
            """{"foods":[{"ingredientKey":"numeric-brand","fridgeAliases":["7 Up"],"imageSearchName":"lemon soda"}]}""")
    val cases =
        listOf(
            "7 Up 150 G" to "7 Up",
            "2 x 7 Up 500 ML" to "7 Up",
            "7 Up 2 x 150 G" to "7 Up",
            "7 Up 150 G x 3" to "7 Up",
            "1.69 x Président camembert 2" to "Président camembert 2",
            "1664 BLANC 500 ML" to "1664 BLANC",
            "Lait 1.5% 1 L" to "Lait 1.5%",
            "CHF 1.69 7 Up 150 G" to "7 Up",
            "7 Up 150 G 1.69 CHF" to "7 Up")
    for ((label, expected) in cases) {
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
      val wrapped = ReceiptItemImages(backgroundScope) { { true } }.wrap(repository, selector)
      val receipt =
          InventorySubmission(
              "b3babbc3-725a-4980-a1a2-63cc377f4232",
              "owner",
              "home",
              listOf(StagedItem("0", label)))
      wrapped.addItems(receipt)
      runCurrent()
      val expectedTerms =
          if (expected == "7 Up") listOf("lemon soda", expected) else listOf(expected)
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
    val selector = FoodImageSelector(images, imageCatalogFixture())
    val wrapped = ReceiptItemImages(backgroundScope) { { true } }.wrap(repository, selector)
    val receipt =
        InventorySubmission(
            "b3babbc3-725a-4980-a1a2-63cc377f4232",
            "owner",
            "home",
            (0..2).map { StagedItem(it.toString(), "CHIPS SALEE 150 G") })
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
