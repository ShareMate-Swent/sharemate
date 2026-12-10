// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.model.item.Item
import com.android.sharemate.model.user.ownerDisplayName
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Who the "Edited by" line names. Never holds a raw user id. */
internal sealed interface EditedByAuthor {
  /** A member whose sanitized name is known. */
  data class Named(val name: String) : EditedByAuthor

  /** The signed-in user. */
  data object CurrentUser : EditedByAuthor

  /** A member whose name is not available: a former member, or a name not loaded or not found. */
  data object Unknown : EditedByAuthor
}

/**
 * What the edit dialog shows about the last write of an item. The attribution is per item, not per
 * field: it says who touched the item last, not which field.
 *
 * @property time The formatted date and time of that write, or null when the item has no time.
 */
internal data class ItemEditedBy(val author: EditedByAuthor, val time: String?)

/**
 * Builds the [ItemEditedBy] of an item from its `lastEditedBy` and `lastEditedAt` (policy 2.2).
 *
 * The attribution is per item, not per field. The time is absolute, in [zone] and [locale]; while
 * the write is pending it is the estimate the item carries. Nothing is shown for an item saved
 * before the fields existed, or without an author. The author is shown without a time when only the
 * time is missing. A user id is never returned: an unknown name gives [EditedByAuthor.Unknown], and
 * so does a name that is the user id itself (a member can publish it as their pseudo).
 *
 * @param zone Time zone of the displayed time.
 * @param locale Locale of the displayed date and time.
 */
internal class ItemEditedByFormatter(zone: ZoneId, locale: Locale) {
  private val timeFormat =
      DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
          .withLocale(locale)
          .withZone(zone)

  /**
   * Returns the attribution of [item], or null when none is shown.
   *
   * @param names Sanitized member names by user id; a missing or invalid entry gives
   *   [EditedByAuthor.Unknown].
   * @param currentUserId The signed-in user, or null when unknown.
   */
  fun describe(item: Item, names: Map<String, String>, currentUserId: String?): ItemEditedBy? {
    val editorId = item.lastEditedBy?.takeIf { it.isNotBlank() } ?: return null
    val author = authorOf(editorId, names, currentUserId)
    return ItemEditedBy(author, item.lastEditedAt?.let { timeFormat.format(it.toInstant()) })
  }

  /** Returns the attribution of the item being edited in [state], or null when none is shown. */
  fun describe(state: FridgeUiState): ItemEditedBy? {
    val item = state.items.firstOrNull { it.id == state.editingItemId } ?: return null
    return describe(item, state.ownerNames, state.currentUserId)
  }

  private fun authorOf(
      editorId: String,
      names: Map<String, String>,
      currentUserId: String?
  ): EditedByAuthor {
    val name = ownerDisplayName(names[editorId])?.takeUnless { it == editorId }
    return when {
      editorId == currentUserId -> EditedByAuthor.CurrentUser
      name != null -> EditedByAuthor.Named(name)
      else -> EditedByAuthor.Unknown
    }
  }
}
