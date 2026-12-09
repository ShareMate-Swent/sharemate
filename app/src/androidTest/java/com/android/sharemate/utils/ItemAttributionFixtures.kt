// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.utils

import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemFields
import com.android.sharemate.model.item.attributionFields
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue

/**
 * This item without its attribution, to compare it with an item built by hand: the server time of a
 * write is not known to the test that makes it.
 */
fun Item?.withoutAttribution(): Item? = this?.copy(lastEditedBy = null, lastEditedAt = null)

/**
 * The attribution of the account that is signed in to the emulator now, exactly as the app writes
 * it (the same field names, the server time). With nobody signed in, the author is empty, which the
 * rules refuse like any other author that is not the caller.
 *
 * Tests that write an item directly through the client SDK add it to their data, because the rules
 * refuse an item write without it.
 */
fun signedInAttribution(): Map<String, Any> =
    attributionFields(FirebaseEmulator.auth.currentUser?.uid.orEmpty())

/** Updates one [field] of this item with the attribution of the signed-in account. */
fun DocumentReference.updateAttributed(field: String, value: Any?): Task<Void> =
    updateAttributed(mapOf(field to value))

/** Updates the [fields] of this item with the attribution of the signed-in account. */
fun DocumentReference.updateAttributed(fields: Map<String, Any?>): Task<Void> =
    update(fields + signedInAttribution())

/**
 * Changes the status of this item to [status] as the app does: the status, the `statusChangedAt`
 * marker set to the server time, and the attribution of the signed-in account. The rules refuse a
 * status change without the marker.
 */
fun DocumentReference.updateStatusAttributed(status: String): Task<Void> =
    updateAttributed(
        mapOf(
            ItemFields.STATUS to status,
            ItemFields.STATUS_CHANGED_AT to FieldValue.serverTimestamp()))
