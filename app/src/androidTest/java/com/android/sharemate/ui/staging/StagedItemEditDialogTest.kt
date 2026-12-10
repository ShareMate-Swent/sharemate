// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.staging

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.R
import com.android.sharemate.model.catalog.FoodCatalog
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.resources.C
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StagedItemEditDialogTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private var draft by mutableStateOf(StagedItemDraft("milk", "Milk", "2", "1.89"))
  private val calls = mutableListOf<String>()

  private fun setDialog() {
    composeTestRule.setContent {
      MaterialTheme {
        StagedItemEditDialog(
            draft = draft,
            // Apply each change like the ViewModel does: a text field whose value is never
            // updated reports its old value again on a real device.
            onNameChange = {
              draft = draft.copy(name = it)
              calls += "name:$it"
            },
            onQuantityChange = {
              draft = draft.copy(quantity = it)
              calls += "quantity:$it"
            },
            onPriceChange = {
              draft = draft.copy(price = it)
              calls += "price:$it"
            },
            onCategoryChange = {
              draft = draft.copy(category = it)
              calls += "category:$it"
            },
            onExpirationDateChange = {
              draft = draft.copy(expirationDate = it)
              calls += "expiration:$it"
            },
            onCostSharingChange = { draft = draft.copy(includedInExpense = it) },
            onSave = { calls += "save" },
            onCancel = { calls += "cancel" },
        )
      }
    }
  }

  private fun string(id: Int, vararg args: Any) = composeTestRule.activity.getString(id, *args)

  @Test
  fun reviewShowsBundledSuggestionsAndThePickerKeepsExplicitNone() {
    val catalog = FoodCatalog.fromAssets(composeTestRule.activity)
    val vm =
        StagingViewModel(
            listOf(StagedItem("ocr", "chips salee", priceCents = 150)),
            suggestCategory = { catalog.lookup(it)?.category })
    composeTestRule.setContent {
      MaterialTheme { StagingScreen(viewModel = vm, onConfirm = {}, onBack = {}) }
    }
    composeTestRule.onNodeWithText(string(R.string.fridge_category_pantry)).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StagingTestTags.item("ocr")).performClick()
    val name = composeTestRule.onNodeWithTag(StagedItemEditTestTags.NAME)
    val picker = composeTestRule.onNodeWithTag(C.Tag.fridge_category_input)
    picker.performScrollTo().assertTextContains(string(R.string.fridge_category_pantry))
    name.performScrollTo().performTextReplacement("beurre doux")
    picker
        .performScrollTo()
        .assertTextContains(string(R.string.fridge_category_dairy))
        .performClick()
    composeTestRule.onNodeWithTag(C.Tag.fridgeCategoryOption(null)).performClick()
    name.performScrollTo().performTextReplacement("chips salee")
    picker.performScrollTo().assertTextContains(string(R.string.fridge_category_none))
    composeTestRule.onNodeWithTag(StagedItemEditTestTags.SAVE).performClick()
    composeTestRule.onNodeWithText(string(R.string.fridge_category_pantry)).assertDoesNotExist()
  }

  @Test
  fun showsTheDraftValues() {
    setDialog()

    composeTestRule.onNodeWithTag(StagedItemEditTestTags.DIALOG).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StagedItemEditTestTags.NAME).assertTextContains("Milk")
    composeTestRule.onNodeWithTag(StagedItemEditTestTags.QUANTITY).assertTextContains("2")
    composeTestRule.onNodeWithTag(StagedItemEditTestTags.PRICE).assertTextContains("1.89")
    composeTestRule.onNodeWithTag(StagedItemEditTestTags.ERROR).assertDoesNotExist()
  }

  @Test
  fun reportsTypingSaveAndCancel() {
    setDialog()

    composeTestRule.onNodeWithTag(StagedItemEditTestTags.NAME).performTextReplacement("Oat milk")
    composeTestRule.onNodeWithTag(StagedItemEditTestTags.QUANTITY).performTextReplacement("3")
    composeTestRule.onNodeWithTag(StagedItemEditTestTags.PRICE).performTextReplacement("2.40")
    composeTestRule.onNodeWithTag(StagedItemEditTestTags.SAVE).performClick()
    composeTestRule.onNodeWithTag(StagedItemEditTestTags.CANCEL).performClick()

    assertEquals(listOf("name:Oat milk", "quantity:3", "price:2.40", "save", "cancel"), calls)
  }

  @Test
  fun blankPriceIsOptionalOnlyWhileTheRowIsPersonal() {
    draft = StagedItemDraft(null, "Milk", "1", "")
    setDialog()

    val save = composeTestRule.onNodeWithTag(StagedItemEditTestTags.SAVE)
    val sharing = composeTestRule.onNodeWithTag(StagedItemEditTestTags.COST_SHARING)
    val optionalHint = composeTestRule.onNodeWithText(string(R.string.staging_optional_price_hint))
    save.assertIsNotEnabled()
    sharing.performScrollTo().performClick()
    save.assertIsEnabled()
    optionalHint.performScrollTo().assertIsDisplayed()
    sharing.performScrollTo().performClick()
    save.assertIsNotEnabled()
    optionalHint.assertDoesNotExist()
  }

  @Test
  fun showsTheMessageForEachError() {
    setDialog()
    val expected =
        mapOf(
            StagedItemError.NAME_REQUIRED to string(R.string.fridge_name_required),
            StagedItemError.INVALID_QUANTITY to
                string(R.string.fridge_quantity_invalid, ItemQuantity.MIN, ItemQuantity.MAX),
            StagedItemError.INVALID_PRICE to string(R.string.staging_price_invalid),
            StagedItemError.INVALID_EXPIRATION_DATE to string(R.string.fridge_date_invalid),
        )

    for ((error, message) in expected) {
      draft = draft.copy(error = error)
      composeTestRule
          .onNodeWithTag(StagedItemEditTestTags.ERROR)
          .assertIsDisplayed()
          .assertTextEquals(message)
    }
  }

  @Test
  fun showsAndReportsTheCategoryAndExpirationDate() {
    draft = draft.copy(category = ItemCategory.DAIRY, expirationDate = "2027-03-14")
    setDialog()

    composeTestRule
        .onNodeWithTag(C.Tag.fridge_category_input)
        .performScrollTo()
        .assertTextContains(string(R.string.fridge_category_dairy))
    composeTestRule
        .onNodeWithTag(C.Tag.fridge_expiration_input)
        .performScrollTo()
        .assertIsDisplayed()

    composeTestRule.onNodeWithTag(C.Tag.fridge_category_input).performClick()
    composeTestRule.onNodeWithTag(C.Tag.fridgeCategoryOption(ItemCategory.FRUITS)).performClick()
    composeTestRule.onNodeWithTag(C.Tag.fridge_expiration_input).performScrollTo().performClick()
    composeTestRule.onNodeWithTag(C.Tag.fridge_expiration_remove).performClick()

    assertEquals(listOf("category:FRUITS", "expiration:"), calls)
  }
}
