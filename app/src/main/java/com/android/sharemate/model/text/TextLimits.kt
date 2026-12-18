// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.text

/**
 * Longest user-entered texts, counted in Unicode code points. They are the single source of truth
 * for the forms, the repositories and the counters; `firestore.rules` repeats them because rules
 * cannot import Kotlin and must therefore be changed together with this object.
 */
object TextLimits {
  /** Longest household (fridge) name. */
  const val HOUSEHOLD_NAME = 40

  /** Longest item name, also applied to the rows of a scanned receipt. */
  const val ITEM_NAME = 80

  /** Longest new password; firebase itself accepts up to 4096 characters. */
  const val PASSWORD = 128

  /** Longest email address, the limit of RFC 5321. */
  const val EMAIL = 254

  /** Longest store name of a receipt document. */
  const val STORE_NAME = 80

  /**
   * How many times its limit a field that reports "too long" keeps, so a huge paste is cut but the
   * user still sees the overflow instead of a silent truncation.
   */
  const val OVERFLOW_FACTOR = 2
}

/** Number of Unicode code points, the unit of [TextLimits] (an emoji counts as one, not two). */
fun String.codePointLength(): Int = codePointCount(0, length)

/** True when this text has more than [max] Unicode code points. */
fun String.exceeds(max: Int): Boolean = codePointLength() > max

/**
 * This [text] without its outer whitespace, cut to [max] times [TextLimits.OVERFLOW_FACTOR] code
 * points. The spaces go first, so ` 12.99` is never cut to `12.9`. A text over [max] stays over
 * [max] after the cut, so the field keeps showing what was pasted and its parser must reject any
 * text over [max]: the old value is never kept silently and a cut can never read as another valid
 * value.
 */
fun boundedEdit(text: String, max: Int): String =
    text.trim().limitedTo(max * TextLimits.OVERFLOW_FACTOR)

/** This text cut to at most [max] code points, never splitting a surrogate pair. */
fun String.limitedTo(max: Int): String =
    if (exceeds(max)) substring(0, offsetByCodePoints(0, max)) else this
