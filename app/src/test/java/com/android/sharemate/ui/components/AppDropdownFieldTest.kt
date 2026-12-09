// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks the shared dropdown field used by the category, creditor and payer pickers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppDropdownFieldTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val names = mapOf("a" to "Alice", "b" to "Bob")

  private fun show(
      selected: String?,
      onSelect: (String) -> Unit = {},
      enabled: Boolean = true,
      tagged: Boolean = true,
  ) {
    compose.setContent {
      MaterialTheme {
        AppDropdownField(
            options = names.keys.toList(),
            selected = selected,
            value = names[selected].orEmpty(),
            optionLabel = { names.getValue(it) },
            onSelect = onSelect,
            fieldTag = FIELD,
            enabled = enabled,
            label = "Paid by",
            optionTag = if (tagged) ({ "option_$it" }) else null,
            optionLeadingIcon = { Text("icon $it", Modifier.testTag("icon_$it")) })
      }
    }
  }

  @Test
  fun picksAnOptionShowsItAndClosesTheMenu() {
    val selected = mutableStateOf<String?>("a")
    compose.setContent {
      MaterialTheme {
        AppDropdownField(
            options = names.keys.toList(),
            selected = selected.value,
            value = names[selected.value].orEmpty(),
            optionLabel = { names.getValue(it) },
            onSelect = { selected.value = it },
            fieldTag = FIELD,
            optionTag = { "option_$it" })
      }
    }
    compose.onNodeWithTag(FIELD).assertTextContains("Alice")

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithTag("option_b").performClick()

    assertEquals("b", selected.value)
    compose.onNodeWithTag(FIELD).assertTextContains("Bob")
    compose.onNodeWithTag("option_b").assertDoesNotExist()
  }

  @Test
  fun marksTheCurrentOptionAsSelectedAndShowsLabelAndIcons() {
    show(selected = "b")
    compose.onNodeWithTag(FIELD).assertTextContains("Paid by")

    compose.onNodeWithTag(FIELD).performClick()

    compose.onNodeWithTag("option_b").assertIsSelected()
    compose.onNodeWithTag("option_a").assertIsNotSelected()
    compose.onNodeWithTag("icon_a", useUnmergedTree = true).assertExists()
  }

  @Test
  fun disabledFieldDoesNotOpen() {
    var picked: String? = null
    show(selected = "a", onSelect = { picked = it }, enabled = false)

    compose.onNodeWithTag(FIELD).performClick()

    compose.onNodeWithTag("option_b").assertDoesNotExist()
    assertEquals(null, picked)
  }

  @Test
  fun untaggedOptionsCanStillBePickedByText() {
    var picked: String? = null
    show(selected = null, onSelect = { picked = it }, tagged = false)

    compose.onNodeWithTag(FIELD).performClick()
    compose.onNodeWithText("Bob").performClick()

    assertEquals("b", picked)
  }

  private companion object {
    const val FIELD = "dropdown_field"
  }
}
