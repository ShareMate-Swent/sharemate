// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.chat

import android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
import android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.sharemate.R
import com.android.sharemate.model.chat.Message
import com.android.sharemate.model.chat.MessageType
import com.android.sharemate.model.incident.IncidentPhotoReference
import com.android.sharemate.ui.PendingIndicators
import com.android.sharemate.ui.photo.findActivity
import com.android.sharemate.ui.theme.Dimens
import java.time.ZonedDateTime
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Semantic test tags for the chat screen and its messages. */
object ChatTestTags {
  /** Tag for the chat screen container. */
  const val SCREEN = "chat_screen"

  /** Tag for the household name and member count under the title. */
  const val SUBTITLE = "chat_subtitle"

  /** Tag for the row of member avatars in the header. */
  const val HEADER_AVATARS = "chat_header_avatars"

  /** Tag for the scrollable message list. */
  const val LIST = "chat_list"

  /** Tag for the empty-chat message. */
  const val EMPTY = "chat_empty"

  /** Tag for the initial loading indicator. */
  const val LOADING = "chat_loading"

  /** Tag for chat errors. */
  const val ERROR = "chat_error"

  /** Tag for the message composer. */
  const val INPUT = "chat_input"

  /** Tag for the send button. */
  const val SEND = "chat_send"

  /** Tag for the button opening the "Report an incident" form. */
  const val REPORT_INCIDENT = "chat_report_incident"

  /** Tag for messages sent by the current user. */
  const val OWN_MESSAGE = "chat_message_own"

  /** Tag for messages sent by another household member. */
  const val OTHER_MESSAGE = "chat_message_other"

  /** Tag for the sending indicator of a message not yet confirmed by the server. */
  const val SENDING = "chat_message_sending"

  /** Tag for fridge activity badges. */
  const val ACTIVITY = "chat_activity"

  /** Tag for an incident alert card. */
  const val INCIDENT = "chat_incident"

  /** Tag for the photo of an incident card, once downloaded. */
  const val INCIDENT_PHOTO = "chat_incident_photo"

  /** Tag for the placeholder shown when an incident photo cannot be loaded. */
  const val INCIDENT_PHOTO_PLACEHOLDER = "chat_incident_photo_placeholder"

  /** Tag for the label before the first message of a day. */
  const val DAY_SEPARATOR = "chat_day_separator"

  /** Tag for a member's profile photo in an avatar. */
  const val AVATAR_PHOTO = "chat_avatar_photo"

  /** Tag for a member's initials in an avatar. */
  const val AVATAR_INITIALS = "chat_avatar_initials"
}

/**
 * Displays the household chat and forwards user actions to [viewModel].
 *
 * @param viewModel Provides the chat state and actions.
 * @param modifier Modifier applied to the screen.
 * @param householdName Name of the household, shown under the title.
 * @param memberCount Number of household members, shown under the title when positive.
 * @param onReportIncident Opens the "Report an incident" form; null hides its button.
 */
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    modifier: Modifier = Modifier,
    householdName: String = "",
    memberCount: Int = 0,
    onReportIncident: (() -> Unit)? = null,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  LifecycleResumeEffect(viewModel) {
    val stopObserving = viewModel.observeSendFailures()
    onPauseOrDispose { stopObserving() }
  }
  ChatContent(
      state = state,
      currentUserId = viewModel.userId,
      onDraftChange = viewModel::onDraftChange,
      onSend = viewModel::send,
      modifier = modifier,
      householdName = householdName,
      memberCount = memberCount,
      onReportIncident = onReportIncident,
      onLoadIncidentPhoto = viewModel::loadIncidentPhoto,
      pendingIndicators = viewModel.pendingIndicators)
}

/**
 * Renders the chat screen from [state].
 *
 * @param state Current chat content and composer state.
 * @param currentUserId UID used to identify messages sent by the current user.
 * @param onDraftChange Called when the composer text changes.
 * @param onSend Called when the user requests to send a message.
 * @param modifier Modifier applied to the screen.
 * @param householdName Name of the household, shown under the title.
 * @param memberCount Number of household members, shown under the title when positive.
 * @param clock Current local date and time zone; read again when the date or the zone changes.
 * @param onReportIncident Opens the "Report an incident" form; null hides its button.
 * @param onLoadIncidentPhoto Called when an incident card with a photo is first shown, to download
 *   it into [ChatUiState.incidentPhotos].
 * @param pendingIndicators Sending indicators of the messages not yet confirmed; null shows none.
 */
@Composable
fun ChatContent(
    state: ChatUiState,
    currentUserId: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    householdName: String = "",
    memberCount: Int = 0,
    clock: () -> ZonedDateTime = { ZonedDateTime.now() },
    onReportIncident: (() -> Unit)? = null,
    onLoadIncidentPhoto: (IncidentPhotoReference) -> Unit = {},
    pendingIndicators: PendingIndicators? = null,
) {
  ResizeWindowForKeyboard()
  val defaultName = stringResource(R.string.chat_default_sender_name)
  val resources = LocalContext.current.resources
  val configuration = LocalConfiguration.current
  val disambiguators =
      remember(state.messages, defaultName, configuration) {
        senderDisambiguators(state.messages, defaultName) { name, number ->
          resources.getString(R.string.chat_sender_identity, name, number)
        }
      }
  val participants =
      remember(state.messages, currentUserId) { headerParticipants(state.messages, currentUserId) }
  Column(modifier.fillMaxSize().testTag(ChatTestTags.SCREEN)) {
    ChatHeader(
        householdName = householdName,
        memberCount = memberCount,
        participants = participants,
        memberPhotos = state.memberPhotos,
    ) {
      displaySenderName(it.senderName, defaultName)
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
      when {
        state.isLoading ->
            CircularProgressIndicator(
                Modifier.align(Alignment.Center).testTag(ChatTestTags.LOADING))
        state.messages.isEmpty() && state.error == ChatError.LOAD_FAILED -> Unit
        state.messages.isEmpty() -> EmptyChat(Modifier.align(Alignment.Center))
        else ->
            MessageList(
                messages = state.messages,
                currentUserId = currentUserId,
                memberPhotos = state.memberPhotos,
                incidentPhotos = state.incidentPhotos,
                onLoadIncidentPhoto = onLoadIncidentPhoto,
                defaultName = defaultName,
                disambiguators = disambiguators,
                clock = clock,
                pendingIndicators = pendingIndicators)
      }
    }
    val errors =
        listOfNotNull(
            R.string.chat_load_error.takeIf { state.error == ChatError.LOAD_FAILED },
            R.string.chat_send_error.takeIf {
              state.error == ChatError.SEND_FAILED || state.hasRejectedSend
            })
    if (errors.isNotEmpty()) {
      Text(
          text = errors.map { stringResource(it) }.joinToString("\n"),
          modifier = Modifier.padding(horizontal = Dimens.spacingM).testTag(ChatTestTags.ERROR),
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodySmall)
    }
    ChatComposer(
        draft = state.draft,
        canSend = state.canSend,
        onDraftChange = onDraftChange,
        onSend = onSend,
        onReportIncident = onReportIncident)
  }
}

/**
 * Makes the window resize instead of pan while the chat is shown, so opening the keyboard shrinks
 * the message list rather than pushing the whole screen (and messages that would still fit) up out
 * of view. The previous soft input mode is restored when the chat leaves composition.
 */
@Composable
private fun ResizeWindowForKeyboard() {
  val window = (LocalContext.current.findActivity() ?: return).window
  DisposableEffect(window) {
    val previous = window.attributes.softInputMode
    window.setSoftInputMode(withAdjustResize(previous))
    // Restore through the attributes: setSoftInputMode(0) leaves the attribute unchanged, so an
    // activity that started unspecified would keep adjustResize on its other screens.
    onDispose { window.attributes = window.attributes.apply { softInputMode = previous } }
  }
}

/** Returns [softInputMode] with its adjust flags replaced by `SOFT_INPUT_ADJUST_RESIZE`. */
internal fun withAdjustResize(softInputMode: Int): Int =
    (softInputMode and SOFT_INPUT_MASK_ADJUST.inv()) or SOFT_INPUT_ADJUST_RESIZE

/** Visible sending ids when the chat has no [PendingIndicators]. */
private val noPendingIds: StateFlow<Set<String>> = MutableStateFlow(emptySet())

/** Shows [messages], which is never empty: [ChatContent] shows the empty state instead. */
@Composable
private fun MessageList(
    messages: List<Message>,
    currentUserId: String,
    memberPhotos: Map<String, String>,
    incidentPhotos: Map<String, IncidentPhotoLoad>,
    onLoadIncidentPhoto: (IncidentPhotoReference) -> Unit,
    defaultName: String,
    disambiguators: Map<String, Int>,
    clock: () -> ZonedDateTime,
    pendingIndicators: PendingIndicators?,
) {
  val listState = rememberLazyListState()
  val sendingIds by (pendingIndicators?.visibleIds ?: noPendingIds).collectAsStateWithLifecycle()
  val (today, zone) = rememberChatDay(clock)
  val items =
      remember(messages, currentUserId, today, zone) {
        buildChatItems(messages, currentUserId, today, zone)
      }
  // Re-pin to the latest item when the viewport resizes (e.g. keyboard opens or closes).
  // The list clamps the scroll, so messages that fit above the keyboard stay where they are.
  // The height comes from onSizeChanged rather than layoutInfo, which changes after every
  // layout and would recompose forever if read here.
  var viewportHeight by remember { mutableIntStateOf(0) }
  LaunchedEffect(messages.last().id, items.size, viewportHeight) {
    listState.scrollToItem(items.lastIndex)
  }
  LazyColumn(
      modifier =
          Modifier.fillMaxSize()
              .onSizeChanged { viewportHeight = it.height }
              .testTag(ChatTestTags.LIST),
      state = listState,
      contentPadding = PaddingValues(horizontal = Dimens.spacingS),
      verticalArrangement = Arrangement.spacedBy(ChatLayout.messageSpacing)) {
        items(items, key = { it.key }) { item ->
          when (item) {
            is DaySeparator -> DaySeparatorLabel(item.day, today)
            is MessageItem -> {
              val message = item.message
              // The delay of the sending indicator only runs while the row is on screen.
              DisposableEffect(pendingIndicators, message.id) {
                pendingIndicators?.observe(message.id)
                onDispose { pendingIndicators?.unobserve(message.id) }
              }
              val sending = message.id in sendingIds
              val name = displaySenderName(message.senderName, defaultName)
              val label = chatSenderLabel(name, disambiguators[message.senderId])
              when {
                message.isBubble ->
                    MessageRow(item, label, name, memberPhotos[message.senderId], sending)
                message.type == MessageType.INCIDENT ->
                    IncidentCard(
                        message,
                        item.own,
                        label,
                        photo =
                            message.incidentPhoto?.let {
                              incidentPhotos[it.path] ?: IncidentPhotoLoad.Loading
                            },
                        onLoadPhoto = onLoadIncidentPhoto,
                        sending = sending)
                else -> ActivityChip(message, item.own, label, sending)
              }
            }
          }
        }
      }
}

@Composable
private fun chatSenderLabel(senderName: String, disambiguator: Int?): String =
    if (disambiguator == null) senderName
    else stringResource(R.string.chat_sender_identity, senderName, disambiguator)

private fun displaySenderName(name: String, defaultName: String): String =
    name.trim().takeIf { it.isNotEmpty() && '@' !in it } ?: defaultName

internal fun senderDisambiguators(
    messages: List<Message>,
    defaultName: String,
    formatLabel: (String, Int) -> String
): Map<String, Int> {
  val senderNumbers =
      messages.map { it.senderId }.distinct().withIndex().associate { it.value to it.index + 1 }
  val ambiguousSenders = mutableSetOf<String>()
  do {
    val labels =
        messages.groupBy { message ->
          val name = displaySenderName(message.senderName, defaultName)
          val label =
              if (message.senderId in ambiguousSenders)
                  formatLabel(name, senderNumbers.getValue(message.senderId))
              else name
          label.lowercase(Locale.ROOT)
        }
    val previousSize = ambiguousSenders.size
    labels.values
        .filter { group -> group.map { it.senderId }.distinct().size > 1 }
        .forEach { group -> ambiguousSenders.addAll(group.map { it.senderId }) }
  } while (ambiguousSenders.size > previousSize)
  return senderNumbers.filterKeys { it in ambiguousSenders }
}
