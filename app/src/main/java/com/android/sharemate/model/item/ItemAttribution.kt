// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import com.google.firebase.firestore.FieldValue

/**
 * The two fields every user write of an item carries (policy 2.2): the author, as the rules check
 * against `request.auth.uid`, and the server time, as they check against `request.time`.
 */
internal fun attributionFields(userId: String): Map<String, Any> =
    mapOf(
        ItemFields.LAST_EDITED_BY to userId,
        ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp())

/**
 * The document written when [item] is created by [userId]: the same fields the model serialized
 * before, plus the attribution. Optional fields are written as null, as before.
 */
internal fun newItemData(item: Item, userId: String): Map<String, Any?> =
    mapOf(
        ItemFields.ID to item.id,
        ItemFields.NAME to item.name,
        ItemFields.OWNER_ID to item.ownerId,
        ItemFields.HOUSEHOLD_ID to item.householdId,
        ItemFields.EXPIRATION_DATE to item.expirationDate,
        ItemFields.CATEGORY to item.category?.name,
        ItemFields.IMAGE to item.image,
        ItemFields.QUANTITY to item.quantity,
        ItemFields.STATUS to item.status.name,
        ItemFields.SHARING to item.sharing.name) + attributionFields(userId)
