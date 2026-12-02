// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.android.sharemate.notifications.notificationTapIntent
import com.android.sharemate.ui.navigation.AppDeepLinks
import com.android.sharemate.ui.navigation.TopLevelDestination
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class MainActivityNotificationLinkTest {
  @get:Rule val firebase = FirebaseAuthTestRule()

  private val chatUri = AppDeepLinks.uri(TopLevelDestination.CHAT, "student-home")

  @After
  fun finishActivityTeardown() {
    // Run pending activity teardown callbacks before Robolectric resets the main looper.
    shadowOf(Looper.getMainLooper()).idle()
  }

  @Test
  fun coldStartKeepsTheNotificationLinkPendingUntilTheHouseholdIsReady() {
    val state = Bundle()
    Robolectric.buildActivity(ImmediateStoreMainActivity::class.java, tapIntent()).use { activity ->
      activity.create()

      assertNull(activity.get().intent.action)
      assertNull(activity.get().intent.data)
      activity.saveInstanceState(state)
    }

    Robolectric.buildActivity(ImmediateStoreMainActivity::class.java).use { activity ->
      activity.create(state)

      val savedAgain = Bundle()
      activity.saveInstanceState(savedAgain)
      assertEquals(chatUri, savedAgain.getString("pending_deep_link_uri"))
    }
  }

  @Test
  fun runningActivityQueuesTheNotificationLinkWithoutReplacingItsLaunchIntent() {
    Robolectric.buildActivity(ImmediateStoreMainActivity::class.java).use { activity ->
      activity.create()
      val regularIntent = Intent(Intent.ACTION_MAIN)
      activity.get().onNewIntent(regularIntent)
      assertSame(regularIntent, activity.get().intent)

      activity.get().onNewIntent(tapIntent())

      assertSame(regularIntent, activity.get().intent)
      val state = Bundle()
      activity.saveInstanceState(state)
      assertEquals(chatUri, state.getString("pending_deep_link_uri"))
    }
  }

  private fun tapIntent() =
      notificationTapIntent(
          ApplicationProvider.getApplicationContext(),
          ImmediateStoreMainActivity::class.java,
          chatUri)
}
