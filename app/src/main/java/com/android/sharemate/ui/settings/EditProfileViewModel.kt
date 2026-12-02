// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.image.PersonalPhotoFiles
import com.android.sharemate.model.image.UPLOAD_TIMEOUT_MS
import com.android.sharemate.model.profile.ProfilePhotoRepository
import com.android.sharemate.model.user.PseudoRepository
import com.android.sharemate.ui.profile.ProfilePhotoError
import com.android.sharemate.ui.profile.ProfilePhotoUploader
import com.android.sharemate.ui.profile.ProfilePseudoEditor
import com.android.sharemate.ui.profile.PseudoEditError
import com.android.sharemate.ui.profile.PseudoEditState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the Edit profile page shows: the profile photo and the editable pseudo.
 *
 * @property photoUrl Account photo URL; null when the UI should show a placeholder avatar.
 * @property pseudo The editable public pseudo.
 * @property savedPseudo The last pseudo successfully loaded or saved.
 * @property isLoadingPseudo Whether the public pseudo is being loaded.
 * @property isSavingPseudo Whether a pseudo update is in progress.
 * @property pseudoError The last pseudo load or save failure.
 * @property isUploadingPhoto Whether a new profile photo is being uploaded.
 * @property photoError The last profile photo failure, cleared by the next attempt.
 */
data class EditProfileUiState(
    val photoUrl: String? = null,
    val pseudo: String = "",
    val savedPseudo: String? = null,
    val isLoadingPseudo: Boolean = false,
    val isSavingPseudo: Boolean = false,
    val pseudoError: PseudoEditError? = null,
    val isUploadingPhoto: Boolean = false,
    val photoError: ProfilePhotoError? = null,
) {
  /** Whether the current pseudo can be saved. */
  val canSavePseudo: Boolean
    get() =
        PseudoEditState(
                pseudo = pseudo,
                savedPseudo = savedPseudo,
                isLoading = isLoadingPseudo,
                isSaving = isSavingPseudo,
                error = pseudoError)
            .canSave
}

/**
 * Edits the signed-in user's public pseudo and profile photo.
 *
 * The pseudo is edited by a [ProfilePseudoEditor] and the photo by a [ProfilePhotoUploader]; this
 * class follows the session, tells them which user is signed in, and combines their states with the
 * account photo into one [EditProfileUiState].
 *
 * @param authRepository Provides the current authenticated session and refreshes it after an
 *   upload.
 * @param pseudoRepository Reads and updates the signed-in user's public pseudo.
 * @param profilePhotoRepository Uploads a new profile photo and makes it the account photo.
 * @param photoFiles Copies the picked image into a private JPEG/PNG file of at most 5 MiB.
 */
class EditProfileViewModel(
    private val authRepository: AuthRepository,
    pseudoRepository: PseudoRepository,
    profilePhotoRepository: ProfilePhotoRepository,
    photoFiles: PersonalPhotoFiles,
) : ViewModel() {
  private val mutableState = MutableStateFlow(EditProfileUiState())
  /** The photo and pseudo rendered by the Edit profile page. */
  val state = mutableState.asStateFlow()

  private val pseudoEditor =
      ProfilePseudoEditor(pseudoRepository, viewModelScope) { edit ->
        mutableState.update { it.withPseudoEdit(edit) }
      }
  private val photoUploader =
      ProfilePhotoUploader(
          profilePhotoRepository,
          photoFiles,
          viewModelScope,
          Dispatchers.Main.immediate,
          UPLOAD_TIMEOUT_MS,
          onUploaded = authRepository::refreshSession) { upload ->
            mutableState.update {
              it.copy(isUploadingPhoto = upload.isUploading, photoError = upload.error)
            }
          }

  init {
    viewModelScope.launch {
      authRepository.session.filterNotNull().collect { session ->
        mutableState.update { it.copy(photoUrl = session.photoUrl) }
      }
    }
    viewModelScope.launch {
      authRepository.session
          .filterNotNull()
          .map { it.uid }
          .distinctUntilChanged()
          .collectLatest { userId ->
            photoUploader.switchUser(userId)
            pseudoEditor.switchUser(userId)
          }
    }
  }

  /** Updates the pseudo being edited without saving it yet; input past the maximum is dropped. */
  fun updatePseudo(pseudo: String) = pseudoEditor.updatePseudo(pseudo)

  /** Loads the saved pseudo again after a failure; saving stays blocked until it succeeds. */
  fun retryLoadPseudo() = pseudoEditor.retryLoad()

  /** Saves the edited pseudo as the public profile name for the current signed-in user. */
  fun savePseudo() = pseudoEditor.save()

  /**
   * Copies the photo confirmed in the camera/gallery dialog, then uploads it as the new profile
   * photo. The page shows it once the session is refreshed. An unreadable photo shows
   * [ProfilePhotoError.INVALID_PHOTO]; a failed upload keeps the old photo and shows
   * [ProfilePhotoError.UPLOAD_FAILED]. Ignored while uploading.
   *
   * @param fromCamera True for a camera capture, which is downscaled and encoded as JPEG.
   */
  suspend fun changePhoto(uri: String, fromCamera: Boolean) = photoUploader.change(uri, fromCamera)

  /** Uploads the photo of the last failed upload again. */
  fun retryPhotoUpload() = photoUploader.retry()

  /** Also deletes a photo not uploaded yet; this outlives [viewModelScope], cancelled here. */
  override fun onCleared() = photoUploader.close()
}

private fun EditProfileUiState.withPseudoEdit(edit: PseudoEditState) =
    copy(
        pseudo = edit.pseudo,
        savedPseudo = edit.savedPseudo,
        isLoadingPseudo = edit.isLoading,
        isSavingPseudo = edit.isSaving,
        pseudoError = edit.error,
    )
