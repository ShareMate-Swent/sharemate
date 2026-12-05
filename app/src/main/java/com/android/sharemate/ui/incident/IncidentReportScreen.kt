// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.incident

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.android.sharemate.R
import com.android.sharemate.model.chat.Message
import com.android.sharemate.model.incident.IncidentReportSender
import com.android.sharemate.ui.components.AppBackButton
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.theme.Dimens

/** Stable selectors for the incident report form. */
object IncidentReportTestTags {
  /** Tag for the form container. */
  const val SCREEN = "incident_report_screen"

  /** Tag for the back button closing the form. */
  const val BACK = "incident_report_back"

  /** Tag for the description field. */
  const val DESCRIPTION = "incident_report_description"

  /** Tag for the error shown when the description is too long. */
  const val DESCRIPTION_ERROR = "incident_report_description_error"

  /** Tag for the send button, enabled only when the form is valid and not being sent. */
  const val SEND = "incident_report_send"

  /** Tag for the error shown when sending failed and the report can be sent again. */
  const val SEND_ERROR = "incident_report_send_error"

  /** Tag for the banner explaining that a report cannot be sent while the device is offline. */
  const val OFFLINE = "incident_report_offline"
}

/**
 * The "Report an incident" form opened from the chat: a photo and a description, both required. Its
 * ViewModels are scoped to this navigation entry, so the draft survives rotation and its photo is
 * deleted when the form closes. The form stays open while the report is sent, and keeps the draft
 * with a retry if sending fails.
 *
 * @param sender Sends the report; the photo it receives stays valid until it returns.
 * @param isOnline Whether the device is online, or null while that is not known yet. Offline, the
 *   send button is disabled and a banner explains why; the draft stays editable.
 * @param onBack Called when the user leaves the form. Leaving cancels a report being sent.
 * @param onSent Called once the report is posted, to close the form. It may be called again after a
 *   configuration change, so it must do nothing when the form is already closed.
 */
@Composable
fun IncidentReportRoute(
    sender: IncidentReportSender,
    isOnline: Boolean?,
    onBack: () -> Unit,
    onSent: () -> Unit
) {
  val photoViewModel = incidentPhotoViewModel(INCIDENT_REPORT_PHOTO_KEY)
  val reportViewModel: IncidentReportViewModel =
      viewModel(factory = viewModelFactory { initializer { IncidentReportViewModel(sender) } })
  val photo by photoViewModel.state.collectAsStateWithLifecycle()
  val description by reportViewModel.description.collectAsStateWithLifecycle()
  val status by reportViewModel.status.collectAsStateWithLifecycle()
  LaunchedEffect(status) { if (status == IncidentSendStatus.SENT) onSent() }
  val locked = status.locksDraft
  IncidentReportForm(
      description = description,
      canSend =
          IncidentSendAvailability.canSend(
              !locked && IncidentReportRules.canSend(description, photo), isOnline),
      isOffline = IncidentSendAvailability.isOffline(isOnline),
      status = status,
      onDescriptionChange = reportViewModel::onDescriptionChange,
      onSend = { photo.file?.let(reportViewModel::send) },
      onBack = onBack,
  ) {
    IncidentPhotoAttachment(photoViewModel, enabled = !locked)
  }
}

/**
 * Renders the incident report form from its state.
 *
 * @param description The description as typed.
 * @param canSend Whether the send button is enabled; see [IncidentReportRules.canSend] and
 *   [IncidentSendAvailability.canSend].
 * @param isOffline Whether the device is known to be offline: shows, pinned under the title, the
 *   banner explaining why the report cannot be sent, and hides the send failure message.
 * @param status Where the report is in its sending: locks the description while sending and shows
 *   an error with a retry after a failure.
 * @param onDescriptionChange Called when the description changes.
 * @param onSend Called when the user presses the enabled send button.
 * @param onBack Called when the user presses the back button.
 * @param modifier Modifier applied to the form.
 * @param photo The photo attachment controls.
 */
@Composable
fun IncidentReportForm(
    description: String,
    canSend: Boolean,
    isOffline: Boolean,
    status: IncidentSendStatus,
    onDescriptionChange: (String) -> Unit,
    onSend: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    photo: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Column(
      modifier
          .fillMaxSize()
          .background(colors.background)
          .imePadding()
          .padding(Dimens.spacingM)
          .testTag(IncidentReportTestTags.SCREEN),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically) {
              AppBackButton(
                  onBack = onBack,
                  testTag = IncidentReportTestTags.BACK,
                  contentDescription = stringResource(R.string.incident_report_back))
              Text(
                  stringResource(R.string.incident_report_title),
                  color = colors.onBackground,
                  style = MaterialTheme.typography.headlineMedium)
            }
        // Pinned outside the scrolling body, so it stays visible with the keyboard open.
        if (isOffline) {
          AppBanner(
              message = stringResource(R.string.incident_report_offline),
              tone = AppBannerTone.WARNING,
              testTag = IncidentReportTestTags.OFFLINE)
        }
        IncidentReportBody(
            description = description,
            canSend = canSend,
            isOffline = isOffline,
            status = status,
            onDescriptionChange = onDescriptionChange,
            onSend = onSend,
            modifier = Modifier.weight(1f),
            photo = photo)
      }
}

/**
 * The scrolling part of the incident report form: hint, photo, description, send button and send
 * failure. The title and the offline banner stay pinned above it. Parameters are those of
 * [IncidentReportForm].
 */
@Composable
private fun IncidentReportBody(
    description: String,
    canSend: Boolean,
    isOffline: Boolean,
    status: IncidentSendStatus,
    onDescriptionChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier,
    photo: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val tooLong = IncidentReportRules.isTooLong(description)
  val locked = status.locksDraft
  Column(
      modifier.verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        Text(
            stringResource(R.string.incident_report_hint),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
        photo()
        OutlinedTextField(
            value = description,
            onValueChange = onDescriptionChange,
            enabled = !locked,
            modifier = Modifier.fillMaxWidth().testTag(IncidentReportTestTags.DESCRIPTION),
            label = { Text(stringResource(R.string.incident_report_description)) },
            minLines = IncidentReportLayout.descriptionMinLines,
            isError = tooLong,
            supportingText = {
              val length = Message.normalizeText(description).length
              val max = IncidentReportRules.MAX_DESCRIPTION_LENGTH
              if (tooLong) {
                Text(
                    stringResource(R.string.incident_report_description_too_long, length, max),
                    modifier = Modifier.testTag(IncidentReportTestTags.DESCRIPTION_ERROR))
              } else {
                Text(stringResource(R.string.text_length_counter, length, max))
              }
            })
        Button(
            onClick = onSend,
            enabled = canSend,
            modifier =
                Modifier.fillMaxWidth()
                    .height(Dimens.buttonHeight)
                    .testTag(IncidentReportTestTags.SEND)) {
              Text(
                  stringResource(
                      when (status) {
                        IncidentSendStatus.SENDING -> R.string.incident_report_sending
                        IncidentSendStatus.FAILED -> R.string.incident_report_retry
                        else -> R.string.incident_report_send
                      }))
            }
        // Offline, the banner already explains why nothing can be sent: one message, not two.
        if (status == IncidentSendStatus.FAILED && !isOffline) {
          Text(
              stringResource(R.string.incident_report_send_failed),
              color = colors.error,
              style = MaterialTheme.typography.bodyMedium,
              modifier =
                  Modifier.testTag(IncidentReportTestTags.SEND_ERROR).semantics {
                    liveRegion = LiveRegionMode.Polite
                  })
        }
      }
}

/** Sizes used only by the incident report form; shared sizes come from `Dimens`. */
internal object IncidentReportLayout {
  /** Lines the description field shows before it grows. */
  const val descriptionMinLines = 3
}

/** Key of the photo draft owned by the form's navigation entry. */
internal const val INCIDENT_REPORT_PHOTO_KEY = "incident-report-photo"
