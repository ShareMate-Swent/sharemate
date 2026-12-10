// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.android.sharemate.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks the shared frame of the sub-pages of a tab: header, back button, title and content. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppSubPageTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val backTag = "back"
  private val titleTag = "title"

  private fun show(
      titleMaxLines: Int? = null,
      backContentDescription: String? = null,
      onBack: () -> Unit = {},
  ) {
    compose.setContent {
      MaterialTheme {
        val titleModifier = Modifier.testTag(titleTag)
        when {
          titleMaxLines != null ->
              AppSubPage(
                  "Notifications",
                  onBack,
                  backTag,
                  titleModifier = titleModifier,
                  titleMaxLines = titleMaxLines) {
                    Text("Content")
                  }
          backContentDescription != null ->
              AppSubPage(
                  "Notifications",
                  onBack,
                  backTag,
                  backContentDescription = backContentDescription,
                  titleModifier = titleModifier) {
                    Text("Content")
                  }
          else ->
              AppSubPage("Notifications", onBack, backTag, titleModifier = titleModifier) {
                Text("Content")
              }
        }
      }
    }
  }

  private fun titleLayout(): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    compose.onNodeWithTag(titleTag).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
      it(layouts)
    }
    return layouts.single()
  }

  @Test
  fun showsTheTitleAndTheContent() {
    show()

    compose.onNodeWithTag(titleTag).assertTextEquals("Notifications")
    compose.onNodeWithText("Content").assertIsDisplayed()
  }

  @Test
  fun backButtonCallsOnBackWithItsDefaultDescription() {
    var backs = 0
    show(onBack = { backs++ })

    compose
        .onNodeWithTag(backTag)
        .assertContentDescriptionEquals(compose.activity.getString(R.string.back))
        .performClick()

    assertEquals(1, backs)
  }

  @Test
  fun backButtonNamesWhereItLeads() {
    show(backContentDescription = "Back to Settings")

    compose.onNodeWithTag(backTag).assertContentDescriptionEquals("Back to Settings")
  }

  @Test
  fun titleUsesOneLineByDefault() {
    show()

    assertEquals(ComponentLayout.SINGLE_LINE, titleLayout().layoutInput.maxLines)
  }

  @Test
  fun titleCanWrapToTwoLines() {
    show(titleMaxLines = ComponentLayout.WRAPPED_LINES)

    assertEquals(ComponentLayout.WRAPPED_LINES, titleLayout().layoutInput.maxLines)
  }
}
