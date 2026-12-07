// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.utils

import com.android.sharemate.model.item.Item

/**
 * This item without its attribution, to compare it with an item built by hand: the server time of a
 * write is not known to the test that makes it.
 */
fun Item?.withoutAttribution(): Item? = this?.copy(lastEditedBy = null, lastEditedAt = null)
