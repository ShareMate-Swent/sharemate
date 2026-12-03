// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import coil.compose.AsyncImage
import com.android.sharemate.R
import com.android.sharemate.model.chat.Message
import com.android.sharemate.model.chat.MessageType
import com.android.sharemate.model.incident.IncidentPhotoReference
import com.android.sharemate.ui.theme.Dimens
import com.android.sharemate.ui.theme.ShareMateTheme
import java.text.DateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale

/**
 * A member's round avatar: their [photoUrl] drawn over their initials, which stay visible while the
 * photo loads, when it fails, or when there is none.
 *
 * @param name Display name of the member, used for the initials and the photo description.
 */
@Composable
internal fun ChatAvatar(name: String, photoUrl: String?, modifier: Modifier = Modifier) {
  Box(
      modifier
          .size(ChatLayout.avatarSize)
          .clip(CircleShape)
          .background(MaterialTheme.colorScheme.primaryContainer),
      contentAlignment = Alignment.Center) {
        Text(
            initials(name),
            modifier = Modifier.testTag(ChatTestTags.AVATAR_INITIALS),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer)
        if (photoUrl != null) {
          AsyncImage(
              model = photoUrl,
              contentDescription = stringResource(R.string.chat_avatar_description, name),
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize().testTag(ChatTestTags.AVATAR_PHOTO))
        }
      }
}

/**
 * The screen title, the household's [householdName] and [memberCount], and the avatars of the other
 * members who wrote in the chat.
 *
 * @param avatarName Display name of a participant.
 */
@Composable
internal fun ChatHeader(
    householdName: String,
    memberCount: Int,
    participants: List<ChatParticipant>,
    memberPhotos: Map<String, String>,
    avatarName: (ChatParticipant) -> String,
) {
  Row(
      Modifier.fillMaxWidth().padding(Dimens.spacingM),
      verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(
              stringResource(R.string.chat_title),
              style = MaterialTheme.typography.headlineMedium,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onBackground)
          headerSubtitle(householdName, memberCount)?.let {
            Text(
                it,
                modifier = Modifier.testTag(ChatTestTags.SUBTITLE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        if (participants.isNotEmpty()) {
          Row(
              Modifier.testTag(ChatTestTags.HEADER_AVATARS),
              horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXxs)) {
                participants.forEach { ChatAvatar(avatarName(it), memberPhotos[it.senderId]) }
              }
        }
      }
}

@Composable
private fun headerSubtitle(householdName: String, memberCount: Int): String? {
  val count =
      if (memberCount > 0)
          pluralStringResource(R.plurals.chat_member_count, memberCount, memberCount)
      else null
  val name = householdName.trim().takeIf { it.isNotEmpty() }
  return when {
    name != null && count != null -> stringResource(R.string.chat_header_subtitle, name, count)
    else -> name ?: count
  }
}

/** The empty chat: an icon in an accent circle and an invitation to write. */
@Composable
internal fun EmptyChat(modifier: Modifier = Modifier) {
  Column(
      modifier.testTag(ChatTestTags.EMPTY),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        Box(
            Modifier.size(ChatLayout.emptyIconContainerSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center) {
              Icon(
                  Icons.Outlined.ChatBubbleOutline,
                  contentDescription = null,
                  modifier = Modifier.size(ChatLayout.emptyIconSize),
                  tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        Text(
            stringResource(R.string.chat_empty),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground)
      }
}

/** Centered badge before the first message of [day]: "Today", "Yesterday" or a localized date. */
@Composable
internal fun DaySeparatorLabel(day: LocalDate, today: LocalDate) {
  val label =
      when (day) {
        today -> stringResource(R.string.chat_today)
        today.minusDays(1) -> stringResource(R.string.chat_yesterday)
        else ->
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(Locale.getDefault())
                .format(day)
      }
  Box(
      Modifier.fillMaxWidth().padding(top = Dimens.spacingXs),
      contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.testTag(ChatTestTags.DAY_SEPARATOR),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant) {
              Text(
                  label,
                  modifier =
                      Modifier.padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingXxs),
                  style = MaterialTheme.typography.labelMedium)
            }
      }
}

/**
 * A text message. Own messages are accent bubbles on the right; the others are white bubbles on the
 * left, with the sender's name above the first of a run and their avatar next to the last.
 *
 * @param senderLabel Sender name shown above the bubble, disambiguated if needed.
 * @param avatarName Sender name used for the avatar's initials.
 * @param sending Whether the sending indicator is shown next to the estimated time.
 */
@Composable
internal fun MessageRow(
    item: MessageItem,
    senderLabel: String,
    avatarName: String,
    photoUrl: String?,
    sending: Boolean,
) {
  if (item.own) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
      MessageBubble(item.message, own = true, sending = sending)
    }
    return
  }
  Row(
      Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.Bottom,
      horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        if (item.showAvatar) ChatAvatar(avatarName, photoUrl)
        else Spacer(Modifier.size(ChatLayout.avatarSize))
        Column {
          if (item.showName) {
            Text(
                senderLabel,
                modifier = Modifier.padding(start = Dimens.spacingXxs, bottom = Dimens.spacingXxs),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          MessageBubble(item.message, own = false, sending = sending)
        }
      }
}

@Composable
private fun MessageBubble(message: Message, own: Boolean, sending: Boolean) {
  val contentColor =
      if (own) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
  Surface(
      modifier =
          Modifier.widthIn(max = ChatLayout.bubbleMaxWidth)
              .testTag(if (own) ChatTestTags.OWN_MESSAGE else ChatTestTags.OTHER_MESSAGE),
      shape = RoundedCornerShape(ChatLayout.bubbleCornerRadius),
      color = if (own) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
      contentColor = contentColor) {
        Column(Modifier.padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingXs)) {
          Text(message.text, style = MaterialTheme.typography.bodyMedium)
          MessageTime(
              message,
              sending,
              color = if (own) contentColor else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.align(Alignment.End))
        }
      }
}

/**
 * A fridge activity: a white chip with a green check (eaten) or a red bin (thrown), "**Name** ate
 * Item" and the time. Own activities sit on the right, the others' on the left.
 *
 * @param senderLabel Sender name shown in bold, disambiguated if needed.
 * @param sending Whether the sending indicator is shown next to the estimated time.
 */
@Composable
internal fun ActivityChip(message: Message, own: Boolean, senderLabel: String, sending: Boolean) {
  val isEaten = message.type == MessageType.EATEN
  val status =
      if (isEaten) ShareMateTheme.statusColors.fresh else ShareMateTheme.statusColors.expired
  val text =
      if (isEaten) stringResource(R.string.chat_activity_eaten, senderLabel, message.itemName)
      else stringResource(R.string.chat_activity_thrown, senderLabel, message.itemName)
  val nameStart = text.indexOf(senderLabel)
  val annotated = buildAnnotatedString {
    append(text)
    if (nameStart >= 0) {
      addStyle(SpanStyle(fontWeight = FontWeight.Bold), nameStart, nameStart + senderLabel.length)
    }
  }
  Box(
      Modifier.fillMaxWidth(),
      contentAlignment = if (own) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            modifier =
                Modifier.widthIn(max = ChatLayout.bubbleMaxWidth).testTag(ChatTestTags.ACTIVITY),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface) {
              Row(
                  Modifier.padding(
                      start = Dimens.spacingXxs,
                      end = Dimens.spacingS,
                      top = Dimens.spacingXxs,
                      bottom = Dimens.spacingXxs),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                    Box(
                        Modifier.size(ChatLayout.activityIconContainerSize)
                            .clip(CircleShape)
                            .background(status.container),
                        contentAlignment = Alignment.Center) {
                          Icon(
                              if (isEaten) Icons.Filled.Check else Icons.Filled.Delete,
                              contentDescription = null,
                              modifier = Modifier.size(ChatLayout.activityIconSize),
                              tint = status.content)
                        }
                    Text(
                        annotated,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodySmall)
                    MessageTime(
                        message, sending, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
            }
      }
}

/**
 * An incident: an alert card in the error colours, with an alert icon, the photo, the description,
 * the reporter's name and the time. Own incidents sit on the right, the others' on the left. The
 * photo is requested with [onLoadPhoto] when the card is first shown, and again if the chat dropped
 * it from memory.
 *
 * @param senderLabel Reporter's name, disambiguated if needed.
 * @param photo The photo's loading state, or null when the message has no photo reference.
 * @param sending Whether the sending indicator is shown next to the estimated time.
 */
@Composable
internal fun IncidentCard(
    message: Message,
    own: Boolean,
    senderLabel: String,
    photo: IncidentPhotoLoad?,
    onLoadPhoto: (IncidentPhotoReference) -> Unit,
    sending: Boolean,
) {
  val reference = message.incidentPhoto
  LaunchedEffect(reference, photo) { reference?.let(onLoadPhoto) }
  val colors = MaterialTheme.colorScheme
  Box(
      Modifier.fillMaxWidth(),
      contentAlignment = if (own) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            modifier =
                Modifier.widthIn(max = ChatLayout.bubbleMaxWidth).testTag(ChatTestTags.INCIDENT),
            shape = RoundedCornerShape(ChatLayout.bubbleCornerRadius),
            color = colors.errorContainer,
            contentColor = colors.onErrorContainer,
            border = BorderStroke(Dimens.borderWidth, colors.error)) {
              Column(
                  Modifier.padding(Dimens.spacingS),
                  verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                          Icon(
                              Icons.Outlined.ReportProblem,
                              contentDescription = null,
                              modifier = Modifier.size(Dimens.iconSmall),
                              tint = colors.error)
                          Text(
                              stringResource(R.string.chat_incident_title),
                              style = MaterialTheme.typography.titleSmall,
                              fontWeight = FontWeight.Bold)
                        }
                    IncidentPhoto(photo)
                    Text(message.text, style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                      Text(
                          stringResource(R.string.chat_incident_reporter, senderLabel),
                          modifier = Modifier.weight(1f, fill = false),
                          style = MaterialTheme.typography.labelMedium)
                      MessageTime(
                          message,
                          sending,
                          color = LocalContentColor.current,
                          modifier = Modifier.padding(start = Dimens.spacingXs))
                    }
                  }
            }
      }
}

/** The incident photo, a spinner while it downloads, or a placeholder when it cannot be shown. */
@Composable
private fun IncidentPhoto(photo: IncidentPhotoLoad?) {
  val frame =
      Modifier.fillMaxWidth()
          .height(ChatLayout.incidentPhotoHeight)
          .clip(RoundedCornerShape(Dimens.cornerRadiusS))
          .background(MaterialTheme.colorScheme.surfaceVariant)
  // Bytes that download but do not decode also end on the placeholder.
  var undecodable by remember(photo) { mutableStateOf(false) }
  when {
    photo is IncidentPhotoLoad.Loaded && !undecodable ->
        AsyncImage(
            model = photo.bytes,
            contentDescription = stringResource(R.string.chat_incident_photo),
            contentScale = ContentScale.Crop,
            onError = { undecodable = true },
            modifier = frame.testTag(ChatTestTags.INCIDENT_PHOTO))
    photo == IncidentPhotoLoad.Loading ->
        Box(frame, contentAlignment = Alignment.Center) {
          CircularProgressIndicator(
              modifier = Modifier.size(Dimens.progressSize),
              strokeWidth = Dimens.progressStrokeWidth)
        }
    else ->
        Column(
            frame.testTag(ChatTestTags.INCIDENT_PHOTO_PLACEHOLDER),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
              Icon(
                  Icons.Outlined.BrokenImage,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant)
              Text(
                  stringResource(R.string.chat_incident_photo_unavailable),
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
  }
}

/**
 * The message field and the accent send button, enabled only when [canSend]. A "Report an incident"
 * button comes first when [onReportIncident] is not null.
 */
@Composable
internal fun ChatComposer(
    draft: String,
    canSend: Boolean,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onReportIncident: (() -> Unit)? = null,
) {
  Surface(
      Modifier.fillMaxWidth().padding(Dimens.spacingXs),
      shape = RoundedCornerShape(Dimens.cornerRadiusL),
      color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.padding(end = Dimens.spacingXs),
            verticalAlignment = Alignment.CenterVertically) {
              onReportIncident?.let {
                IconButton(
                    onClick = it, modifier = Modifier.testTag(ChatTestTags.REPORT_INCIDENT)) {
                      Icon(
                          Icons.Outlined.ReportProblem,
                          contentDescription = stringResource(R.string.incident_report_action),
                          tint = MaterialTheme.colorScheme.error)
                    }
              }
              TextField(
                  value = draft,
                  onValueChange = onDraftChange,
                  modifier = Modifier.weight(1f).testTag(ChatTestTags.INPUT),
                  placeholder = { Text(stringResource(R.string.chat_input_placeholder)) },
                  maxLines = ChatLayout.composerMaxLines,
                  colors =
                      TextFieldDefaults.colors(
                          focusedContainerColor = Color.Transparent,
                          unfocusedContainerColor = Color.Transparent,
                          disabledContainerColor = Color.Transparent,
                          focusedIndicatorColor = Color.Transparent,
                          unfocusedIndicatorColor = Color.Transparent,
                          disabledIndicatorColor = Color.Transparent))
              FilledIconButton(
                  onClick = onSend,
                  enabled = canSend,
                  modifier = Modifier.size(ChatLayout.sendButtonSize).testTag(ChatTestTags.SEND),
                  shape = RoundedCornerShape(Dimens.cornerRadiusS)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(R.string.chat_send))
                  }
            }
      }
}

/**
 * The time of [message]. While [sending], a clock icon precedes it: the time is then the local
 * estimate, replaced by the server time once the message is confirmed. While sending, the row is
 * read as one element ("Sending, estimated time 10:42") by accessibility services.
 */
@Composable
private fun MessageTime(
    message: Message,
    sending: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
  val time = message.timestamp?.let(::formatTime)
  if (time == null && !sending) return
  val sendingDescription =
      if (time == null) stringResource(R.string.chat_message_sending)
      else stringResource(R.string.chat_message_sending_at, time)
  Row(
      if (sending) {
        modifier.semantics(mergeDescendants = true) { contentDescription = sendingDescription }
      } else {
        modifier
      },
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXxs)) {
        if (sending) {
          Icon(
              Icons.Outlined.Schedule,
              contentDescription = null,
              modifier = Modifier.size(ChatLayout.sendingIconSize).testTag(ChatTestTags.SENDING),
              tint = color)
        }
        time?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = color) }
      }
}

private fun formatTime(date: Date): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(date)
