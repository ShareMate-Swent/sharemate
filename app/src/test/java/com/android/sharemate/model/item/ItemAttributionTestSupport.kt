// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import com.android.sharemate.notifications.push.CurrentUserIdProvider
import com.google.firebase.firestore.FieldValue

/** The user every unit test of the item writers is signed in as. */
const val TEST_USER_ID = "editor"

/** A provider that always reports [TEST_USER_ID]. */
val TEST_USER = CurrentUserIdProvider { TEST_USER_ID }

/** [fields] plus the attribution the writers add, for [TEST_USER_ID]. */
fun withAttribution(fields: Map<String, Any?>): Map<String, Any?> =
    fields +
        mapOf(
            ItemFields.LAST_EDITED_BY to TEST_USER_ID,
            ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp())

/** The document a creation writes for an item with these values, attribution included. */
fun storedItem(
    id: String,
    name: String,
    ownerId: String,
    householdId: String,
    quantity: Int,
    sharing: ItemSharing,
    status: ItemStatus = ItemStatus.ACTIVE
): Map<String, Any?> =
    withAttribution(
        mapOf(
            ItemFields.ID to id,
            ItemFields.NAME to name,
            ItemFields.OWNER_ID to ownerId,
            ItemFields.HOUSEHOLD_ID to householdId,
            ItemFields.EXPIRATION_DATE to null,
            ItemFields.CATEGORY to null,
            ItemFields.IMAGE to null,
            ItemFields.QUANTITY to quantity,
            ItemFields.STATUS to status.name,
            ItemFields.SHARING to sharing.name))
