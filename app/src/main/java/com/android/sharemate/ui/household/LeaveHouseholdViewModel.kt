// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.household

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.household.LeaveHouseholdAction
import com.android.sharemate.model.household.PrivateHouseholdLeaveException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Errors that can occur while leaving or deleting a household. */
enum class LeaveHouseholdError {
  NO_SESSION,
  PRIVATE_HOUSEHOLD,
  LEAVE_FAILED,
  /** Deleting a private household failed; the server did not confirm it. */
  DELETE_FAILED
}

/**
 * State of the leave-household confirmation.
 *
 * @property isConfirming Whether the confirmation dialog is shown.
 * @property isLeaving Whether the request is in progress.
 * @property left Whether the user has left; the caller should then refresh membership.
 * @property error The last failure, shown in the dialog until the user retries or cancels.
 */
data class LeaveHouseholdUiState(
    val isConfirming: Boolean = false,
    val isLeaving: Boolean = false,
    val left: Boolean = false,
    val error: LeaveHouseholdError? = null,
)

/**
 * Lets the currently authenticated user leave their household after confirming. Leaving is bounded
 * by [leaveHousehold], so it always ends: success, or a failure the user can retry or cancel.
 *
 * @property onHouseholdLeft Called with the user id once leaving is confirmed, for example to purge
 *   the cached photos of the household. Known limit (policy §6): if the server commits after the
 *   bound, the failure is shown, this never runs, and the photos stay until the next sign-out.
 *   Another limit: the leave is a transaction, which does not update the local cache, so if the
 *   connection is lost right after it succeeded, the lookup that follows can still return the
 *   household from the cache (#691).
 */
class LeaveHouseholdViewModel(
    private val leaveHousehold: LeaveHouseholdAction,
    private val authRepository: AuthRepository,
    private val onHouseholdLeft: suspend (String) -> Unit = {},
) : ViewModel() {
  private val mutableState = MutableStateFlow(LeaveHouseholdUiState())
  val state = mutableState.asStateFlow()

  /** Opens the confirmation dialog. */
  fun requestLeave() {
    val current = state.value
    if (current.isLeaving || current.left) return
    mutableState.update { it.copy(isConfirming = true, error = null) }
  }

  /** Closes the confirmation dialog, unless the request is already in progress. */
  fun cancel() {
    if (state.value.isLeaving) return
    mutableState.update { it.copy(isConfirming = false, error = null) }
  }

  /** Leaves the household; also used to retry after a failure. */
  fun confirmLeave() {
    val current = state.value
    if (!current.isConfirming || current.isLeaving || current.left) return
    if (current.error == LeaveHouseholdError.PRIVATE_HOUSEHOLD) return
    mutableState.update { it.copy(isLeaving = true, error = null) }
    viewModelScope.launch {
      try {
        val session = authRepository.session.first()
        if (session == null) {
          mutableState.update { it.copy(error = LeaveHouseholdError.NO_SESSION) }
        } else {
          leaveHousehold(session.uid)
          onHouseholdLeft(session.uid)
          mutableState.update { it.copy(isConfirming = false, left = true) }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: PrivateHouseholdLeaveException) {
        mutableState.update { it.copy(error = LeaveHouseholdError.PRIVATE_HOUSEHOLD) }
      } catch (_: Exception) {
        mutableState.update { it.copy(error = LeaveHouseholdError.LEAVE_FAILED) }
      } finally {
        mutableState.update { it.copy(isLeaving = false) }
      }
    }
  }
}
