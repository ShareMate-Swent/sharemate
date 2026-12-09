// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.resources.C
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Checks the calendar that sets the expiration date of the item form (issue #366). */
@RunWith(RobolectricTestRunner::class)
class ExpirationDatePickerTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val input = mutableStateOf("")
  private val reported = mutableListOf<String>()

  private fun show(initial: String, enabled: Boolean = true) {
    input.value = initial
    compose.setContent {
      MaterialTheme {
        ExpirationDatePicker(
            input = input.value,
            onDateChange = {
              reported += it
              input.value = it
            },
            enabled = enabled,
            isError = false)
      }
    }
  }

  private fun field() = compose.onNodeWithTag(C.Tag.fridge_expiration_input)

  private fun calendarExists() =
      compose.onAllNodesWithTag(C.Tag.fridge_expiration_calendar).fetchSemanticsNodes().isNotEmpty()

  @Test
  fun fieldTextIsLocalizedForAValidDateAndBlankWithoutOne() {
    assertEquals("Dec 31, 2026", expirationFieldText(" 2026-12-31 ", Locale.US))
    assertEquals("", expirationFieldText("  ", Locale.US))
    assertEquals("2026-02-30", expirationFieldText(" 2026-02-30 ", Locale.US))
  }

  @Test
  fun calendarSelectionIsTheSavedDayOnlyWithinTheCalendarYears() {
    val years = 1900..2100
    assertEquals(
        ExpirationDates.toPickerMillis("1900-01-01"), calendarSelection("1900-01-01", years))
    assertEquals(
        ExpirationDates.toPickerMillis("2100-12-31"), calendarSelection("2100-12-31", years))
    listOf("1899-12-31", "2101-01-01", "", "2026-02-30").forEach {
      assertNull(it, calendarSelection(it, years))
    }
  }

  @Test
  fun fieldIsOneButtonAnnouncingItsLabelAndValue() {
    show("2026-12-31")
    field()
        .assertHasClickAction()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        .assertContentDescriptionEquals("Expiration date (optional), Dec 31, 2026")
    input.value = ""
    field().assertContentDescriptionEquals("Expiration date (optional), Not set")
  }

  @Test
  fun pickingADayReportsItAsTheFormValue() {
    show("2026-12-31")
    field().performClick()
    compose
        .onNode(hasText("December 15, 2026", substring = true) and hasClickAction())
        .performClick()
    compose.onNodeWithTag(C.Tag.fridge_expiration_confirm).performClick()

    assertEquals(listOf("2026-12-15"), reported)
    assertFalse(calendarExists())
    field().assertContentDescriptionEquals("Expiration date (optional), Dec 15, 2026")
  }

  @Test
  fun confirmIsDisabledUntilADayIsPicked() {
    show("")
    field().performClick()
    compose.onNodeWithTag(C.Tag.fridge_expiration_confirm).assertIsNotEnabled()
    compose.onNodeWithTag(C.Tag.fridge_expiration_remove).assertDoesNotExist()
    compose.onNodeWithTag(C.Tag.fridge_expiration_cancel).performClick()
    assertTrue(reported.isEmpty())
    assertFalse(calendarExists())
  }

  @Test
  fun confirmingTheOpenedDateKeepsIt() {
    show("2026-12-31")
    field().performClick()
    compose.onNodeWithTag(C.Tag.fridge_expiration_confirm).assertIsEnabled().performClick()
    assertEquals(listOf("2026-12-31"), reported)
  }

  /** Non-regression: the text field accepted any year, but the calendar only shows 1900-2100. */
  @Test
  fun savedDateOutsideTheCalendarYearsOpensItWithoutSelection() {
    show("")
    listOf("2101-01-01", "1899-12-31").forEach { saved ->
      reported.clear()
      input.value = saved
      field().performClick()
      compose.onNodeWithTag(C.Tag.fridge_expiration_calendar).assertExists()
      compose.onNodeWithTag(C.Tag.fridge_expiration_confirm).assertIsNotEnabled()
      compose.onNodeWithTag(C.Tag.fridge_expiration_remove).performClick()
      assertEquals(saved, listOf(""), reported)
    }
  }

  @Test
  fun savedDateOnTheLastCalendarDayIsSelected() {
    show("2100-12-31")
    field().performClick()
    compose.onNodeWithTag(C.Tag.fridge_expiration_confirm).assertIsEnabled().performClick()
    assertEquals(listOf("2100-12-31"), reported)
  }

  @Test
  fun removeClearsTheDateAndCancelKeepsIt() {
    show("2026-12-31")
    field().performClick()
    compose.onNodeWithTag(C.Tag.fridge_expiration_cancel).performClick()
    assertTrue(reported.isEmpty())

    field().performClick()
    compose.onNodeWithTag(C.Tag.fridge_expiration_remove).performClick()
    assertEquals(listOf(""), reported)
    assertFalse(calendarExists())
  }

  @Test
  fun disabledFieldDoesNotOpenTheCalendar() {
    show("2026-12-31", enabled = false)
    field().assertIsNotEnabled().performClick()
    assertFalse(calendarExists())
  }
}
