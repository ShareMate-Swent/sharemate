// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.item.Item
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Attribution of an item in the edit dialog: who, when, and every missing or unknown input. */
class ItemEditedByFormatterTest {
  private val utc = ItemEditedByFormatter(ZoneId.of("UTC"), Locale.FRANCE)
  private val names = mapOf("marie" to "Marie", "me" to "Eli")
  private val at: Date = Date.from(Instant.parse("2026-12-09T14:32:00Z"))

  private fun item(by: String? = "marie", at: Date? = this.at) =
      Item(id = "milk", name = "Milk", householdId = "home", lastEditedBy = by, lastEditedAt = at)

  @Test
  fun aKnownMemberIsNamedWithTheAbsoluteTime() {
    val result = utc.describe(item(), names, "me")!!

    assertEquals(EditedByAuthor.Named("Marie"), result.author)
    assertTrue(result.time!!.contains("2026") && result.time!!.contains("14:32"))
  }

  @Test
  fun theTimeFollowsTheTimeZone() {
    val tokyo = ItemEditedByFormatter(ZoneId.of("Asia/Tokyo"), Locale.FRANCE)

    val time = tokyo.describe(item(), names, "me")!!.time!!

    assertTrue(time.contains("23:32") && time.contains("9"))
  }

  @Test
  fun aTimeJustAfterMidnightKeepsItsOwnDay() {
    val midnight = Date.from(Instant.parse("2026-12-10T00:00:00Z"))

    val time = utc.describe(item(at = midnight), names, "me")!!.time!!

    assertTrue(time.contains("10") && time.contains("00:00"))
  }

  @Test
  fun theCurrentUserIsShownAsYouEvenWithoutAName() {
    assertEquals(EditedByAuthor.CurrentUser, utc.describe(item(by = "me"), names, "me")!!.author)
    assertEquals(
        EditedByAuthor.CurrentUser, utc.describe(item(by = "me"), emptyMap(), "me")!!.author)
  }

  @Test
  fun anUnknownMemberGetsTheNeutralAuthorAndKeepsTheTime() {
    val result = utc.describe(item(by = "gone"), names, "me")!!

    assertEquals(EditedByAuthor.Unknown, result.author)
    assertTrue(result.time != null)
  }

  @Test
  fun anEmptyNameMapGivesTheNeutralAuthor() {
    assertEquals(EditedByAuthor.Unknown, utc.describe(item(), emptyMap(), "me")!!.author)
  }

  @Test
  fun aBlankOrUnsafeNameNeverReachesTheLine() {
    for (bad in listOf("", "   ", "marie@example.com")) {
      val result = utc.describe(item(), mapOf("marie" to bad), "me")!!

      assertEquals(EditedByAuthor.Unknown, result.author)
    }
  }

  @Test
  fun aNameEqualToTheUserIdIsTreatedAsUnknown() {
    for (name in listOf("marie", "  marie  ")) {
      val result = utc.describe(item(), mapOf("marie" to name), "me")!!

      assertEquals(EditedByAuthor.Unknown, result.author)
    }
  }

  @Test
  fun aNameThatOnlyContainsTheUserIdIsKept() {
    val result = utc.describe(item(), mapOf("marie" to "Marie B."), "me")!!

    assertEquals(EditedByAuthor.Named("Marie B."), result.author)
  }

  @Test
  fun theCurrentUserIdIsNotRequired() {
    assertEquals(EditedByAuthor.Named("Marie"), utc.describe(item(), names, null)!!.author)
  }

  @Test
  fun anAuthorWithoutATimeIsShownWithoutTime() {
    val result = utc.describe(item(at = null), names, "me")!!

    assertEquals(EditedByAuthor.Named("Marie"), result.author)
    assertNull(result.time)
  }

  @Test
  fun anItemSavedBeforeTheFieldsShowsNothing() {
    assertNull(utc.describe(item(by = null, at = null), names, "me"))
  }

  @Test
  fun aTimeWithoutAnAuthorShowsNothing() {
    assertNull(utc.describe(item(by = null), names, "me"))
    assertNull(utc.describe(item(by = " "), names, "me"))
  }

  @Test
  fun aTimeAheadOfTheClockIsShownAsIs() {
    val future = Date.from(Instant.parse("2099-01-01T00:00:00Z"))

    assertTrue(utc.describe(item(at = future), names, "me")!!.time!!.contains("2099"))
  }

  @Test
  fun theStateOverloadReadsTheItemBeingEdited() {
    val state =
        FridgeUiState(
            fridgeType = FridgeType.SHARED,
            items = listOf(item(), Item(id = "eggs", name = "Eggs", householdId = "home")),
            editingItemId = "milk",
            ownerNames = names,
            currentUserId = "me")

    assertEquals(EditedByAuthor.Named("Marie"), utc.describe(state)!!.author)
    assertNull(utc.describe(state.copy(editingItemId = "eggs")))
  }

  @Test
  fun noAttributionWhenNothingOrAnUnknownItemIsBeingEdited() {
    val state = FridgeUiState(fridgeType = FridgeType.SHARED, items = listOf(item()))

    assertNull(utc.describe(state))
    assertNull(utc.describe(state.copy(editingItemId = "missing")))
  }
}
