// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.item.Item
import com.android.sharemate.resources.C
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The "Edited by" line of the edit dialog, from the resources, with and without attribution. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class EditedByLineTest {
  @get:Rule val compose = createComposeRule()
  private val formatter = ItemEditedByFormatter(ZoneId.of("UTC"), Locale.FRANCE)
  private val at = Date.from(Instant.parse("2026-12-09T14:32:00Z"))

  private fun show(item: Item, names: Map<String, String> = mapOf("marie" to "Marie")) {
    val state =
        FridgeUiState(
            fridgeType = FridgeType.SHARED,
            items = listOf(item),
            editingItemId = item.id,
            ownerNames = names,
            currentUserId = "me")
    compose.setContent { EditedByLine(state, formatter) }
  }

  private fun item(by: String?, at: Date?) =
      Item(id = "milk", name = "Milk", householdId = "home", lastEditedBy = by, lastEditedAt = at)

  private fun line() = compose.onNodeWithTag(C.Tag.fridge_edited_by)

  @Test
  fun aKnownMemberAndTimeFormOneSentence() {
    show(item("marie", at))

    line().assertTextEquals(expected("Edited by Marie, ", formatter, at))
  }

  @Test
  fun theCurrentUserReadsEditedByYou() {
    show(item("me", at))

    line().assertTextEquals(expected("Edited by you, ", formatter, at))
  }

  @Test
  fun anUnknownMemberReadsAFormerMember() {
    show(item("gone", at))

    line().assertTextEquals(expected("Edited by a former member, ", formatter, at))
  }

  @Test
  fun anAuthorWithoutATimeHasNoTime() {
    show(item("marie", null))

    line().assertTextEquals("Edited by Marie")
  }

  @Test
  fun anItemWithoutAttributionShowsNoLine() {
    show(item(null, null))

    line().assertDoesNotExist()
  }

  private fun expected(prefix: String, formatter: ItemEditedByFormatter, at: Date): String =
      prefix + formatter.describe(item("marie", at), mapOf("marie" to "Marie"), null)!!.time
}
