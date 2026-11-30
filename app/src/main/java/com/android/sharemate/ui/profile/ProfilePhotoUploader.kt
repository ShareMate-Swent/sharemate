// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.profile

import com.android.sharemate.model.image.PersonalPhotoFiles
import com.android.sharemate.model.profile.ProfilePhotoRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
 * upload keeps the copy so [retry] uploads the same photo again; the copy is deleted once uploaded,
 * replaced by a newer photo, or on [close].
 *
 * @param profilePhotoRepository Uploads a new profile photo and makes it the account photo.
 * @param photoFiles Copies the picked image into a private JPEG/PNG file of at most 5 MiB.
 * @param scope Runs the uploads; cancelled with its owner.
 * @param onUploaded Called once after each successful upload, to refresh the session.
 * @param onChanged Called with the new state after every change.
 */
class ProfilePhotoUploader(
    private val profilePhotoRepository: ProfilePhotoRepository,
    private val photoFiles: PersonalPhotoFiles,
    private val scope: CoroutineScope,
    private val onUploaded: () -> Unit,
    private val onChanged: (PhotoUploadState) -> Unit,
) {
  private val mutableState = MutableStateFlow(PhotoUploadState())
  private var currentUserId: String? = null
  private var pendingPhoto: File? = null
  private var upload: Job? = null
  private var closed = false

  /** The state as of now. */
  val state: PhotoUploadState
    get() = mutableState.value

  /** Sets the user the next upload is made for. */
  fun switchUser(userId: String) {
    currentUserId = userId
  }

  /**
   * Copies the photo confirmed in the camera/gallery dialog, then uploads it as the new profile
   * photo. An unreadable photo shows [ProfilePhotoError.INVALID_PHOTO]; a failed upload keeps the
   * old photo and shows [ProfilePhotoError.UPLOAD_FAILED]. Ignored while uploading.
   *
   * @param fromCamera True for a camera capture, which is downscaled and encoded as JPEG.
   */
  suspend fun change(uri: String, fromCamera: Boolean) {
    if (state.isUploading) return
    val copy = copyOrReportInvalid(uri, fromCamera) ?: return
    if (closed || state.isUploading) {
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

  /**
   * Stops the upload in progress and deletes a copy that was not uploaded. The deletion outlives
   * [scope], which is cancelled with its owner.
   */
  fun close() {
    closed = true
    val running = upload
    running?.cancel()
    val photo = pendingPhoto ?: return
    // Let a cancelled upload stop reading the file before it is deleted.
    CoroutineScope(Dispatchers.Main.immediate).launch {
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
          if (uploadSucceeded(userId, photo)) onUploadSucceeded(photo)
          else update { it.copy(error = ProfilePhotoError.UPLOAD_FAILED) }
        }
  }

  private suspend fun uploadSucceeded(userId: String, photo: File): Boolean =
      try {
        profilePhotoRepository.upload(userId, photo).isSuccess
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        false
      } finally {
        update { it.copy(isUploading = false) }
      }

  private suspend fun onUploadSucceeded(photo: File) {
    pendingPhoto = null
    onUploaded()
    withContext(NonCancellable) { photoFiles.delete(photo) }
  }

  private fun update(transform: (PhotoUploadState) -> PhotoUploadState) {
    onChanged(mutableState.updateAndGet(transform))
  }
}
