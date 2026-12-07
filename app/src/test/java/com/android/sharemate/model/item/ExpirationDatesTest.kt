// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import java.time.LocalDate
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Assert
import org.junit.Test

class ExpirationDatesTest {
  private val originalZone = TimeZone.getDefault()
  private val today = LocalDate.of(2026, 10, 15)

  @After
  fun restoreTimeZone() {
    TimeZone.setDefault(originalZone)
  }

  @Test
  fun blankInputMeansNoExpirationDate() {
    listOf("", " ", " \t ").forEach {
      Assert.assertEquals(ExpirationInput.Empty, ExpirationDates.parse(it))
    }
  }

  @Test
  fun validInputIsTrimmedAndStoredAsMidnightUtc() {
    val expected = ExpirationInput.Valid(ExpirationDates.toDate(LocalDate.of(2026, 10, 12)))
    Assert.assertEquals(expected, ExpirationDates.parse("2026-10-12"))
    Assert.assertEquals(expected, ExpirationDates.parse("  2026-10-12  "))
    Assert.assertEquals(
        86_400_000L, (ExpirationDates.parse("1970-01-02") as ExpirationInput.Valid).date.time)
  }

  @Test
  fun leapDayIsAcceptedOnlyInLeapYears() {
    Assert.assertEquals(
        ExpirationInput.Valid(ExpirationDates.toDate(LocalDate.of(2024, 2, 29))),
        ExpirationDates.parse("2024-02-29"))
    Assert.assertEquals(ExpirationInput.Invalid, ExpirationDates.parse("2025-02-29"))
  }

  @Test
  fun malformedOrImpossibleInputIsInvalid() {
    listOf("2026-02-30", "2026-13-01", "2026-2-01", "12/10/2026", "not a date", "2026-10-12T00:00")
        .forEach { Assert.assertEquals(it, ExpirationInput.Invalid, ExpirationDates.parse(it)) }
  }

  @Test
  fun formatInputIsTheInverseOfParse() {
    Assert.assertEquals("", ExpirationDates.formatInput(null))
    val day = LocalDate.of(2026, 12, 31)
    Assert.assertEquals("2026-12-31", ExpirationDates.formatInput(ExpirationDates.toDate(day)))
    Assert.assertEquals(
        ExpirationInput.Valid(ExpirationDates.toDate(day)),
        ExpirationDates.parse(ExpirationDates.formatInput(ExpirationDates.toDate(day))))
  }

  @Test
  fun statusUsesTheThresholdAndTheGivenToday() {
    fun status(offset: Long) =
        ExpirationDates.status(ExpirationDates.toDate(today.plusDays(offset)), today)

    Assert.assertEquals(ExpiryStatus.NORMAL, ExpirationDates.status(null, today))
    Assert.assertEquals(ExpiryStatus.EXPIRED, status(-1))
    Assert.assertEquals(ExpiryStatus.EXPIRED, status(0))
    Assert.assertEquals(ExpiryStatus.SOON, status(1))
    Assert.assertEquals(ExpiryStatus.SOON, status(ExpirationDates.SOON_THRESHOLD_DAYS))
    Assert.assertEquals(ExpiryStatus.NORMAL, status(ExpirationDates.SOON_THRESHOLD_DAYS + 1))
  }

  @Test
  fun statusHonoursACustomSoonThreshold() {
    fun status(offset: Long) =
        ExpirationDates.status(
            ExpirationDates.toDate(today.plusDays(offset)), today, soonThresholdDays = 10)

    Assert.assertEquals(ExpiryStatus.SOON, status(10))
    Assert.assertEquals(ExpiryStatus.NORMAL, status(11))
    Assert.assertEquals(ExpiryStatus.EXPIRED, status(-1))
  }

  @Test
  fun expiryDayIsExpiredAndTheDayBeforeIsSoonWhateverTheWindow() {
    listOf(1L, 3L, 60L).forEach { window ->
      Assert.assertEquals(ExpiryStatus.EXPIRED, ExpirationDates.statusOfDaysLeft(0, window))
      Assert.assertEquals(ExpiryStatus.EXPIRED, ExpirationDates.statusOfDaysLeft(-1, window))
      Assert.assertEquals(ExpiryStatus.SOON, ExpirationDates.statusOfDaysLeft(1, window))
      Assert.assertEquals(ExpiryStatus.SOON, ExpirationDates.statusOfDaysLeft(window, window))
      Assert.assertEquals(ExpiryStatus.NORMAL, ExpirationDates.statusOfDaysLeft(window + 1, window))
    }
  }

  @Test
  fun noExpirationDateIsNeverFlagged() {
    Assert.assertEquals(ExpiryStatus.NORMAL, ExpirationDates.statusOfDaysLeft(null, 3))
  }

  @Test
  fun daysUntilCountsFromTodayAndIsNullWithoutADate() {
    Assert.assertEquals(
        2L, ExpirationDates.daysUntil(ExpirationDates.toDate(today.plusDays(2)), today))
    Assert.assertEquals(
        -1L, ExpirationDates.daysUntil(ExpirationDates.toDate(today.minusDays(1)), today))
    Assert.assertNull(ExpirationDates.daysUntil(null, today))
  }

  /** Non-regression: the stored day must never shift with the device's time zone. */
  @Test
  fun storedDayIsTheSameInEveryTimeZone() {
    val day = LocalDate.of(2026, 10, 16)
    listOf("UTC", "America/New_York", "Pacific/Honolulu", "Europe/Zurich", "Pacific/Kiritimati")
        .forEach { zone ->
          TimeZone.setDefault(TimeZone.getTimeZone(zone))
          val date = ExpirationDates.toDate(day)
          Assert.assertEquals(zone, day, ExpirationDates.toLocalDate(date))
          Assert.assertEquals(zone, "2026-10-16", ExpirationDates.formatInput(date))
          Assert.assertEquals(zone, "16/10/2026", ExpirationDates.formatCompact(date, Locale.US))
          Assert.assertEquals(zone, "Oct 16, 2026", ExpirationDates.formatDisplay(date, Locale.US))
          Assert.assertEquals(
              zone, ExpirationInput.Valid(date), ExpirationDates.parse("2026-10-16"))
        }
  }

  @Test
  fun pickerMillisAreMidnightUtcOfTheInputDay() {
    Assert.assertEquals(86_400_000L, ExpirationDates.toPickerMillis(" 1970-01-02 "))
    Assert.assertEquals(
        ExpirationDates.toDate(LocalDate.of(2026, 12, 31)).time,
        ExpirationDates.toPickerMillis("2026-12-31"))
  }

  @Test
  fun pickerMillisAreNullWithoutAValidDate() {
    listOf("", "  ", "2026-02-30", "31/12/2026").forEach {
      Assert.assertNull(it, ExpirationDates.toPickerMillis(it))
    }
  }

  /** A picker may report any instant of the chosen day; the day must not shift with the zone. */
  @Test
  fun pickedMillisBecomeTheirUtcDayInEveryTimeZone() {
    val midnight = ExpirationDates.toDate(LocalDate.of(2026, 12, 31)).time
    listOf("UTC", "Pacific/Honolulu", "Pacific/Kiritimati").forEach { zone ->
      TimeZone.setDefault(TimeZone.getTimeZone(zone))
      Assert.assertEquals(zone, "2026-12-31", ExpirationDates.fromPickerMillis(midnight))
      Assert.assertEquals(
          zone, "2026-12-31", ExpirationDates.fromPickerMillis(midnight + 86_399_999L))
    }
  }
}
