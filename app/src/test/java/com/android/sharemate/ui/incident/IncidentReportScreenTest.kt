// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.incident

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.android.sharemate.R
import com.android.sharemate.model.image.PersonalPhotoFiles
import com.android.sharemate.ui.incident.IncidentReportRules.MAX_DESCRIPTION_LENGTH
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Height of a screen short enough that the form must scroll, as with the keyboard open. */
private val ShortScreenHeight = 220.dp

/** UI tests of the incident report form, alone and with its real photo attachment. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IncidentReportScreenTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private fun string(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

  private fun showForm(
      initial: String = "",
      canSend: Boolean = false,
      status: IncidentSendStatus = IncidentSendStatus.IDLE,
      isOffline: Boolean = false,
  ): Counters {
    val counters = Counters()
    compose.setContent {
      var description by remember { mutableStateOf(initial) }
      IncidentReportForm(
          description = description,
          canSend = canSend,
          isOffline = isOffline,
          status = status,
          onDescriptionChange = { description = it },
          onSend = { counters.sends++ },
          onBack = { counters.backs++ }) {
            Text("photo slot")
          }
    }
    return counters
  }

  @Test
  fun showsTitlePhotoSlotDescriptionAndCounter() {
    showForm()
    compose.onNodeWithText(string(R.string.incident_report_hint)).assertIsDisplayed()
    compose.onNodeWithText("photo slot").assertIsDisplayed()
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).assertIsDisplayed()
    compose
        .onNodeWithText(
            string(R.string.text_length_counter, 0, MAX_DESCRIPTION_LENGTH), useUnmergedTree = true)
        .assertExists()
  }

  @Test
  fun sendButtonFollowsCanSend() {
    showForm(canSend = false)
    compose.onNodeWithTag(IncidentReportTestTags.SEND).assertIsNotEnabled()
  }

  @Test
  fun enabledSendAndBackCallTheirActions() {
    val counters = showForm(initial = "Leak", canSend = true)
    compose.onNodeWithTag(IncidentReportTestTags.SEND).performScrollTo().assertIsEnabled()
    compose.onNodeWithTag(IncidentReportTestTags.SEND).performClick()
    compose.onNodeWithTag(IncidentReportTestTags.BACK).performClick()
    assertEquals(1, counters.sends)
    assertEquals(1, counters.backs)
  }

  @Test
  fun counterCountsTrimmedCharacters() {
    showForm()
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).performTextInput("  Leak  ")
    compose
        .onNodeWithText(
            string(R.string.text_length_counter, 4, MAX_DESCRIPTION_LENGTH), useUnmergedTree = true)
        .assertExists()
    compose
        .onAllNodesWithTag(IncidentReportTestTags.DESCRIPTION_ERROR, useUnmergedTree = true)
        .assertCountEquals(0)
  }

  @Test
  fun tooLongDescriptionShowsAnError() {
    showForm(initial = "a".repeat(MAX_DESCRIPTION_LENGTH + 1))
    compose
        .onNodeWithTag(IncidentReportTestTags.DESCRIPTION_ERROR, useUnmergedTree = true)
        .assertExists()
  }

  @Test
  fun aFailedSendShowsTheErrorAndARetry() {
    showForm(initial = "Leak", canSend = true, status = IncidentSendStatus.FAILED)
    compose.onNodeWithTag(IncidentReportTestTags.SEND_ERROR).performScrollTo().assertIsDisplayed()
    compose.onNodeWithText(string(R.string.incident_report_retry)).assertExists()
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).assertIsEnabled()
  }

  @Test
  fun routeCannotSendWithoutAPhoto() {
    compose.setContent {
      IncidentReportRoute(FakeIncidentReportSender(), isOnline = true, onBack = {}, onSent = {})
    }
    compose.onNodeWithTag(IncidentPhotoTags.SELECT).assertIsDisplayed()
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).performTextInput("Leak")
    compose.onNodeWithTag(IncidentReportTestTags.SEND).assertIsNotEnabled()
  }

  @Test
  fun routeSendsOnceKeepsThePhotoWhileSendingAndClosesWhenSent() {
    val photo = File(compose.activity.cacheDir, "incident.jpg").apply { writeText("jpeg") }
    val photoViewModel = attachedPhoto(photo)
    val sender = FakeIncidentReportSender()
    var sent = 0
    compose.setContent {
      IncidentReportRoute(sender, isOnline = true, onBack = {}, onSent = { sent++ })
    }
    val send = compose.onNodeWithTag(IncidentReportTestTags.SEND)
    send.performScrollTo().assertIsNotEnabled()
    compose
        .onNodeWithTag(IncidentReportTestTags.DESCRIPTION)
        .performTextReplacement("  Leak under the sink ")
    send.performScrollTo().assertIsEnabled().performClick()

    send.assertIsNotEnabled()
    compose.onNodeWithText(string(R.string.incident_report_sending)).assertExists()
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).assertIsNotEnabled()
    compose.onNodeWithTag(IncidentPhotoTags.REMOVE).assertIsNotEnabled()
    compose.onNodeWithTag(IncidentPhotoTags.SELECT).assertIsNotEnabled()
    assertEquals(listOf("Leak under the sink" to photo), sender.calls)
    assertEquals(0, sent)

    sender.pending.complete(true)
    compose.waitForIdle()
    assertEquals(1, sent)
    assertEquals(1, sender.calls.size)
    assertSame(photo, photoViewModel.state.value.file)
  }

  @Test
  fun routeBackLeavesWithoutSending() {
    var backs = 0
    val sender = FakeIncidentReportSender()
    compose.setContent {
      IncidentReportRoute(sender, isOnline = true, onBack = { backs++ }, onSent = {})
    }
    compose.onNodeWithTag(IncidentReportTestTags.BACK).performClick()
    assertEquals(1, backs)
    assertTrue(sender.calls.isEmpty())
  }

  @Test
  fun offlineBannerIsShownOnlyWhenOffline() {
    showForm(isOffline = true)
    compose.onNodeWithTag(IncidentReportTestTags.OFFLINE).assertIsDisplayed()
    compose.onNodeWithText(string(R.string.incident_report_offline)).assertExists()
  }

  @Test
  fun offlineBannerIsHiddenWhenOnline() {
    showForm(isOffline = false)
    compose.onAllNodesWithTag(IncidentReportTestTags.OFFLINE).assertCountEquals(0)
  }

  @Test
  fun offlineBannerIsAboveTheSendButton() {
    showForm(isOffline = true)
    val banner = compose.onNodeWithTag(IncidentReportTestTags.OFFLINE).fetchSemanticsNode()
    val send = compose.onNodeWithTag(IncidentReportTestTags.SEND).fetchSemanticsNode()
    assertTrue(banner.boundsInRoot.bottom <= send.boundsInRoot.top)
  }

  @Test
  fun offlineBannerStaysVisibleOnAShortScreenWithoutScrolling() {
    compose.setContent {
      // A short container stands for the screen with the keyboard open.
      Box(Modifier.height(ShortScreenHeight)) {
        IncidentReportForm(
            description = "",
            canSend = false,
            isOffline = true,
            status = IncidentSendStatus.IDLE,
            onDescriptionChange = {},
            onSend = {},
            onBack = {}) {
              Text("photo slot")
            }
      }
    }
    compose.onNodeWithTag(IncidentReportTestTags.OFFLINE).assertIsDisplayed()
    compose.onNodeWithTag(IncidentReportTestTags.SEND).assertIsNotDisplayed()
  }

  @Test
  fun offlineAfterAFailedSendShowsOnlyTheBanner() {
    showForm(initial = "Leak", isOffline = true, status = IncidentSendStatus.FAILED)
    compose.onNodeWithTag(IncidentReportTestTags.OFFLINE).assertExists()
    compose.onAllNodesWithTag(IncidentReportTestTags.SEND_ERROR).assertCountEquals(0)
  }

  @Test
  fun onlineAfterAFailedSendShowsTheFailureMessageAndNoBanner() {
    showForm(initial = "Leak", isOffline = false, status = IncidentSendStatus.FAILED)
    compose.onNodeWithTag(IncidentReportTestTags.SEND_ERROR).assertExists()
    compose.onAllNodesWithTag(IncidentReportTestTags.OFFLINE).assertCountEquals(0)
  }

  @Test
  fun offlineFormKeepsTheDescriptionEditable() {
    showForm(isOffline = true)
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).assertIsEnabled()
  }

  /** A valid draft (a confirmed photo and a description) shown with the connectivity [online]. */
  private fun showRouteWithValidDraft(online: State<Boolean?>) {
    val photo = File(compose.activity.cacheDir, "incident.jpg").apply { writeText("jpeg") }
    attachedPhoto(photo)
    compose.setContent {
      IncidentReportRoute(
          FakeIncidentReportSender(), isOnline = online.value, onBack = {}, onSent = {})
    }
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).performTextReplacement("Leak")
  }

  @Test
  fun routeOfflineDisablesSendAndShowsBannerButKeepsTheDraftEditable() {
    showRouteWithValidDraft(mutableStateOf<Boolean?>(false))
    compose.onNodeWithTag(IncidentReportTestTags.SEND).performScrollTo().assertIsNotEnabled()
    compose.onNodeWithTag(IncidentReportTestTags.OFFLINE).assertExists()
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).assertIsEnabled()
    compose.onNodeWithTag(IncidentPhotoTags.REMOVE).assertIsEnabled()
    compose.onNodeWithTag(IncidentPhotoTags.SELECT).assertIsEnabled()
  }

  @Test
  fun routeOnlineEnablesSendAndHidesBanner() {
    showRouteWithValidDraft(mutableStateOf<Boolean?>(true))
    compose.onNodeWithTag(IncidentReportTestTags.SEND).performScrollTo().assertIsEnabled()
    compose.onAllNodesWithTag(IncidentReportTestTags.OFFLINE).assertCountEquals(0)
  }

  @Test
  fun routeUnknownConnectivityEnablesSend() {
    showRouteWithValidDraft(mutableStateOf<Boolean?>(null))
    compose.onNodeWithTag(IncidentReportTestTags.SEND).performScrollTo().assertIsEnabled()
    compose.onAllNodesWithTag(IncidentReportTestTags.OFFLINE).assertCountEquals(0)
  }

  @Test
  fun routeEnablesSendAgainWhenTheConnectionReturnsAndKeepsTheDraft() {
    val online = mutableStateOf<Boolean?>(false)
    showRouteWithValidDraft(online)
    val send = compose.onNodeWithTag(IncidentReportTestTags.SEND)
    send.performScrollTo().assertIsNotEnabled()
    online.value = true
    compose.waitForIdle()
    send.performScrollTo().assertIsEnabled()
    compose.onAllNodesWithTag(IncidentReportTestTags.OFFLINE).assertCountEquals(0)
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).assertTextContains("Leak")
  }

  @Test
  fun routeOnlineKeepsSendDisabledForAnInvalidForm() {
    compose.setContent {
      IncidentReportRoute(FakeIncidentReportSender(), isOnline = true, onBack = {}, onSent = {})
    }
    compose.onNodeWithTag(IncidentReportTestTags.SEND).performScrollTo().assertIsNotEnabled()
  }

  @Test
  fun routeFailedSendStaysRetryableOnlineAndBlockedOffline() {
    val photo = File(compose.activity.cacheDir, "incident.jpg").apply { writeText("jpeg") }
    attachedPhoto(photo)
    val sender = FakeIncidentReportSender()
    val online = mutableStateOf<Boolean?>(true)
    compose.setContent {
      IncidentReportRoute(sender, isOnline = online.value, onBack = {}, onSent = {})
    }
    compose.onNodeWithTag(IncidentReportTestTags.DESCRIPTION).performTextReplacement("Leak")
    compose.onNodeWithTag(IncidentReportTestTags.SEND).performScrollTo().performClick()
    sender.pending.complete(false)
    compose.waitForIdle()
    compose.onNodeWithTag(IncidentReportTestTags.SEND_ERROR).performScrollTo().assertIsDisplayed()
    compose.onNodeWithTag(IncidentReportTestTags.SEND).performScrollTo().assertIsEnabled()
    online.value = false
    compose.waitForIdle()
    compose.onNodeWithTag(IncidentReportTestTags.SEND).performScrollTo().assertIsNotEnabled()
    compose.onNodeWithTag(IncidentReportTestTags.OFFLINE).assertExists()
    compose.onAllNodesWithTag(IncidentReportTestTags.SEND_ERROR).assertCountEquals(0)
  }

  /** Registers the form's photo draft under its key with [photo] already confirmed. */
  private fun attachedPhoto(photo: File): IncidentPhotoViewModel {
    val files =
        object : PersonalPhotoFiles {
          override suspend fun copy(uri: String, fromCamera: Boolean) = photo

          override suspend fun delete(file: File) = Unit
        }
    val viewModel =
        ViewModelProvider(
            compose.activity, viewModelFactory { initializer { IncidentPhotoViewModel(files) } })[
            INCIDENT_REPORT_PHOTO_KEY, IncidentPhotoViewModel::class.java]
    runBlocking { viewModel.selectAndWait("content://photo", fromCamera = false) }
    return viewModel
  }

  private class Counters {
    var sends = 0
    var backs = 0
  }
}
