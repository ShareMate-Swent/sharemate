// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import java.util.Date
import kotlinx.coroutines.Deferred

/** Persisted as the exact enum name. Consumed/discarded items remain available in read flows. */
enum class ItemStatus {
  ACTIVE,
  EATEN,
  DISCARDED,
}

/** What an edit does to one field: leave it as stored, or replace it with a value. */
sealed interface FieldEdit<out T> {
  /** The field is not written, so a change another member made to it is kept. */
  data object Unchanged : FieldEdit<Nothing>

  /** The field is replaced by [value]; a null [value] clears an optional field. */
  data class Changed<out T>(val value: T) : FieldEdit<T>
}

/**
 * The fields of an item that the user changed in the edit form. A field left [FieldEdit.Unchanged]
 * is never written, so it cannot overwrite another member's change. Identity, lifecycle and image
 * metadata are deliberately excluded.
 *
 * @property name The new name, not yet trimmed.
 * @property quantity The new quantity, checked against [ItemQuantity.RANGE] only when changed.
 * @property category The new category; changing it to null clears it. Leaving it unchanged keeps an
 *   older free-text category as it is.
 * @property expirationDate The new expiration date; changing it to null clears it.
 * @property sharing The new sharing, written together with the removal of the legacy flag.
 */
data class ItemEdit(
    val name: FieldEdit<String> = FieldEdit.Unchanged,
    val quantity: FieldEdit<Int> = FieldEdit.Unchanged,
    val category: FieldEdit<ItemCategory?> = FieldEdit.Unchanged,
    val expirationDate: FieldEdit<Date?> = FieldEdit.Unchanged,
    val sharing: FieldEdit<ItemSharing> = FieldEdit.Unchanged,
) {
  /** Whether no field changed, so there is nothing to send. */
  val isEmpty: Boolean
    get() =
        name is FieldEdit.Unchanged &&
            quantity is FieldEdit.Unchanged &&
            category is FieldEdit.Unchanged &&
            expirationDate is FieldEdit.Unchanged &&
            sharing is FieldEdit.Unchanged
}

/**
 * Submission to Firestore is separate from server acknowledgement. [Queued] means the SDK accepted
 * the write, not that authorization succeeded or that local listeners have already delivered it.
 * Observe the normal item flows for local application; do not await [Queued.confirmation] to close
 * an offline saving state. Confirmation may stay pending until connectivity returns, then contains
 * success or the server error (including missing documents and permission denial).
 *
 * Cancelling a caller's await does not cancel the SDK write. The handle is process-local;
 * Firestore's disk queue survives restarts, but this handle does not. No separate local item store
 * is maintained.
 */
sealed interface ItemWrite {
  data class Queued(val confirmation: Deferred<Result<Unit>>) : ItemWrite

  data class Rejected(val cause: Exception) : ItemWrite
}

/**
 * Submission of a new item. [Queued] means the SDK accepted the document under [itemId], not that
 * the server approved it: observe the item flows to display it and [Queued.confirmation] to learn
 * of a refusal. The id and the payload are fixed at submission, so a replay of the write after a
 * restart can never create a second item. [Rejected] means nothing was submitted.
 */
sealed interface ItemAdd {
  /** The write was accepted by the SDK; [confirmation] completes once the server answers. */
  data class Queued(val itemId: String, val confirmation: Deferred<Result<Unit>>) : ItemAdd

  /** Nothing was submitted: the item was invalid or the SDK refused it at once. */
  data class Rejected(val cause: Exception) : ItemAdd
}
