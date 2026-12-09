// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.theme.ShareMateTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Deleting rows of the receipt review step by swiping them, and undoing it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class ReviewSwipeDeleteTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val milk = StagedItem("milk", "Milk", 2, 350)
  private val eggs = StagedItem("eggs", "Eggs", 6, 420, includedInExpense = false)
  private val bread = StagedItem("bread", "Bread", 1, 200)
  private lateinit var model: StagingViewModel
  private var enabled by mutableStateOf(true)

  private fun showReview() {
    model =
        StagingViewModel(
            listOf(milk, eggs, bread), PurchaseReview.forUser("a", mapOf("a" to "Alex")))
    compose.setContent {
      ShareMateTheme {
        StagingScreen(
            model,
            onConfirm = {},
            onBack = {},
            actionsEnabled = enabled,
            separateSharingStep = true)
      }
    }
  }

  private fun items() = compose.runOnIdle { model.state.value.items }

  private fun swipeRight(id: String) =
      compose.onNodeWithTag(StagingTestTags.item(id)).performScrollTo().performTouchInput {
        swipeRight()
      }

  /** The row whose accessibility actions include "Delete [name]". */
  private fun rowWithDeleteAction(name: String) =
      compose.onNode(
          SemanticsMatcher("has the Delete $name action") { node ->
            node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any {
              it.label == "Delete $name"
            }
          })

  @Test
  fun swipingARowToTheRightDeletesItAndUndoPutsTheSameItemBackInPlace() {
    showReview()

    swipeRight("eggs")

    assertEquals(listOf(milk, bread), items())
    compose.onNodeWithText("Item deleted").assertExists()
    compose.onNodeWithText("Undo").performClick()
    assertEquals(listOf(milk, eggs, bread), items())
    compose.onNodeWithText("Item deleted").assertDoesNotExist()
  }

  @Test
  fun swipingToTheLeftKeepsTheRow() {
    showReview()

    compose.onNodeWithTag(StagingTestTags.item("eggs")).performScrollTo().performTouchInput {
      swipeLeft()
    }

    assertEquals(listOf(milk, eggs, bread), items())
    compose.onNodeWithText("Item deleted").assertDoesNotExist()
  }

  @Test
  fun aNewDeletionReplacesTheSnackbarAndUndoRestoresOnlyTheLastRow() {
    showReview()

    swipeRight("milk")
    swipeRight("bread")
    compose.onNodeWithText("Undo").performClick()

    assertEquals(listOf(eggs, bread), items())
    compose.onNodeWithText("Item deleted").assertDoesNotExist()
  }

  @Test
  fun talkBackDeletesARowWithItsDeleteAction() {
    showReview()

    compose.runOnIdle {
      rowWithDeleteAction("Eggs")
          .fetchSemanticsNode()
          .config[SemanticsActions.CustomActions]
          .single { it.label == "Delete Eggs" }
          .action()
    }

    assertEquals(listOf(milk, bread), items())
    compose.onNodeWithText("Item deleted").assertExists()
  }

  @Test
  fun rowsCannotBeDeletedWhileEditingIsDisabled() {
    enabled = false
    showReview()

    swipeRight("eggs")

    assertEquals(listOf(milk, eggs, bread), items())
    rowWithDeleteAction("Eggs").assertDoesNotExist()
    compose.onNodeWithText("Item deleted").assertDoesNotExist()
  }

  @Test
  fun undoDoesNothingOnceEditingIsDisabled() {
    showReview()
    swipeRight("eggs")

    // For example, the receipt started saving after the deletion.
    compose.runOnIdle { enabled = false }
    compose.onNodeWithText("Undo").performClick()

    assertEquals(listOf(milk, bread), items())
  }

  @Test
  fun deletionsOutsideTheStagingScreenCannotBeUndone() {
    var deleted: String? = null
    compose.setContent {
      ShareMateTheme {
        StagingContent(
            state = StagingUiState(items = listOf(milk, eggs)),
            onItemClick = {},
            onDeleteItem = { deleted = it },
            onConfirm = {},
            onBack = {},
            compactReview = true)
      }
    }

    swipeRight("milk")

    assertEquals("milk", deleted)
    compose.onNodeWithText("Item deleted").assertDoesNotExist()
  }
}
