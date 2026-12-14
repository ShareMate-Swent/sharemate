// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

/** MIME type of everything the app shares as text. */
internal const val PLAIN_TEXT_MIME_TYPE = "text/plain"

/**
 * Builds the system share sheet for [text], sent as plain text.
 *
 * @param subject Optional subject, used by apps such as email as the message title.
 */
fun plainTextShareIntent(text: String, subject: String? = null): Intent {
  val send =
      Intent(Intent.ACTION_SEND).setType(PLAIN_TEXT_MIME_TYPE).putExtra(Intent.EXTRA_TEXT, text)
  subject?.let { send.putExtra(Intent.EXTRA_SUBJECT, it) }
  return Intent.createChooser(send, null)
}

/**
 * Opens the system share sheet for [text]. This is the app's only share flow: every screen that
 * shares text calls it.
 *
 * @return false when the system cannot show the share sheet, so the caller can explain it.
 */
fun shareText(context: Context, text: String, subject: String? = null): Boolean =
    try {
      context.startActivity(plainTextShareIntent(text, subject))
      true
    } catch (_: ActivityNotFoundException) {
      false
    }
