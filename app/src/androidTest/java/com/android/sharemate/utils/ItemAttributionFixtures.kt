package com.android.sharemate.utils

import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemFields
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue

/**
 * These fixtures let a rules test write an item as the app does: with the author and the server
 * time that the rules require on every user write (policy 2.2).
 */
fun Map<String, Any?>.attributed(userId: String? = FirebaseEmulator.auth.uid): Map<String, Any?> =
    this +
        mapOf(
            ItemFields.LAST_EDITED_BY to userId,
            ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp())

/** Updates one field of an item, with the attribution of the signed-in user. */
fun DocumentReference.updateAttributed(field: String, value: Any?): Task<Void> =
    update(mapOf(field to value).attributed())

/** Updates several fields of an item, with the attribution of the signed-in user. */
fun DocumentReference.updateAttributed(fields: Map<String, Any?>): Task<Void> =
    update(fields.attributed())

/**
 * This item without its attribution, to compare it with an item built by hand: the server time of a
 * write is not known to the test that makes it.
 */
fun Item?.withoutAttribution(): Item? = this?.copy(lastEditedBy = null, lastEditedAt = null)
