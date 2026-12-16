// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.incident

import com.android.sharemate.ui.incident.IncidentReportRules.MAX_DESCRIPTION_LENGTH
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Validation and sending of the incident report form, including the length boundaries. */
@OptIn(ExperimentalCoroutinesApi::class)
class IncidentReportViewModelTest {
  private val photo = IncidentPhotoState(file = File("incident.jpg"))
  private val dispatcher = StandardTestDispatcher()
  private val sender = FakeIncidentReportSender()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun emptyOrBlankDescriptionIsInvalid() {
    assertFalse(IncidentReportRules.isValidDescription(""))
    assertFalse(IncidentReportRules.isValidDescription("   \n\t "))
  }

  @Test
  fun oneCharacterDescriptionIsValid() {
    assertTrue(IncidentReportRules.isValidDescription("a"))
  }

  @Test
  fun descriptionAtTheLimitIsValidAndOneMoreIsNot() {
    val atLimit = "a".repeat(MAX_DESCRIPTION_LENGTH)
    assertTrue(IncidentReportRules.isValidDescription(atLimit))
    assertFalse(IncidentReportRules.isTooLong(atLimit))
    val overLimit = "a".repeat(MAX_DESCRIPTION_LENGTH + 1)
    assertFalse(IncidentReportRules.isValidDescription(overLimit))
    assertTrue(IncidentReportRules.isTooLong(overLimit))
  }

  @Test
  fun surroundingSpacesDoNotCountTowardsTheLimit() {
    val padded = "  " + "a".repeat(MAX_DESCRIPTION_LENGTH) + "  "
    assertTrue(IncidentReportRules.isValidDescription(padded))
    assertFalse(IncidentReportRules.isTooLong(padded))
  }

  @Test
  fun canSendOnlyWithAPhotoAndAValidDescription() {
    assertTrue(IncidentReportRules.canSend("Leak under the sink", photo))
    assertFalse(IncidentReportRules.canSend("Leak under the sink", IncidentPhotoState()))
    assertFalse(IncidentReportRules.canSend(" ", photo))
    assertFalse(IncidentReportRules.canSend("a".repeat(MAX_DESCRIPTION_LENGTH + 1), photo))
  }

  @Test
  fun cannotSendWhileThePhotoIsBeingReplaced() {
    assertFalse(IncidentReportRules.canSend("Leak", photo.copy(importing = true)))
  }

  @Test
  fun viewModelKeepsTheDescriptionAsTyped() {
    val viewModel = IncidentReportViewModel(sender)
    assertEquals("", viewModel.description.value)
    viewModel.onDescriptionChange("  Broken window ")
    assertEquals("  Broken window ", viewModel.description.value)
  }

  @Test
  fun aHugePasteIsCutButAnOverflowStillShowsAsTooLong() {
    val viewModel = IncidentReportViewModel(sender)
    val atInputLimit = "a".repeat(IncidentReportRules.MAX_DESCRIPTION_INPUT_LENGTH)

    viewModel.onDescriptionChange(atInputLimit)
    assertEquals(atInputLimit, viewModel.description.value)

    viewModel.onDescriptionChange(atInputLimit + "a")
    assertEquals(atInputLimit, viewModel.description.value)

    viewModel.onDescriptionChange("a".repeat(MAX_DESCRIPTION_LENGTH + 1))
    assertEquals(MAX_DESCRIPTION_LENGTH + 1, viewModel.description.value.length)
    assertTrue(IncidentReportRules.isTooLong(viewModel.description.value))
  }

  @Test
  fun theCutNeverSplitsAnEmoji() {
    val viewModel = IncidentReportViewModel(sender)

    viewModel.onDescriptionChange("😀".repeat(IncidentReportRules.MAX_DESCRIPTION_INPUT_LENGTH + 1))

    assertEquals(
        "😀".repeat(IncidentReportRules.MAX_DESCRIPTION_INPUT_LENGTH), viewModel.description.value)
  }

  @Test
  fun sendsTheTrimmedDescriptionAndThePhotoOnce() =
      runTest(dispatcher) {
        val viewModel = typed("  Leak under the sink ")
        viewModel.send(photo.file!!)
        assertEquals(IncidentSendStatus.SENDING, viewModel.status.value)

        complete(true)

        assertEquals(listOf("Leak under the sink" to photo.file), sender.calls)
        assertEquals(IncidentSendStatus.SENT, viewModel.status.value)
      }

  @Test
  fun aDoubleTapWhileSendingSendsOnlyOnce() =
      runTest(dispatcher) {
        val viewModel = typed("Leak")
        viewModel.send(photo.file!!)
        runCurrent()
        viewModel.send(photo.file!!)
        runCurrent()

        assertEquals(1, sender.calls.size)
        complete(true)
        viewModel.send(photo.file!!)
        runCurrent()
        assertEquals(1, sender.calls.size)
      }

  @Test
  fun aFailureKeepsTheDraftAndTheRetrySendsAgain() =
      runTest(dispatcher) {
        val viewModel = typed("Leak")
        viewModel.send(photo.file!!)
        complete(false)
        assertEquals(IncidentSendStatus.FAILED, viewModel.status.value)
        assertEquals("Leak", viewModel.description.value)

        viewModel.send(photo.file!!)
        complete(true)

        assertEquals(2, sender.calls.size)
        assertEquals(IncidentSendStatus.SENT, viewModel.status.value)
      }

  @Test
  fun anExceptionFromTheSenderIsShownAsAFailure() =
      runTest(dispatcher) {
        val viewModel = typed("Leak")
        viewModel.send(photo.file!!)
        fail(IOException("offline"))

        assertEquals(IncidentSendStatus.FAILED, viewModel.status.value)
      }

  @Test
  fun anInvalidDescriptionIsNotSent() =
      runTest(dispatcher) {
        val viewModel = typed("   ")
        viewModel.send(photo.file!!)
        runCurrent()

        assertTrue(sender.calls.isEmpty())
        assertEquals(IncidentSendStatus.IDLE, viewModel.status.value)
      }

  @Test
  fun theDescriptionCannotChangeWhileSending() =
      runTest(dispatcher) {
        val viewModel = typed("Leak")
        viewModel.send(photo.file!!)
        viewModel.onDescriptionChange("Something else")

        assertEquals("Leak", viewModel.description.value)
        complete(false)
        viewModel.onDescriptionChange("Leak again")
        assertEquals("Leak again", viewModel.description.value)
      }

  private fun typed(text: String) =
      IncidentReportViewModel(sender).also { it.onDescriptionChange(text) }

  /** Finishes the pending send with [block], letting the ViewModel react before and after. */
  private fun TestScope.finish(block: CompletableDeferred<Boolean>.() -> Unit) {
    runCurrent()
    sender.pending.block()
    runCurrent()
    sender.pending = CompletableDeferred()
  }

  private fun TestScope.complete(result: Boolean) = finish { complete(result) }

  private fun TestScope.fail(error: Exception) = finish { completeExceptionally(error) }
}
