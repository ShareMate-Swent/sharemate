package com.android.sharemate.utils

import com.android.sharemate.model.item.FirebaseItemRepository
import com.android.sharemate.notifications.push.CurrentUserIdProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * An item repository on [firestore] whose author is the user signed in to the same Firebase app, so
 * a test with several clients writes as the client it uses.
 */
fun emulatorItemRepository(firestore: FirebaseFirestore): FirebaseItemRepository =
    FirebaseItemRepository(
        firestore,
        CurrentUserIdProvider { FirebaseAuth.getInstance(firestore.app).currentUser?.uid })
