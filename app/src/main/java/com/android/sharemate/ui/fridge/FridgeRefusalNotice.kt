// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.annotation.StringRes
import com.android.sharemate.R
import com.android.sharemate.model.item.RefusalReason

/** Separates the item names of one notice. */
internal const val ITEM_NAME_SEPARATOR = ", "

/**
 * What the server refused for the items of one [reason], in one notice. A refusal of an item that
 * is already named is not repeated, and refusals for other reasons have their own notices, so
 * refusals that arrive together never replace each other.
 *
 * @property reason Why the writes were refused.
 * @property itemNames The names of the items refused for that reason, without repeats.
 */
class FridgeRefusalNotice(val reason: RefusalReason, val itemNames: List<String>) {
  /** The names joined for the message. */
  val names: String
    get() = itemNames.joinToString(ITEM_NAME_SEPARATOR)
}

/**
 * Returns these notices with [name] added under [reason]. The notice of that reason is replaced by
 * a new one, so its display delay restarts; the others are kept.
 */
internal fun List<FridgeRefusalNotice>.withRefusal(
    reason: RefusalReason,
    name: String
): List<FridgeRefusalNotice> {
  val names = (firstOrNull { it.reason == reason }?.itemNames.orEmpty() + name).distinct()
  return filterNot { it.reason == reason } + FridgeRefusalNotice(reason, names)
}

/** The message of [RefusalReason]; its one argument is the item names. */
@get:StringRes
internal val RefusalReason.messageRes: Int
  get() =
      when (this) {
        RefusalReason.DELETED -> R.string.fridge_refused_deleted
        RefusalReason.NO_LONGER_SHARED -> R.string.fridge_refused_no_longer_shared
        RefusalReason.ALREADY_EATEN -> R.string.fridge_refused_already_eaten
        RefusalReason.ALREADY_DISCARDED -> R.string.fridge_refused_already_discarded
        RefusalReason.EDIT_NOT_SYNCED -> R.string.fridge_edit_sync_failed
        RefusalReason.STATUS_NOT_SYNCED -> R.string.fridge_status_sync_failed
      }
