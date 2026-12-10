// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.household

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.HouseholdEntryGuard
import com.android.sharemate.model.household.HouseholdOfflineException
import com.android.sharemate.model.household.HouseholdRepository
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.text.limitedTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Errors that can occur while creating a household. */
enum class CreateHouseholdError {
  NO_SESSION,
  CREATION_FAILED,

  /** The device was offline, so nothing was sent. */
  OFFLINE
}

/** State shown by the create-household screen. */
data class CreateHouseholdUiState(
    val name: String = "",
    val isLoading: Boolean = false,
    val inviteCode: String? = null,
    val error: CreateHouseholdError? = null,
    val type: FridgeType = FridgeType.SHARED,
    val hasCreationOperation: Boolean = false,
)

/**
 * Creates a household for the current user. Android saved-state restoration of this navigation
 * entry reuses its operation ID; popping the entry starts a deliberate new operation. This is
 * saved-state recovery, not a durable journal surviving task dismissal.
 */
class CreateHouseholdViewModel(
    private val householdRepository: HouseholdRepository,
    private val authRepository: AuthRepository,
    private val entryGuard: HouseholdEntryGuard,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
  private val creationOperation = CreationOperation(savedStateHandle)
  private val mutableState =
      MutableStateFlow(
          CreateHouseholdUiState(
              name = savedStateHandle[NAME] ?: "",
              type = FridgeType.valueOf(savedStateHandle[TYPE] ?: FridgeType.SHARED.name),
              inviteCode = savedStateHandle[INVITE],
              hasCreationOperation = creationOperation.isStarted))
  val state = mutableState.asStateFlow()

  /**
   * Updates the name before submission, cut to [TextLimits.HOUSEHOLD_NAME] characters so a pasted
   * text cannot exceed it; retries stay bound to the original request.
   */
  fun updateName(name: String) {
    if (!state.value.isLoading && !state.value.hasCreationOperation) {
      val limited = name.limitedTo(TextLimits.HOUSEHOLD_NAME)
      savedStateHandle[NAME] = limited
      mutableState.update { it.copy(name = limited, error = null) }
    }
  }

  /** Selects the fridge type before creation starts. */
  fun updateType(type: FridgeType) {
    if (!state.value.isLoading && !state.value.hasCreationOperation) {
      savedStateHandle[TYPE] = type.name
      mutableState.update { it.copy(type = type, error = null) }
    }
  }

  /** Creates a household when the entered name and current session are valid. */
  fun createHousehold() {
    val current = state.value
    if (current.isLoading || current.name.isBlank() || current.inviteCode != null) return
    val name = current.name.trim()
    savedStateHandle[NAME] = name
    mutableState.update { it.copy(name = name, isLoading = true, error = null) }
    viewModelScope.launch {
      try {
        val session = authRepository.session.first()
        if (session == null) {
          mutableState.update { it.copy(error = CreateHouseholdError.NO_SESSION) }
        } else {
          createFor(session.uid, name, current.type)
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: HouseholdOfflineException) {
        mutableState.update { it.copy(error = CreateHouseholdError.OFFLINE) }
      } catch (_: Exception) {
        mutableState.update { it.copy(error = CreateHouseholdError.CREATION_FAILED) }
      } finally {
        mutableState.update { it.copy(isLoading = false) }
      }
    }
  }

  /**
   * Creates the household under the saved operation. The operation and the identity are kept after
   * any failure, because the request may have reached the server; they are released only when the
   * guard reports the device offline for an operation that this attempt just started, which proves
   * that nothing was sent.
   */
  private suspend fun createFor(userId: String, name: String, type: FridgeType) {
    val operation = creationOperation.startFor(userId)
    mutableState.update { it.copy(hasCreationOperation = true) }
    try {
      val household =
          entryGuard.run { householdRepository.createHousehold(name, userId, type, operation.id) }
      savedStateHandle[INVITE] = household.inviteCode
      mutableState.update { it.copy(inviteCode = household.inviteCode, type = household.type) }
    } catch (offline: HouseholdOfflineException) {
      if (operation.isNew) releaseOperation()
      throw offline
    }
  }

  private fun releaseOperation() {
    creationOperation.release()
    mutableState.update { it.copy(hasCreationOperation = false) }
  }

  private companion object {
    const val NAME = "creation_name"
    const val TYPE = "creation_type"
    const val INVITE = "creation_invite"
  }
}
