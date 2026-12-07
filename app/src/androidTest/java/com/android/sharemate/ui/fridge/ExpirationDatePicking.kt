// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.android.sharemate.resources.C
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Sets the expiration date of the open item form to [date] through its calendar, as a user would.
 * Like the other UI tests, it expects the device in English.
 */
fun ComposeTestRule.pickExpirationDate(date: LocalDate) {
  val field = onNodeWithTag(C.Tag.fridge_expiration_input)
  field.performScrollTo().performClick()
  // A set date opens the calendar on its month; removing it first starts from the current month.
  if (onAllNodesWithTag(C.Tag.fridge_expiration_remove).fetchSemanticsNodes().isNotEmpty()) {
    onNodeWithTag(C.Tag.fridge_expiration_remove).performClick()
    field.performScrollTo().performClick()
  }
  val months = ChronoUnit.MONTHS.between(YearMonth.now(), YearMonth.from(date))
  val arrow = if (months >= 0) "Change to next month" else "Change to previous month"
  repeat(Math.abs(months).toInt()) { onNode(hasContentDescription(arrow)).performClick() }
  val day = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Locale.US))
  onNode(hasText(day, substring = true) and hasClickAction()).performClick()
  onNodeWithTag(C.Tag.fridge_expiration_confirm).performClick()
}
