// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.item

/**
 * What one read of an item from the server found. It carries no Firebase type, so a ViewModel can
 * use it.
 */
sealed interface ItemServerRead {
  /**
   * The item exists and the caller may read it. [status] is null when the stored one is unknown.
   */
  data class Found(val status: ItemStatus?) : ItemServerRead

  /** The server has no such item: it was deleted. */
  data object Missing : ItemServerRead

  /** The item exists but the rules refuse the read: it is no longer shared with the caller. */
  data object AccessDenied : ItemServerRead

  /** The read did not answer (offline, server error, bad id). [cause] is kept for the log. */
  data class Failed(val cause: Throwable) : ItemServerRead
}
