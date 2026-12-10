// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.image

import com.android.sharemate.model.catalog.FoodCatalog
import com.android.sharemate.model.image.FoodImageSearchResult.Failure
import com.android.sharemate.model.image.FoodImageSearchResult.Found
import com.android.sharemate.model.image.FoodImageSearchResult.NotFound
import com.android.sharemate.model.image.FoodImageSearchResult.Reason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

internal fun imageCatalogFixture() =
    FoodCatalog.fromJson(
        """
        {"foods":[
          {"ingredientKey":"potato-chips","searchName":"potato chips",
           "fridgeAliases":["chips salée"],"imageSearchName":"potato chips"},
          {"ingredientKey":"salted-butter","aliases":["beurre salé"],"imageSearchName":"butter"},
          {"ingredientKey":"unsalted-butter","aliases":["beurre doux"],"imageSearchName":"butter"},
          {"ingredientKey":"food-one","aliases":["ambiguous"],"imageSearchName":"food one"},
          {"ingredientKey":"food-two","aliases":["ambiguous"],"imageSearchName":"food two"},
          {"ingredientKey":"plain-food","aliases":["no image term"]}
        ]}
        """
            .trimIndent())

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogImageSearchTest {
  @Test
  fun emptyCatalogSearchRetriesTheCatalogTerm() = runTest {
    var searches = 0
    val repository = RecordingImages { if (searches++ == 0) NotFound else Found(image) }

    val result = FoodImageSelector(repository, imageCatalogFixture()).selectAutomatic(CHIPS)

    assertEquals(FoodImageSelection.RemoteImage(image), result)
    assertEquals(listOf("potato chips", "potato chips"), repository.terms)
  }

  @Test
  fun fallsBackToTheFullOriginalSearchAfterTheCatalogSearchIsExhausted() = runTest {
    val repository =
        RecordingImages(fileResult = { if (it == CHIPS) Found(image) else NotFound }) { NotFound }

    val result = FoodImageSelector(repository, imageCatalogFixture()).selectAutomatic(CHIPS)

    assertEquals(FoodImageSelection.RemoteImage(image), result)
    assertEquals(
        listOf(
            "article:potato chips",
            "search:potato chips",
            "search:potato chips",
            "files:potato chips",
            "article:$CHIPS",
            "search:$CHIPS",
            "search:$CHIPS",
            "files:$CHIPS"),
        repository.attempts)
  }

  @Test
  fun failedSearchesKeepThePlaceholderAndEquivalentNamesAreOnlySearchedOnce() = runTest {
    val repository = RecordingImages { denied }
    val selector = FoodImageSelector(repository, imageCatalogFixture())

    assertEquals(FoodImageSelection.Generic, selector.selectAutomatic(CHIPS))
    for (title in listOf("unknown", "ambiguous", "no image term", "PoTaTo  Chips")) {
      assertEquals(FoodImageSelection.Generic, selector.selectAutomatic(title))
    }

    assertEquals(
        listOf("potato chips", CHIPS, "unknown", "ambiguous", "no image term", "potato chips"),
        repository.terms)
  }

  @Test
  fun firstProviderCallUsesTheCatalogTermEvenWhenOriginalIsAValidArticle() = runTest {
    val repository = RecordingImages(originalArticle = true) { Found(image) }

    val result = FoodImageSelector(repository, imageCatalogFixture()).selectAutomatic(CHIPS)

    assertEquals(FoodImageSelection.RemoteImage(image), result)
    assertEquals(listOf("potato chips"), repository.articleTerms)
    assertEquals(listOf("potato chips"), repository.terms)
  }

  private class RecordingImages(
      private val originalArticle: Boolean = false,
      private val fileResult: ((String) -> FoodImageSearchResult)? = null,
      private val result: (String) -> FoodImageSearchResult,
  ) : FoodImageRepository {
    val attempts = mutableListOf<String>()
    val articleTerms = mutableListOf<String>()
    val terms = mutableListOf<String>()

    override suspend fun exactArticleImage(title: String): FoodImageSearchResult {
      attempts += "article:$title"
      articleTerms += title
      return if (originalArticle && title == CHIPS) Found(image) else NotFound
    }

    override suspend fun searchByTitle(title: String): FoodImageSearchResult {
      attempts += "search:$title"
      terms += title
      return result(title)
    }

    override suspend fun searchFileTitles(
        title: String,
        candidateLimit: Int
    ): FoodImageSearchResult {
      attempts += "files:$title"
      return (fileResult ?: result)(title)
    }
  }

  private companion object {
    const val CHIPS = "chips salee"
    val denied = Failure(Reason.HTTP, 403)
    val image =
        FoodImage(
            url = "https://example.org/chips.jpg",
            author = "Jane Doe",
            sourceName = "Wikimedia Commons",
            sourceUrl = "https://example.org/chips",
            title = "Potato chips",
            license = "cc0",
            licenseUrl = "https://creativecommons.org/publicdomain/zero/1.0/",
            licenseVersion = "1.0",
            authorUrl = "https://example.org/jane")
  }
}
