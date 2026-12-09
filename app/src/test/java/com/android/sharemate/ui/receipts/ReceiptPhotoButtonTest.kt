// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.android.sharemate.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The receipt photo button only appears for a usable photo URI and hands that URI back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ReceiptPhotoButtonTest {
  @get:Rule val compose = createComposeRule()

  private var expanded: String? = null

  private fun show(uri: String?) {
    compose.setContent { ReceiptPhotoButton(uri) { expanded = it } }
  }

  @Test
  fun missingPhotoShowsNoButton() {
    show(null)

    compose.onNodeWithTag(ReceiptHistoryTestTags.VIEW_PHOTO).assertDoesNotExist()
  }

  @Test
  fun blankPhotoShowsNoButton() {
    show(" ")

    compose.onNodeWithTag(ReceiptHistoryTestTags.VIEW_PHOTO).assertDoesNotExist()
  }

  @Test
  fun photoButtonIsNamedByItsVisibleLabelAndOpensThePhoto() {
    show("file:///receipt.jpg")
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    assertNull(expanded)
    // Label in name: the accessible name is the visible text, with no other description.
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.VIEW_PHOTO)
        .assertIsDisplayed()
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        .assertTextEquals(
            context.getString(R.string.receipt_view_receipt),
            context.getString(R.string.receipt_photo_expand_hint))
        .performClick()

    assertEquals("file:///receipt.jpg", expanded)
  }
}
