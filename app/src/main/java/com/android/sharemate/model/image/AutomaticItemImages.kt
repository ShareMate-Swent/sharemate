// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.image

import android.util.Log
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemImageUpdateResult
import com.android.sharemate.model.item.ItemRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Looks up an image for already saved items and applies it only while each target still matches.
 */
internal class AutomaticItemImages(
    private val items: ItemRepository,
    private val selector: FoodImageSelector,
) {
  suspend fun attach(
      query: String,
      targets: List<Pair<String, String>>,
      isSessionCurrent: () -> Boolean = { true },
  ) {
    try {
      if (!isSessionCurrent()) return
      val image = ItemImage.fromSelection(selector.selectAutomatic(query)) ?: return
      for ((id, savedName) in targets) {
        currentCoroutineContext().ensureActive()
        if (!isSessionCurrent()) return
        val result = items.updateItemImageIfAbsent(id, savedName, image)
        if (result is ItemImageUpdateResult.Error) {
          if (result.cause is CancellationException) throw result.cause
          Log.w(TAG, "Could not attach the automatic image", result.cause)
        }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, "Automatic image lookup failed", failure)
    }
  }

  private companion object {
    const val TAG = "AutomaticItemImages"
  }
}
