// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalNotificationPreferencesRepositoryTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()

  @Test
  fun everyTypeIsEnabledForAnAccountWithoutSavedChoices() {
    assertTrue(LocalNotificationPreferencesRepository(context).disabledTypes("alice").isEmpty())
  }

  @Test
  fun choicesPersistAcrossRepositoryInstancesAndAreIsolatedByAccountAndType() {
    val groceries = setOf(AppNotificationType.ITEM_ADDED, AppNotificationType.RECEIPT_ADDED)
    LocalNotificationPreferencesRepository(context).setEnabled("alice", groceries, false)
    val reopened = LocalNotificationPreferencesRepository(context)

    assertEquals(groceries, reopened.disabledTypes("alice"))
    assertTrue(reopened.disabledTypes("bob").isEmpty())

    reopened.setEnabled("alice", setOf(AppNotificationType.RECEIPT_ADDED), true)
    assertEquals(
        setOf(AppNotificationType.ITEM_ADDED),
        LocalNotificationPreferencesRepository(context).disabledTypes("alice"))
  }
}
