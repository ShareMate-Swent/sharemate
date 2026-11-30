// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.profile

import com.android.sharemate.model.auth.AuthError
import com.android.sharemate.model.auth.AuthException
import com.android.sharemate.model.user.MAX_PSEUDO_LENGTH
import com.android.sharemate.model.user.PseudoRepository
import com.android.sharemate.model.user.trimPseudoPadding
import com.android.sharemate.model.user.validatePseudo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/** Why the pseudo could not be loaded or saved; a load failure blocks saving until retried. */
enum class PseudoEditError {
  LOAD_FAILED,
  SAVE_FAILED,

  /** The pseudo is already claimed by another user. */
  PSEUDO_TAKEN
}

/**
 * What a [ProfilePseudoEditor] knows about the pseudo being edited.
 *
 * @property pseudo The editable public pseudo.
 * @property savedPseudo The last pseudo successfully loaded or saved.
 * @property isLoading Whether the saved pseudo is being loaded.
 * @property isSaving Whether a pseudo update is in progress.
 * @property error The last load or save failure.
 */
data class PseudoEditState(
    val pseudo: String = "",
    val savedPseudo: String? = null,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val error: PseudoEditError? = null,
) {
  /** Whether the current pseudo is valid, changed and not blocked by a load or a save. */
  val canSave: Boolean
    get() =
        validatePseudo(pseudo) == null &&
            !isLoading &&
            error != PseudoEditError.LOAD_FAILED &&
            !isSaving &&
            pseudo.trimPseudoPadding() != savedPseudo
}

/**
 * Loads, edits and saves the signed-in user's public pseudo, for the screens that let them change
 * it.
 *
 * Every result is checked against the user it was requested for, so a load or a save that ends
 * after an account switch never touches the new user's pseudo. A failed load blocks saving until
 * [retryLoad] succeeds; a failed save only needs [save] again.
 *
 * @param pseudoRepository Reads and updates the signed-in user's public pseudo.
 * @param scope Runs the loads and saves; cancelled with its owner.
 * @param onChanged Called with the new state after every change.
 */
class ProfilePseudoEditor(
    private val pseudoRepository: PseudoRepository,
    private val scope: CoroutineScope,
    private val onChanged: (PseudoEditState) -> Unit,
) {
  private val mutableState = MutableStateFlow(PseudoEditState())
  private var currentUserId: String? = null

  /** The state as of now. */
  val state: PseudoEditState
    get() = mutableState.value

  /**
   * Starts editing the pseudo of [userId]: clears the previous user's pseudo, then loads this
   * one's. Run it in a coroutine that is cancelled on the next account change, which ignores the
   * load.
   */
  suspend fun switchUser(userId: String) {
    currentUserId = userId
    update {
      it.copy(pseudo = "", savedPseudo = null, isLoading = true, isSaving = false, error = null)
    }
    load(userId)
  }

  /** Updates the pseudo being edited without saving it yet; input past the maximum is dropped. */
  fun updatePseudo(pseudo: String) {
    update {
      it.copy(
          pseudo = pseudo.takeCodePoints(MAX_PSEUDO_LENGTH),
          error = it.error.takeIf { error -> error == PseudoEditError.LOAD_FAILED })
    }
  }

  /** Loads the saved pseudo again after a failure; saving stays blocked until it succeeds. */
  fun retryLoad() {
    val userId = currentUserId ?: return
    if (state.isLoading || state.error != PseudoEditError.LOAD_FAILED) return
    update { it.copy(isLoading = true, error = null) }
    scope.launch { load(userId) }
  }

  /** Saves the edited pseudo as the public profile name for the current user, if it can be. */
  fun save() {
    val userId = currentUserId ?: return
    val pseudo = state.pseudo.trimPseudoPadding()
    if (!state.canSave) return
    update { it.copy(isSaving = true, error = null) }
    scope.launch {
      try {
        pseudoRepository.setPseudo(userId, pseudo)
        ifCurrent(userId) {
          update { it.copy(pseudo = pseudo, savedPseudo = pseudo, error = null) }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        ifCurrent(userId) { update { it.copy(error = failure.toSaveError()) } }
      } finally {
        ifCurrent(userId) { update { it.copy(isSaving = false) } }
      }
    }
  }

  private suspend fun load(userId: String) {
    try {
      val pseudo = pseudoRepository.getPseudo(userId)
      ifCurrent(userId) {
        update {
          it.copy(pseudo = pseudo.orEmpty(), savedPseudo = pseudo, isLoading = false, error = null)
        }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      ifCurrent(userId) {
        update { it.copy(isLoading = false, error = PseudoEditError.LOAD_FAILED) }
      }
    } finally {
      ifCurrent(userId) { update { it.copy(isLoading = false) } }
    }
  }

  private inline fun ifCurrent(userId: String, block: () -> Unit) {
    if (currentUserId == userId) block()
  }

  private fun update(transform: (PseudoEditState) -> PseudoEditState) {
    onChanged(mutableState.updateAndGet(transform))
  }
}

private fun Exception.toSaveError() =
    if ((this as? AuthException)?.error == AuthError.PSEUDO_TAKEN) PseudoEditError.PSEUDO_TAKEN
    else PseudoEditError.SAVE_FAILED

private fun String.takeCodePoints(maxCodePoints: Int): String {
  val count = codePointCount(0, length)
  return if (count <= maxCodePoints) this else substring(0, offsetByCodePoints(0, maxCodePoints))
}
