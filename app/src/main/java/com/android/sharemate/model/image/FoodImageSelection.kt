// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.image

import com.android.sharemate.model.catalog.FoodCatalog
import com.android.sharemate.model.image.FoodImageTimeouts.IMAGE_LOOKUP_CANDIDATE_INCREMENT
import com.android.sharemate.model.image.FoodImageTimeouts.IMAGE_LOOKUP_INITIAL_CANDIDATES
import com.android.sharemate.model.image.FoodImageTimeouts.IMAGE_LOOKUP_MAX_ATTEMPTS
import com.android.sharemate.model.image.FoodImageTimeouts.IMAGE_LOOKUP_RETRY_DELAY_MS
import com.android.sharemate.model.image.FoodImageTimeouts.IMAGE_LOOKUP_TIMEOUT_MS
import java.io.IOException
import java.net.HttpURLConnection.HTTP_CLIENT_TIMEOUT
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Visuel choisi pour un aliment, sans dépendance à l'interface Android. */
sealed interface FoodImageSelection {
  data class PersonalPhoto(val reference: String) : FoodImageSelection

  data class RemoteImage(val image: FoodImage) : FoodImageSelection

  data object Generic : FoodImageSelection
}

/**
 * Choisit la source visuelle d'un aliment.
 *
 * Le ViewModel recherche une image après avoir enregistré l'aliment avec un placeholder. Un échec
 * de recherche conserve ce placeholder sans remettre en cause la création.
 */
class FoodImageSelector(
    private val repository: FoodImageRepository,
    private val catalog: FoodCatalog? = null,
) {
  suspend fun select(title: String, personalPhotoReference: String? = null): FoodImageSelection {
    val personalReference = personalPhotoReference?.takeIf { it.isNotBlank() }
    if (personalReference != null) {
      return FoodImageSelection.PersonalPhoto(personalReference)
    }

    val article = preferredArticle(title)
    if (article != null) return article
    return when (val result = repository.searchByTitle(title)) {
      is FoodImageSearchResult.Found -> FoodImageSelection.RemoteImage(result.image)
      FoodImageSearchResult.NotFound,
      is FoodImageSearchResult.Failure -> FoodImageSelection.Generic
    }
  }

  private suspend fun preferredArticle(title: String): FoodImageSelection.RemoteImage? {
    val result =
        try {
          withTimeoutOrNull(IMAGE_LOOKUP_TIMEOUT_MS) { repository.exactArticleImage(title) }
        } catch (_: IOException) {
          currentCoroutineContext().ensureActive()
          null
        }
    return (result as? FoodImageSearchResult.Found)?.let {
      FoodImageSelection.RemoteImage(it.image)
    }
  }

  /** Tries the catalog term before the original query and keeps the generic image on a miss. */
  suspend fun selectAutomatic(title: String): FoodImageSelection {
    val catalogTitle = catalog?.lookup(title)?.imageSearchName?.trim().orEmpty()
    if (catalogTitle.isNotEmpty() &&
        !catalogTitle.equals(title.trim().replace(imageTitleSpaces, " "), ignoreCase = true)) {
      try {
        val match = withTimeoutOrNull(IMAGE_LOOKUP_TIMEOUT_MS) { select(catalogTitle) }
        if (match is FoodImageSelection.RemoteImage) return match
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
      }
    }
    return findAutomatic(title) ?: FoodImageSelection.Generic
  }

  // Expand the candidate pool on empty results, deadlines and temporary service failures.
  private suspend fun findAutomatic(title: String): FoodImageSelection.RemoteImage? {
    preferredArticle(title)?.let {
      return it
    }
    repeat(IMAGE_LOOKUP_MAX_ATTEMPTS) { attempt ->
      currentCoroutineContext().ensureActive()
      val candidateLimit =
          if (attempt == 0) IMAGE_LOOKUP_INITIAL_CANDIDATES
          else IMAGE_LOOKUP_INITIAL_CANDIDATES + IMAGE_LOOKUP_CANDIDATE_INCREMENT
      val result =
          try {
            withTimeoutOrNull(IMAGE_LOOKUP_TIMEOUT_MS) {
              if (attempt == IMAGE_LOOKUP_MAX_ATTEMPTS - 1)
                  repository.searchFileTitles(title, candidateLimit)
              else repository.searchByTitle(title, candidateLimit)
            }
          } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            FoodImageSearchResult.Failure(FoodImageSearchResult.Reason.NETWORK)
          }
      currentCoroutineContext().ensureActive()
      when (result) {
        is FoodImageSearchResult.Found -> return FoodImageSelection.RemoteImage(result.image)
        FoodImageSearchResult.NotFound -> Unit
        is FoodImageSearchResult.Failure -> if (!result.isRetryable()) return null
        null -> Unit // Only this attempt's own deadline expired.
      }
      if (attempt + 1 < IMAGE_LOOKUP_MAX_ATTEMPTS) {
        delay(IMAGE_LOOKUP_RETRY_DELAY_MS)
      }
    }
    return null
  }

  private fun FoodImageSearchResult.Failure.isRetryable(): Boolean =
      reason == FoodImageSearchResult.Reason.NETWORK ||
          (reason == FoodImageSearchResult.Reason.HTTP &&
              (httpStatus == HTTP_CLIENT_TIMEOUT ||
                  httpStatus == HTTP_TOO_MANY_REQUESTS ||
                  (httpStatus ?: 0) in HTTP_SERVER_ERROR_CODES))
}

private val imageTitleSpaces = Regex("""[\s\p{Zs}]+""")
private const val HTTP_TOO_MANY_REQUESTS = 429
private val HTTP_SERVER_ERROR_CODES = 500..599
