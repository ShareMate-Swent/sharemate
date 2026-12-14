// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ShareTextTest {
  private fun sent(chooser: Intent): Intent? =
      @Suppress("DEPRECATION") chooser.getParcelableExtra(Intent.EXTRA_INTENT)

  @Test
  fun intentSharesTextAndSubjectAsPlainText() {
    val chooser = plainTextShareIntent("Soup\n\nIngredients", subject = "Soup")

    assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    val send = sent(chooser)
    assertEquals(Intent.ACTION_SEND, send?.action)
    assertEquals("text/plain", send?.type)
    assertEquals("Soup\n\nIngredients", send?.getStringExtra(Intent.EXTRA_TEXT))
    assertEquals("Soup", send?.getStringExtra(Intent.EXTRA_SUBJECT))
  }

  @Test
  fun intentWithoutSubjectHasNoSubject() {
    val send = sent(plainTextShareIntent("ABC123"))

    assertEquals("ABC123", send?.getStringExtra(Intent.EXTRA_TEXT))
    assertNull(send?.getStringExtra(Intent.EXTRA_SUBJECT))
  }

  @Test
  fun shareTextOpensTheShareSheet() {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    assertTrue(shareText(activity, "ABC123"))

    val started = shadowOf(activity).nextStartedActivity
    assertEquals(Intent.ACTION_CHOOSER, started.action)
    assertEquals("ABC123", sent(started)?.getStringExtra(Intent.EXTRA_TEXT))
  }

  @Test
  fun shareTextReportsWhenNoShareSheetCanOpen() {
    val context = mock(Context::class.java)
    doThrow(ActivityNotFoundException()).`when`(context).startActivity(any())

    assertFalse(shareText(context, "ABC123"))
  }
}
