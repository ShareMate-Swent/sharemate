// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.notifications

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
class LocalNotificationPreferencesRepositoryTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()

  @Test
  fun everyTypeIsEnabledForAnAccountWithoutSavedChoices() {
    assertTrue(LocalNotificationPreferencesRepository(context).disabledTypes("alice").isEmpty())
  }

  @Test
  fun anInvalidSavedChoiceDefaultsToEnabled() {
    val preferences =
        context.getSharedPreferences("notification_type_preferences", Context.MODE_PRIVATE)
    preferences.edit().putString("alice:${AppNotificationType.CHAT_MESSAGE.name}", "false").apply()

    assertTrue(LocalNotificationPreferencesRepository(context).disabledTypes("alice").isEmpty())
  }

  @Test
  fun logsWhenTheChoiceCannotBeSavedToDisk() = runTest {
    val appContext = mock(Context::class.java)
    val preferences = mock(SharedPreferences::class.java)
    val editor = mock(SharedPreferences.Editor::class.java)
    `when`(appContext.applicationContext).thenReturn(appContext)
    `when`(appContext.getSharedPreferences("notification_type_preferences", Context.MODE_PRIVATE))
        .thenReturn(preferences)
    `when`(preferences.edit()).thenReturn(editor)
    `when`(editor.commit()).thenReturn(false)

    LocalNotificationPreferencesRepository(appContext)
        .setEnabled("alice", setOf(AppNotificationType.CHAT_MESSAGE), false)

    assertEquals(
        "Unable to save notification preferences",
        ShadowLog.getLogsForTag("NotificationPreferences").single().msg)
  }

  @Test
  fun choicesPersistAcrossRepositoryInstancesAndAreIsolatedByAccountAndType() = runTest {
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
