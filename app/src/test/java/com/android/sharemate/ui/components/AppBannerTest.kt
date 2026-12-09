// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks the banner used by the forms and pages that report a state to the user. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppBannerTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private fun show(tone: AppBannerTone) {
    composeTestRule.setContent {
      MaterialTheme { AppBanner(message = "Something happened", tone = tone, testTag = "message") }
    }
  }

  @Test
  fun everyToneShowsItsMessageWithTheTag() {
    composeTestRule.setContent {
      MaterialTheme {
        Column {
          AppBannerTone.values().forEach { tone ->
            AppBanner(message = "Message of ${tone.name}", tone = tone, testTag = tone.name)
          }
        }
      }
    }

    AppBannerTone.values().forEach { tone ->
      composeTestRule
          .onNodeWithTag(tone.name)
          .assertIsDisplayed()
          .assertTextEquals("Message of ${tone.name}")
    }
  }

  @Test
  fun actionSitsInsideTheBannerAndCallsItsHandler() {
    var clicks = 0
    composeTestRule.setContent {
      MaterialTheme {
        AppBanner(
            message = "Updates are unavailable",
            tone = AppBannerTone.ERROR,
            testTag = "message",
            action = AppBannerAction("Retry", { clicks++ }, "retry"))
      }
    }

    val banner =
        composeTestRule
            .onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .getBoundsInRoot()
    val retry = composeTestRule.onNodeWithTag("retry").assertTextEquals("Retry")
    val button = retry.getBoundsInRoot()
    val message = composeTestRule.onNodeWithTag("message").getBoundsInRoot()
    assertTrue("Retry is outside the banner", button.left >= banner.left)
    assertTrue("Retry is outside the banner", button.right <= banner.right)
    assertTrue("Retry is outside the banner", button.bottom <= banner.bottom)
    assertTrue("Retry is not after the message", button.left >= message.right)
    retry.performClick()
    assertEquals(1, clicks)
  }

  @Test
  fun exposesPoliteLiveRegionSemantics() {
    show(AppBannerTone.ERROR)

    composeTestRule
        .onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        .assertIsDisplayed()
  }
}
