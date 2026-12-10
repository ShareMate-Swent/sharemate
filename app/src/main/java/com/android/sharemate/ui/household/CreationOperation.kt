// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.household

import androidx.lifecycle.SavedStateHandle
import java.util.UUID

/**
 * The creation operation of the create-household screen, kept in its saved state. While it exists,
 * a retry reuses its id, so a creation that may have reached the server is never done twice, and
 * the name and the type stay locked. It is released only when nothing can have been sent.
 */
class CreationOperation(private val savedStateHandle: SavedStateHandle) {
  /** The operation of one attempt: its [id], and whether this attempt just created it. */
  class Started(val id: String, val isNew: Boolean)

  /** Whether an operation exists, so the name and the type are locked. */
  val isStarted: Boolean
    get() = savedStateHandle.contains(OPERATION)

  /**
   * Returns the operation of [ownerId]: the saved one, or a new one if none exists.
   *
   * @throws IllegalStateException if the saved operation belongs to another user.
   */
  fun startFor(ownerId: String): Started {
    val saved = savedStateHandle.get<String>(OPERATION)
    val id =
        saved
            ?: UUID.randomUUID().toString().also {
              savedStateHandle[OWNER] = ownerId
              savedStateHandle[OPERATION] = it
            }
    check(savedStateHandle.get<String>(OWNER) == ownerId)
    return Started(id, isNew = saved == null)
  }

  /** Forgets the operation, so the next attempt starts a new one and the fields are editable. */
  fun release() {
    savedStateHandle.remove<String>(OPERATION)
    savedStateHandle.remove<String>(OWNER)
  }

  private companion object {
    const val OPERATION = "creation_operation"
    const val OWNER = "creation_owner"
  }
}
