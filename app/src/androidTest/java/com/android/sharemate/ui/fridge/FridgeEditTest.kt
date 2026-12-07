// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.R
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.FieldEdit
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.InventorySubmissionStatus
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemAdd
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemEdit
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemImageUpdateResult
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemServerRead
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.item.fullItemEdit
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FirebaseExpirationPreferencesRepository
import com.android.sharemate.resources.C
import com.android.sharemate.ui.theme.ShareMateTheme
import com.android.sharemate.utils.FirebaseEmulator
import java.time.LocalDate
import java.util.Date
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FridgeEditTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val repository = EditRepository()
  private val item =
      Item(
          id = "milk",
          name = "Milk",
          ownerId = "other-member",
          householdId = "household",
          quantity = 3,
          category = ItemCategory.DAIRY,
          expirationDate = Date(0))
  private val otherItem = item.copy(id = "bread", name = "Bread", expirationDate = null)

  private fun show() {
    repository.items.value = listOf(item, otherItem)
    val imageRepository =
        object : FoodImageRepository {
          override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
        }
    val vm =
        FridgeViewModel(
            repository,
            RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
            "user",
            "household",
            FoodImageSelector(imageRepository),
            testBarcodeScanner(),
            testProductCatalogRepository(),
            expirationPreferences =
                ExpirationPreferencesProvider(
                    FirebaseExpirationPreferencesRepository(FirebaseEmulator.firestore)),
            fridgeType = FridgeType.SHARED,
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null,
            pseudoRepository = testPseudoRepository(),
        )
    compose.runOnUiThread { compose.activity.viewModelStore.put("fridge-edit-test", vm) }
    compose.setContent { ShareMateTheme { FridgeScreen(vm) } }
    openEdit()
  }

  private fun openEdit() {
    compose.onNodeWithTag(C.Tag.fridgeItemActions(item.id)).performScrollTo().performClick()
    compose
        .onNodeWithTag(C.Tag.fridge_edit_prefix + item.id)
        .performScrollTo()
        .assertIsEnabled()
        .performClick()
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertIsDisplayed()
  }

  private fun replace(tag: String, text: String) {
    compose.onNodeWithTag(tag).performScrollTo().performTextReplacement(text)
  }

  /** Opens the category field and picks [category]. */
  private fun pickCategory(category: ItemCategory) {
    compose.onNodeWithTag(C.Tag.fridge_category_input).performScrollTo().performClick()
    compose.onNodeWithTag(C.Tag.fridgeCategoryOption(category)).performClick()
  }

  private fun save() {
    Espresso.closeSoftKeyboard()
    compose.onNodeWithTag(C.Tag.fridge_save_item).assertIsEnabled().performClick()
  }

  private fun cancel() {
    Espresso.closeSoftKeyboard()
    compose.onNodeWithTag(C.Tag.fridge_cancel_item).assertIsEnabled().performClick()
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
  }

  private fun assertFields(name: String, quantity: String, category: String, date: String) {
    listOf(
            C.Tag.fridge_name_input to name,
            C.Tag.fridge_quantity_input to quantity,
            C.Tag.fridge_category_input to category)
        .forEach { (tag, value) ->
          compose.onNodeWithTag(tag).performScrollTo().assertTextContains(value)
        }
    compose
        .onNodeWithTag(C.Tag.fridge_expiration_input)
        .performScrollTo()
        .assertContentDescriptionContains(date, substring = true)
  }

  private fun assertError(resource: Int, vararg args: Any) {
    compose
        .onNodeWithTag(C.Tag.fridge_form_error)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(compose.activity.getString(resource, *args))
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertIsDisplayed()
  }

  @Test
  fun prefilledEditSavesAllFieldsWithoutCreatingAnotherItem() {
    show()
    assertFields("Milk", "3", "Dairy", "Jan 1, 1970")
    replace(C.Tag.fridge_name_input, "Cheese")
    replace(C.Tag.fridge_quantity_input, "4")
    pickCategory(ItemCategory.MEAT_FISH)
    compose.pickExpirationDate(LocalDate.of(2026, 12, 31))
    save()
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    compose.onNodeWithText("Cheese").assertIsDisplayed()
    compose.runOnIdle {
      val date = ExpirationDates.toDate(LocalDate.of(2026, 12, 31))
      assertEquals(
          listOf(item.id to fullItemEdit("Cheese", 4, ItemCategory.MEAT_FISH, date)),
          repository.edits)
      assertEquals(
          listOf(
              item.copy(
                  name = "Cheese",
                  quantity = 4,
                  category = ItemCategory.MEAT_FISH,
                  expirationDate = date),
              otherItem),
          repository.items.value)
    }
  }

  @Test
  fun cancelDiscardsAllChangesAndReopeningRestoresOriginalFields() {
    show()
    replace(C.Tag.fridge_name_input, "Changed")
    replace(C.Tag.fridge_quantity_input, "7")
    pickCategory(ItemCategory.FRUITS)
    compose.pickExpirationDate(LocalDate.of(2027, 1, 1))
    cancel()
    openEdit()
    assertFields("Milk", "3", "Dairy", "Jan 1, 1970")
    compose.runOnIdle {
      assertTrue(repository.edits.isEmpty())
      assertEquals(listOf(item, otherItem), repository.items.value)
    }
  }

  @Test
  fun invalidNameAndQuantityShowFeedbackWithoutSubmitting() {
    show()
    replace(C.Tag.fridge_name_input, " ")
    save()
    assertError(R.string.fridge_name_required)
    replace(C.Tag.fridge_name_input, "Milk")
    replace(C.Tag.fridge_quantity_input, "0")
    save()
    assertError(R.string.fridge_quantity_invalid, ItemQuantity.MIN, ItemQuantity.MAX)
    compose.runOnIdle {
      assertTrue(repository.edits.isEmpty())
      assertEquals(listOf(item, otherItem), repository.items.value)
    }
  }

  @Test
  fun immediatelyRejectedEditKeepsDraftAndAllowsRetry() {
    repository.editFailure = IllegalStateException("Denied")
    show()
    replace(C.Tag.fridge_name_input, "Cheese")
    save()
    assertError(R.string.fridge_save_failed)
    compose.onNodeWithTag(C.Tag.fridge_name_input).performScrollTo().assertTextContains("Cheese")
    compose.runOnIdle {
      assertEquals(listOf(item, otherItem), repository.items.value)
      assertEquals(1, repository.edits.size)
      repository.editFailure = null
    }
    save()
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    compose.onNodeWithText("Cheese").assertIsDisplayed()
    compose.runOnIdle {
      assertEquals(2, repository.edits.size)
      assertEquals(item.copy(name = "Cheese"), repository.items.value.first())
      assertEquals(otherItem, repository.items.value.last())
    }
  }

  @Test
  fun immediatelyRejectedEditCanBeCancelledWithoutChangingOriginalItem() {
    repository.editFailure = IllegalStateException("Denied")
    show()
    replace(C.Tag.fridge_name_input, "Cheese")
    save()
    assertError(R.string.fridge_save_failed)
    cancel()
    openEdit()
    assertFields("Milk", "3", "Dairy", "Jan 1, 1970")
    compose.onNodeWithTag(C.Tag.fridge_form_error).assertDoesNotExist()
    compose.runOnIdle {
      assertEquals(1, repository.edits.size)
      assertEquals(listOf(item, otherItem), repository.items.value)
    }
  }

  @Test
  fun offlineQueuedEditClosesDialogAndAllowsAnotherEditBeforeConfirmation() {
    val first = CompletableDeferred<Result<Unit>>()
    val second = CompletableDeferred<Result<Unit>>()
    repository.editConfirmation = first
    show()
    replace(C.Tag.fridge_name_input, "Cheese")
    save()
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    openEdit()
    compose.onNodeWithTag(C.Tag.fridge_name_input).assertTextContains("Cheese")
    compose.runOnIdle { repository.editConfirmation = second }
    replace(C.Tag.fridge_name_input, "Yogurt")
    save()
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    compose.onNodeWithText("Yogurt").assertIsDisplayed()
    compose.runOnIdle {
      assertFalse(first.isCompleted)
      assertFalse(second.isCompleted)
      assertEquals(
          listOf(FieldEdit.Changed("Cheese"), FieldEdit.Changed("Yogurt")),
          repository.edits.map { it.second.name })
      assertEquals(item.copy(name = "Yogurt"), repository.items.value.first())
      assertEquals(otherItem, repository.items.value.last())
    }
  }

  @Test
  fun delayedRejectionShowsFeedbackWithoutOverwritingNewerOpenDraft() {
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.editConfirmation = confirmation
    show()
    replace(C.Tag.fridge_name_input, "Cheese")
    save()
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    openEdit()
    replace(C.Tag.fridge_name_input, "Unsaved draft")
    replace(C.Tag.fridge_quantity_input, "5")
    compose.runOnIdle {
      repository.items.value = listOf(item, otherItem)
      confirmation.complete(Result.failure(IllegalStateException("Server denied")))
    }
    assertFields("Unsaved draft", "5", "Dairy", "Jan 1, 1970")
    cancel()
    compose.onNodeWithText("Milk").assertIsDisplayed()
    compose
        .onNodeWithTag(C.Tag.fridge_refusal_notice)
        .assertIsDisplayed()
        .assertTextEquals(compose.activity.getString(R.string.fridge_edit_sync_failed, "Cheese"))
    compose.runOnIdle {
      assertEquals(1, repository.edits.size)
      assertEquals(listOf(item, otherItem), repository.items.value)
    }
  }

  private class EditRepository : ItemRepository {
    override suspend fun readItemFromServer(itemId: String): ItemServerRead =
        ItemServerRead.Failed(UnsupportedOperationException("Not used in this test"))

    val items = MutableStateFlow<List<Item>>(emptyList())
    val edits = mutableListOf<Pair<String, ItemEdit>>()
    var editFailure: Exception? = null
    var editConfirmation: CompletableDeferred<Result<Unit>>? = null

    override suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item> =
        error("Server inventory reads are not used in this test")

    override fun getFridgeItems(householdId: String, userId: String) = items

    override fun addItems(submission: InventorySubmission): ItemWrite =
        error("Batch saves are not used in this test")

    override fun observeSubmission(
        submission: InventorySubmission
    ): kotlinx.coroutines.flow.Flow<InventorySubmissionStatus> =
        error("Submission observation is not used in this test")

    override suspend fun updateItemImageIfAbsent(
        itemId: String,
        expectedName: String,
        image: ItemImage
    ): ItemImageUpdateResult = error("Not used in this test")

    override fun updateItem(itemId: String, edit: ItemEdit): ItemWrite {
      edits += itemId to edit
      editFailure?.let {
        return ItemWrite.Rejected(it)
      }
      items.value =
          items.value.map {
            if (it.id == itemId)
                it.copy(
                    name = edit.name.valueOr(it.name),
                    quantity = edit.quantity.valueOr(it.quantity),
                    category = edit.category.valueOr(it.category),
                    expirationDate = edit.expirationDate.valueOr(it.expirationDate))
            else it
          }
      return ItemWrite.Queued(editConfirmation ?: CompletableDeferred(Result.success(Unit)))
    }

    override fun addItem(item: Item): ItemAdd = error("Editing must never add an item")

    override fun deleteItemQueued(itemId: String) = error("Unexpected deletion")

    override fun setItemStatus(itemId: String, status: ItemStatus) =
        error("Unexpected status change")
  }
}

private fun <T> FieldEdit<T>.valueOr(current: T): T =
    if (this is FieldEdit.Changed) value else current
