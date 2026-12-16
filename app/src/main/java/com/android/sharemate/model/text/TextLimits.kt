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
 * This [text] without its outer whitespace when that fits in [max] code points, otherwise
 * [previous]. Unlike [limitedTo] it never cuts, so an edit cannot turn into another valid value: a
 * cut `0000000000000000000123` would read as 1 and a cut ` 12.99` as 12.9.
 */
fun acceptEdit(text: String, previous: String, max: Int): String {
  val trimmed = text.trim()
  return if (trimmed.exceeds(max)) previous else trimmed
}

/** This text cut to at most [max] code points, never splitting a surrogate pair. */
fun String.limitedTo(max: Int): String =
    if (exceeds(max)) substring(0, offsetByCodePoints(0, max)) else this
