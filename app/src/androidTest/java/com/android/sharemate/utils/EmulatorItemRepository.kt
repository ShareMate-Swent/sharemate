// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.utils

import com.android.sharemate.model.item.FirebaseItemRepository
import com.android.sharemate.notifications.push.CurrentUserIdProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/** Author sent when the client is signed out, so the rules, not the app, refuse the write. */
private const val SIGNED_OUT_AUTHOR = "signed-out-author"

/**
 * An item repository on [firestore] whose author is the user signed in to the same Firebase app, so
 * a test with several clients writes as the client it uses. A signed-out client still sends a
 * write, with a made-up author, to check that the rules refuse it.
 */
fun emulatorItemRepository(firestore: FirebaseFirestore): FirebaseItemRepository =
    FirebaseItemRepository(
        firestore,
        CurrentUserIdProvider {
          FirebaseAuth.getInstance(firestore.app).currentUser?.uid ?: SIGNED_OUT_AUTHOR
        })
