// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.annotation.StringRes
import com.android.sharemate.R
import com.android.sharemate.model.item.RefusalReason

/** Separates the item names of one notice. */
internal const val ITEM_NAME_SEPARATOR = ", "

/**
 * An item named in a refusal notice. The [id] tells two items of the same [name] apart.
 *
 * @property id The id of the item whose write was refused.
 * @property name The name shown to the user.
 */
class RefusedItem(val id: String, val name: String)

/**
 * What the server refused for the items of one [reason], in one notice. An item is named once per
 * notice, however many of its writes were refused, and two items with the same name are both named.
 * Refusals for other reasons have their own notices, so refusals that arrive together never replace
 * each other.
 *
 * @property reason Why the writes were refused.
 * @property items The items refused for that reason, one entry per item id.
 */
class FridgeRefusalNotice(val reason: RefusalReason, val items: List<RefusedItem>) {
  /** The names of [items], in the order of the refusals. */
  val itemNames: List<String>
    get() = items.map { it.name }

  /** The names joined for the message. */
  val names: String
    get() = itemNames.joinToString(ITEM_NAME_SEPARATOR)
}

/**
 * Returns these notices with the item [itemId], shown as [name], added under [reason]. The notice
 * of that reason is replaced by a new one, so its display delay restarts; the others are kept.
 */
internal fun List<FridgeRefusalNotice>.withRefusal(
    reason: RefusalReason,
    itemId: String,
    name: String
): List<FridgeRefusalNotice> {
  val items =
      (firstOrNull { it.reason == reason }?.items.orEmpty() + RefusedItem(itemId, name))
          .distinctBy { it.id }
  return filterNot { it.reason == reason } + FridgeRefusalNotice(reason, items)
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
