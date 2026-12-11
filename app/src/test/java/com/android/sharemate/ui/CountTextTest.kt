// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.android.sharemate.R
import com.android.sharemate.model.text.TextLimits
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CountTextTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val resources
    get() = composeTestRule.activity.resources

  @Test
  fun usesTheSingularOnlyForOne() {
    assertEquals("1 character", resources.countText(1, R.plurals.text_length_characters))
    assertEquals("1 item", resources.countText(1, R.plurals.inventory_item_limit))
  }

  @Test
  fun usesThePluralForZeroAndForTwoOrMore() {
    assertEquals("0 characters", resources.countText(0, R.plurals.text_length_characters))
    assertEquals("2 characters", resources.countText(2, R.plurals.text_length_characters))
    assertEquals("0 items", resources.countText(0, R.plurals.inventory_item_limit))
    assertEquals("2 items", resources.countText(2, R.plurals.inventory_item_limit))
  }

  @Test
  fun composableHelpersNameTheLimitsInTheAppResources() {
    composeTestRule.setContent {
      Text(characterCountText(TextLimits.ITEM_NAME))
      Text(itemCountText(1))
    }

    composeTestRule.onNodeWithText("${TextLimits.ITEM_NAME} characters").assertExists()
    composeTestRule.onNodeWithText("1 item").assertExists()
  }
}
