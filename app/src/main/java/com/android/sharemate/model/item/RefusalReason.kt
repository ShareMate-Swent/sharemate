// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.item

/** The kind of item write the server refused. The creation of an item is not one of them. */
enum class RefusedWrite {
  /** A change of fields, sharing included. */
  EDIT,

  /** A change of status (eaten or discarded). */
  STATUS,
}

/** Why the server refused an item write, as far as the app could tell (policy 2.5). */
enum class RefusalReason {
  /** The item no longer exists. */
  DELETED,

  /** The item is now personal to someone else, so the caller cannot read it. */
  NO_LONGER_SHARED,

  /** A status write was refused because the item was already marked eaten. */
  ALREADY_EATEN,

  /** A status write was refused because the item was already marked discarded. */
  ALREADY_DISCARDED,

  /** The reason is unknown for a refused edit (the read failed or showed nothing). */
  EDIT_NOT_SYNCED,

  /** The reason is unknown for a refused status write. */
  STATUS_NOT_SYNCED,
}
