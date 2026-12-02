// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import android.util.Log
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemAdd
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemImageUpdateResult
import com.android.sharemate.model.item.ItemRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private const val TAG = "ItemCreationCoordinator"
private const val ADD_REJECTED_MESSAGE = "The new item was rejected before submission"
private const val ADD_REFUSED_MESSAGE = "The server refused the new item"
private const val IMAGE_LOOKUP_FAILED_MESSAGE = "The automatic image of a new item failed"

/**
 * Submits a new item and carries out what follows it, without ever making the form wait for the
 * server.
 *
 * The item is submitted at once, offline too, and the caller closes the form on [ItemAdd.Queued].
 * In the background this class then awaits the server's answer:
 * - success: the personal photo taken from the form is uploaded, or else an automatic image is
 *   looked up. Both read the item on the server, so they only run once the add is confirmed;
 * - refusal: nothing else runs, the photo copy is deleted and [onSyncFailure] is told the item name
 *   (the snapshot listeners roll the item back by themselves).
 *
 * Nothing is retried: the item id and payload never change, and the image work runs at most once.
 * If the process dies before the answer, the SDK replays the write but this follow-up is lost, so
 * the item stays without an image.
 *
 * @param items Where the item is written and its image attached.
 * @param foodImageSelector Chooses the automatic image of an item without a personal photo.
 * @param personalPhotos Holder of the form's photo draft, or null when photos are unavailable.
 * @param scope Scope of the background follow-up; cancelling it stops waiting for the server.
 * @param onSyncFailure Called with the item name when the server refuses the item.
 */
class ItemCreationCoordinator(
    private val items: ItemRepository,
    private val foodImageSelector: FoodImageSelector,
    private val personalPhotos: PersonalPhotoController?,
    private val scope: CoroutineScope,
    private val onSyncFailure: (itemName: String) -> Unit,
) {
  private val followUps = mutableMapOf<String, Job>()

  /**
   * Submits [item] and returns right away, whatever the connectivity. On [ItemAdd.Queued] the photo
   * draft is taken over and the follow-up starts; on [ItemAdd.Rejected] nothing starts and the
   * draft stays in the form.
   */
  fun submit(item: Item): ItemAdd {
    val add = items.addItem(item)
    if (add is ItemAdd.Queued) follow(add, item.name, takePhoto())
    (add as? ItemAdd.Rejected)?.let { Log.w(TAG, ADD_REJECTED_MESSAGE, it.cause) }
    return add
  }

  /**
   * Skips the image lookup or photo upload that still waits for the add of [itemId], because the
   * item is being deleted: it would only leave a photo in Storage that nobody can reach. The photo
   * copy is deleted. Has no effect once the upload has started: its removal is then handled by
   * [PersonalPhotoController.prepareRemoval]. Call it from the main thread, like [submit].
   */
  fun cancelFollowUp(itemId: String) {
    followUps.remove(itemId)?.cancel()
  }

  private fun takePhoto(): FormPhoto? {
    val photos = personalPhotos ?: return null
    return photos.takeDraft()?.let { FormPhoto(it, photos) }
  }

  private fun follow(add: ItemAdd.Queued, name: String, photo: FormPhoto?) {
    val job =
        scope.launch {
          val result = awaitConfirmation(add, photo)
          if (result.isSuccess) attachImage(add.itemId, name, photo)
          else reportRefusal(name, photo, result.exceptionOrNull())
        }
    followUps[add.itemId] = job
    job.invokeOnCompletion { followUps.remove(add.itemId) }
  }

  // Checks for cancellation before ownership of the photo passes to the upload, which follows
  // without suspending.
  private suspend fun awaitConfirmation(add: ItemAdd.Queued, photo: FormPhoto?): Result<Unit> =
      try {
        add.confirmation.await().also { currentCoroutineContext().ensureActive() }
      } catch (cancelled: CancellationException) {
        discard(photo)
        throw cancelled
      }

  private suspend fun attachImage(itemId: String, name: String, photo: FormPhoto?) {
    if (photo != null) photo.controller.attachCreated(itemId, name, photo.file)
    else lookUpImage(itemId, name)
  }

  private suspend fun lookUpImage(itemId: String, name: String) {
    try {
      val image = ItemImage.fromSelection(foodImageSelector.selectAutomatic(name)) ?: return
      currentCoroutineContext().ensureActive()
      logIfFailed(items.updateItemImageIfAbsent(itemId, name, image))
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, IMAGE_LOOKUP_FAILED_MESSAGE, failure)
    }
  }

  private fun logIfFailed(result: ItemImageUpdateResult) {
    if (result !is ItemImageUpdateResult.Error) return
    if (result.cause is CancellationException) throw result.cause
    Log.w(TAG, IMAGE_LOOKUP_FAILED_MESSAGE, result.cause)
  }

  private fun reportRefusal(name: String, photo: FormPhoto?, cause: Throwable?) {
    Log.w(TAG, ADD_REFUSED_MESSAGE, cause)
    discard(photo)
    onSyncFailure(name)
  }

  private fun discard(photo: FormPhoto?) {
    photo?.let { it.controller.discard(it.file) }
  }

  /** The photo taken from the form and the controller that owns its file. */
  private class FormPhoto(val file: File, val controller: PersonalPhotoController)
}
