// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.profile

import com.android.sharemate.model.image.PersonalPhotoFiles
import com.android.sharemate.model.profile.ProfilePhotoRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What a [ProfilePhotoUploader] knows about the photo being changed.
 *
 * @property isUploading Whether a new profile photo is being uploaded.
 * @property error The last photo failure, cleared by the next attempt.
 */
data class PhotoUploadState(
    val isUploading: Boolean = false,
    val error: ProfilePhotoError? = null,
)

/**
 * Changes the signed-in user's profile photo, for the screens that let them do it.
 *
 * A new photo is copied into a private file, then uploaded with [ProfilePhotoRepository]. A failed
 * or timed-out upload keeps the copy so [retry] uploads the same photo again; the copy is deleted
 * once uploaded, replaced by a newer photo, when the user changes, or on [close].
 *
 * A photo only ever goes to the user it was picked for: when [switchUser] gets another user, the
 * upload in progress is cancelled, the copy is deleted and the state is reset, so a failed photo of
 * one account is never retried as the next account and never refreshes its session.
 *
 * @param profilePhotoRepository Uploads a new profile photo and makes it the account photo.
 * @param photoFiles Copies the picked image into a private JPEG/PNG file of at most 5 MiB.
 * @param scope Runs the uploads; cancelled with its owner.
 * @param cleanupDispatcher Runs the deletion of a copy once its upload has stopped; it must outlive
 *   [scope], which is cancelled with its owner.
 * @param uploadTimeoutMillis Longest wait for one upload. Offline or on a very slow network the
 *   Storage SDK keeps retrying for minutes without failing, so an upload that takes longer is
 *   cancelled and reported as [ProfilePhotoError.UPLOAD_FAILED], and [retry] uploads the same copy.
 * @param onUploaded Called once after each successful upload, to refresh the session.
 * @param onChanged Called with the new state after every change.
 */
class ProfilePhotoUploader(
    private val profilePhotoRepository: ProfilePhotoRepository,
    private val photoFiles: PersonalPhotoFiles,
    private val scope: CoroutineScope,
    private val cleanupDispatcher: CoroutineDispatcher,
    private val uploadTimeoutMillis: Long,
    private val onUploaded: () -> Unit,
    private val onChanged: (PhotoUploadState) -> Unit,
) {
  /** The state as of now. */
  var state = PhotoUploadState()
    private set

  private var currentUserId: String? = null
  private var pendingPhoto: File? = null
  private var upload: Job? = null
  private var closed = false

  /**
   * Sets the user the next upload is made for. When it replaces another user, the photo of that
   * user is dropped: its upload is cancelled, its copy deleted and the state reset.
   */
  fun switchUser(userId: String) {
    if (currentUserId != null && currentUserId != userId) {
      discardPendingPhoto()
      update { PhotoUploadState() }
    }
    currentUserId = userId
  }

  /**
   * Copies the photo confirmed in the camera/gallery dialog, then uploads it as the new profile
   * photo. An unreadable photo shows [ProfilePhotoError.INVALID_PHOTO]; a failed upload keeps the
   * old photo and shows [ProfilePhotoError.UPLOAD_FAILED]. Ignored while uploading. A photo that is
   * copied after the user changed or after [close] is deleted without being uploaded.
   *
   * @param fromCamera True for a camera capture, which is downscaled and encoded as JPEG.
   */
  suspend fun change(uri: String, fromCamera: Boolean) {
    if (state.isUploading) return
    val userId = currentUserId
    val copy = copyOrReportInvalid(uri, fromCamera) ?: return
    if (closed || currentUserId != userId || state.isUploading) {
      withContext(NonCancellable) { photoFiles.delete(copy) }
      return
    }
    val previous = pendingPhoto
    pendingPhoto = copy
    previous?.let { withContext(NonCancellable) { photoFiles.delete(it) } }
    startUpload()
  }

  /** Uploads the photo of the last failed upload again; nothing is copied a second time. */
  fun retry() {
    if (!state.isUploading) startUpload()
  }

  /** Stops the upload in progress and deletes a copy that was not uploaded. */
  fun close() {
    closed = true
    discardPendingPhoto()
  }

  private fun discardPendingPhoto() {
    val running = upload
    upload = null
    running?.cancel()
    val photo = pendingPhoto ?: return
    pendingPhoto = null
    // Let a cancelled upload stop reading the file before it is deleted.
    CoroutineScope(cleanupDispatcher).launch {
      running?.join()
      photoFiles.delete(photo)
    }
  }

  private suspend fun copyOrReportInvalid(uri: String, fromCamera: Boolean): File? =
      try {
        photoFiles.copy(uri, fromCamera)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        update { it.copy(error = ProfilePhotoError.INVALID_PHOTO) }
        null
      }

  private fun startUpload() {
    val photo = pendingPhoto ?: return
    val userId = currentUserId ?: return
    update { it.copy(isUploading = true, error = null) }
    upload =
        scope.launch {
          val succeeded = uploadSucceeded(userId, photo)
          // After a user change the copy is deleted by switchUser: nothing is reported or
          // refreshed.
          if (currentUserId != userId) return@launch
          if (succeeded) onUploadSucceeded(photo)
          else update { it.copy(error = ProfilePhotoError.UPLOAD_FAILED) }
        }
  }

  private suspend fun uploadSucceeded(userId: String, photo: File): Boolean =
      try {
        withTimeoutOrNull(uploadTimeoutMillis) { profilePhotoRepository.upload(userId, photo) }
            ?.isSuccess == true
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        false
      } finally {
        if (currentUserId == userId) update { it.copy(isUploading = false) }
      }

  private suspend fun onUploadSucceeded(photo: File) {
    pendingPhoto = null
    onUploaded()
    withContext(NonCancellable) { photoFiles.delete(photo) }
  }

  private fun update(transform: (PhotoUploadState) -> PhotoUploadState) {
    state = transform(state)
    onChanged(state)
  }
}
