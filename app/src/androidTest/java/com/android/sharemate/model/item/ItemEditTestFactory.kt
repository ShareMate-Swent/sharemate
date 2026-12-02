// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import java.util.Date

/**
 * An [ItemEdit] that changes the name, quantity, category and expiration date, and the sharing when
 * [sharing] is given. Tests use it to write every ordinary field, as the edit form did before it
 * wrote only the changed fields.
 */
fun fullItemEdit(
    name: String,
    quantity: Int,
    category: ItemCategory?,
    expirationDate: Date?,
    sharing: ItemSharing? = null,
) =
    ItemEdit(
        name = FieldEdit.Changed(name),
        quantity = FieldEdit.Changed(quantity),
        category = FieldEdit.Changed(category),
        expirationDate = FieldEdit.Changed(expirationDate),
        sharing = sharing?.let { FieldEdit.Changed(it) } ?: FieldEdit.Unchanged)
