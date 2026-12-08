// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.notifications

import android.content.Context
import com.android.sharemate.model.auth.FirebaseAuthRepository
import com.android.sharemate.model.auth.FirestorePseudoRepository
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.item.FirebaseItemRepository
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FirebaseExpirationPreferencesRepository
import com.android.sharemate.notifications.expiration.ExpirationNotificationSource
import com.android.sharemate.notifications.expiration.ResourceExpirationNotificationFormatter
import com.android.sharemate.notifications.push.FirebaseCurrentUserIdProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Wires the production notification pipeline. The list of sources is the one place to extend: add a
 * [NotificationSource] for each feature that can notify (expirations, receipts, recipes, ...).
 */
object NotificationDispatcherFactory {
  fun create(context: Context): NotificationDispatcher {
    val firestore = FirebaseFirestore.getInstance()
    val recipientProvider =
        SessionRecipientProvider(
            FirebaseAuthRepository(
                FirebaseAuth.getInstance(), FirestorePseudoRepository(firestore)),
            HouseholdRepositoryFirestore(firestore))
    val sources =
        listOf<NotificationSource>(
            ExpirationNotificationSource(
                itemRepository =
                    FirebaseItemRepository(
                        firestore, FirebaseCurrentUserIdProvider(FirebaseAuth.getInstance())),
                recipientProvider = recipientProvider,
                preferencesProvider =
                    ExpirationPreferencesProvider(
                        FirebaseExpirationPreferencesRepository(firestore)),
                notificationPreferences = LocalNotificationPreferencesRepository(context),
                formatter = ResourceExpirationNotificationFormatter(context.resources)),
        )
    return NotificationDispatcher(sources, AndroidNotificationPublisher.from(context))
  }
}
