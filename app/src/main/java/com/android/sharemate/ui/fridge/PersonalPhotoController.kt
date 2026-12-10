// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.model.image.FridgeImageCacheSession
import com.android.sharemate.model.image.PersonalPhotoFiles
import com.android.sharemate.model.image.PersonalPhotoReference
import com.android.sharemate.model.image.PersonalPhotoRepository
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemImageUpdateResult
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.isStoredPersonalPhoto
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class PersonalPhotoDraft(
    val file: File? = null,
    val importing: Boolean = false,
    val rejected: Boolean = false
)

/** Owns one form draft and the photo work of this fridge session. */
class PersonalPhotoController(
    private val items: ItemRepository,
    private val storage: PersonalPhotoRepository,
    private val files: PersonalPhotoFiles,
    private val scope: CoroutineScope,
    internal val imageCache: FridgeImageCacheSession? = null,
) {
  private val mutableDraft = MutableStateFlow(PersonalPhotoDraft())
  val draft = mutableDraft.asStateFlow()
  private val mutableFailure = MutableStateFlow<String?>(null)
  val failure = mutableFailure.asStateFlow()
  private var importing: Job? = null
  private var errorTimer: Job? = null
  private val uploads = mutableMapOf<String, Job>()

  fun select(uri: String?) {
    if (uri == null || draft.value.importing) return
    importing =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
          try {
            selectAndWait(uri)
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            // The rejected draft supplies the gallery error; the camera awaits and handles
            // failures.
          }
        }
  }

  /** The photo flow retains its source until this copy finishes, including cancellation cleanup. */
  suspend fun selectAndWait(uri: String) = selectAndWait(uri, fromCamera = false)

  suspend fun selectAndWait(uri: String, fromCamera: Boolean) {
    check(!draft.value.importing)
    scope.coroutineContext.ensureActive()
    importing = currentCoroutineContext().job
    val previous = draft.value.file
    val pending = PersonalPhotoDraft(previous, importing = true)
    mutableDraft.value = pending
    var candidate: File? = null
    try {
      candidate = files.copy(uri, fromCamera)
      currentCoroutineContext().ensureActive()
      scope.coroutineContext.ensureActive()
      mutableDraft.value = PersonalPhotoDraft(candidate)
      candidate = null
      previous?.let { release(it) }
    } catch (cancelled: CancellationException) {
      if (draft.value === pending) mutableDraft.value = PersonalPhotoDraft(previous)
      throw cancelled
    } catch (failure: Exception) {
      currentCoroutineContext().ensureActive()
      mutableDraft.value = PersonalPhotoDraft(previous, rejected = true)
      throw failure
    } finally {
      candidate?.let { release(it) }
    }
  }

  /** Discards form ownership. It can also run after the session scope has been cancelled. */
  fun discardDraft() {
    importing?.cancel()
    val file = takeDraft() ?: return
    scope.launch(start = CoroutineStart.UNDISPATCHED) { release(file) }
  }

  /**
   * Deletes a copy obtained from [takeDraft] that will never be uploaded, because the item it was
   * meant for was not created. Can also run after the session scope has been cancelled.
   */
  fun discard(file: File) {
    scope.launch(start = CoroutineStart.UNDISPATCHED) { release(file) }
  }

  /** Transfers the private copy to the upload after item creation is confirmed. */
  fun takeDraft(): File? {
    val file = draft.value.file
    mutableDraft.value = PersonalPhotoDraft()
    return file
  }

  fun attachCreated(itemId: String, name: String, file: File) {
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      uploads[itemId] = coroutineContext.job
      try {
        ensureActive()
        val attached =
            withTimeoutOrNull(PHOTO_OPERATION_TIMEOUT_MS) {
              val reference = storage.upload(itemId, file).getOrThrow()
              ensureActive()
              when (val result =
                  // A chosen photo follows the item id: a rename must not discard it.
                  items.updateItemImageIfAbsent(
                      itemId, expectedName = null, ItemImage(reference = reference.path))) {
                ItemImageUpdateResult.Updated -> true
                ItemImageUpdateResult.Ignored -> {
                  storage.delete(reference)
                  false
                }
                // A failed wait does not prove the transaction never committed.
                is ItemImageUpdateResult.Error -> throw result.cause
              }
            }
        if (attached != true) reportFailure(name)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        reportFailure(name)
      } finally {
        release(file)
        uploads.remove(itemId)
      }
    }
  }

  internal suspend fun download(reference: PersonalPhotoReference): ByteArray =
      storage.load(reference).getOrThrow()

  suspend fun prepareRemoval(item: Item) {
    val upload = uploads[item.id]
    val hasPhoto = item.image?.isStoredPersonalPhoto() == true
    if (upload == null && !hasPhoto) return
    // Keep the item present until Storage authorizes and confirms removal.
    upload?.join()
    check(
        withTimeoutOrNull(PHOTO_OPERATION_TIMEOUT_MS) {
          storage.deleteAttached(item.id).getOrThrow()
          true
        } == true)
  }

  private suspend fun release(file: File) = withContext(NonCancellable) { files.delete(file) }

  private fun reportFailure(name: String) {
    errorTimer?.cancel()
    mutableFailure.value = name
    errorTimer =
        scope.launch {
          delay(PHOTO_ERROR_DURATION_MS)
          mutableFailure.value = null
        }
  }

  private companion object {
    const val PHOTO_OPERATION_TIMEOUT_MS = 20_000L
    const val PHOTO_ERROR_DURATION_MS = 10_000L
  }
}
