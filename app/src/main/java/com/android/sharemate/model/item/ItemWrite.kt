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

/**
 * The complete editable form. Null category/expiration clears that field. Callers must supply all
 * four ordinary values. Null [ItemEdit.sharing] preserves the latest persisted sharing value; a
 * non-null value changes it atomically with the ordinary fields. Identity, lifecycle and image
 * metadata are deliberately excluded.
 *
 * @property updatesCategory False keeps the stored category as it is, so an older free-text
 *   category survives an edit that does not change it.
 */
data class ItemEdit(
    val name: String,
    val quantity: Int,
    val category: ItemCategory?,
    val expirationDate: Date?,
    val sharing: ItemSharing? = null,
    val updatesCategory: Boolean = true,
)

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
