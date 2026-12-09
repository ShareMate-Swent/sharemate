// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.android.sharemate.ui.theme.Dimens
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
  @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
  fun aLongMessageWithAnActionKeepsTheBannerPaddingAtTwiceTheFontSize() {
    composeTestRule.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
        MaterialTheme {
          AppBanner(
              message = "Receipt updates from your household are unavailable right now.",
              tone = AppBannerTone.ERROR,
              testTag = "message",
              action = AppBannerAction("Retry", {}, "retry"))
        }
      }
    }

    val banner =
        composeTestRule
            .onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .getBoundsInRoot()
    val message = composeTestRule.onNodeWithTag("message").getBoundsInRoot()
    assertTrue(
        "message wraps, ${(message.bottom - message.top)}",
        (message.bottom - message.top) > Dimens.minTouchTarget)
    assertTrue("cramped at the top", message.top - banner.top >= Dimens.spacingM)
    assertTrue("cramped at the bottom", banner.bottom - message.bottom >= Dimens.spacingM)
  }

  @Test
  fun aShortMessageWithAnActionKeepsTheBannerCompact() {
    composeTestRule.setContent {
      MaterialTheme {
        AppBanner(
            message = "Offline",
            tone = AppBannerTone.ERROR,
            testTag = "message",
            action = AppBannerAction("Retry", {}, "retry"))
      }
    }

    val banner =
        composeTestRule
            .onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .getBoundsInRoot()
    val message = composeTestRule.onNodeWithTag("message").getBoundsInRoot()
    val padded = (message.bottom - message.top) + Dimens.spacingM * 2
    val expected = if (padded > Dimens.minTouchTarget) padded else Dimens.minTouchTarget
    // The padded message or the button's touch target sets the height, with nothing on top.
    assertEquals(expected.value, (banner.bottom - banner.top).value, 1f)
  }

  @Test
  fun exposesPoliteLiveRegionSemantics() {
    show(AppBannerTone.ERROR)

    composeTestRule
        .onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        .assertIsDisplayed()
  }
}
