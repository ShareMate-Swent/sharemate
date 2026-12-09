// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.android.sharemate.R
import com.android.sharemate.model.auth.SignInProvider
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.sync.isOnline
import com.android.sharemate.ui.components.AppBackHeader
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppListRow
import com.android.sharemate.ui.components.AppSecondaryButton
import com.android.sharemate.ui.components.AppTag
import com.android.sharemate.ui.components.ComponentLayout
import com.android.sharemate.ui.components.ScrollingColumn
import com.android.sharemate.ui.components.SingleLineText
import com.android.sharemate.ui.household.CopyInviteCodeButton
import com.android.sharemate.ui.household.LeaveHouseholdError
import com.android.sharemate.ui.household.LeaveHouseholdUiState
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.profile.ProfileAvatar
import com.android.sharemate.ui.sync.LocalSyncStatus
import com.android.sharemate.ui.theme.Dimens

/** Test tags used by [SettingsScreen]. */
object SettingsTestTags {
  /** Returns from Settings to the fridge. */
  const val BACK = "settings_back"
  const val PROFILE_PHOTO = "settings_profile_photo"
  const val PROFILE_PLACEHOLDER = "settings_profile_placeholder"
  const val PROFILE_NAME = "settings_profile_name"
  const val PROFILE_EMAIL = "settings_profile_email"

  /** Opens the Edit profile page, where the pseudo and the profile photo are changed. */
  const val EDIT_PROFILE = "settings_edit_profile"
  const val ACCOUNT_CARD = "settings_account_card"
  const val ACCOUNT_TITLE = "settings_account_title"
  const val ACCOUNT_STATUS = "settings_account_status"
  const val SWITCH_GOOGLE_ACCOUNT = "settings_switch_google_account"
  const val SWITCH_LOADING = "settings_switch_loading"
  const val ACCOUNT_ERROR = "settings_account_error"
  const val HOUSEHOLD_CARD = "settings_household_card"
  const val HOUSEHOLD_NAME = "settings_household_name"
  const val HOUSEHOLD_MEMBERS = "settings_household_members"
  const val SHOW_MEMBERS = "settings_show_members"
  const val INVITE_CODE = "settings_invite_code"
  const val COPY_INVITE_CODE = "settings_copy_invite_code"
  const val LEAVE_HOUSEHOLD = "settings_leave_household"
  const val SIGN_OUT = "settings_sign_out"
  const val LEAVE_DIALOG = "settings_leave_dialog"
  const val LEAVE_CONFIRM = "settings_leave_confirm"
  const val LEAVE_CANCEL = "settings_leave_cancel"
  const val LEAVE_LOADING = "settings_leave_loading"
  const val LEAVE_ERROR = "settings_leave_error"

  /**
   * Says that leaving a shared household needs a connection. Shown under the Leave household row
   * and in the leave confirmation while the device is offline.
   */
  const val LEAVE_OFFLINE = "settings_leave_offline"
}

/**
 * Settings of the signed-in user: their profile, their account and their household.
 *
 * @param state Profile, account and household shown on the screen.
 * @param leaveState State of the leave confirmation. For a private household, leaving deletes it
 *   and everything in it, and the confirmation says so.
 * @param onLeaveHousehold Requests to leave the current household. Leaving a shared household needs
 *   the server, so while the device is offline ([LocalSyncStatus]) the row and the confirm button
 *   are disabled and a text says why; Cancel stays usable. A state that is not known yet counts as
 *   online and the failure message of the attempt stays the safety net.
 * @param onCancelLeave Closes the leave confirmation.
 * @param onConfirmLeave Confirms the requested household departure (or deletion).
 * @param onLeft Called once after the user has left the household.
 * @param onShowMembers Opens the household members list.
 * @param onSwitchGoogleAccount Opens the Google account picker; shown only for Google accounts.
 * @param onSignOut Signs out the current user.
 * @param onBack Leaves Settings from the back arrow, the only way back since it has no bottom bar.
 * @param onOpenNotificationSettings Opens the notification settings.
 * @param onEditProfile Opens the Edit profile page, where the pseudo and the profile photo are
 *   changed.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    leaveState: LeaveHouseholdUiState,
    onLeaveHousehold: () -> Unit,
    onCancelLeave: () -> Unit,
    onConfirmLeave: () -> Unit,
    onLeft: () -> Unit,
    onShowMembers: () -> Unit,
    onSwitchGoogleAccount: () -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit,
    onOpenNotificationSettings: () -> Unit = {},
    onEditProfile: () -> Unit,
) {
  LaunchedEffect(leaveState.left) { if (leaveState.left) onLeft() }
  // Deleting a private household has its own path and is not blocked here.
  val leaveNeedsConnection =
      !LocalSyncStatus.current.isOnline && state.fridgeType != FridgeType.PRIVATE
  Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
    Column(
        modifier =
            Modifier.fillMaxSize()
                .padding(
                    horizontal = Dimens.screenHorizontalPadding,
                    vertical = Dimens.screenVerticalPadding),
    ) {
      ScrollingColumn(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        AppBackHeader(
            title = stringResource(R.string.settings_title),
            onBack = onBack,
            backTestTag = SettingsTestTags.BACK,
            backContentDescription = stringResource(R.string.settings_back),
            titleModifier = Modifier.testTag(NavigationTestTags.PAGE_CONTENT),
        )
        ProfileCard(state, onEditProfile)
        AccountCard(state, onSwitchGoogleAccount, onSignOut)
        HouseholdSection(state, leaveNeedsConnection, onShowMembers, onLeaveHousehold)
        NotificationSettingsEntry(onOpenNotificationSettings)
      }
    }
  }
  if (leaveState.isConfirming) {
    LeaveHouseholdDialog(
        state.householdName,
        state.fridgeType == FridgeType.PRIVATE,
        leaveNeedsConnection,
        leaveState,
        onCancelLeave,
        onConfirmLeave)
  }
}

/**
 * Photo, name and email, with the round button to the Edit profile page. Without a name, the email
 * takes its place and is not repeated. The photo and the name cannot be changed here.
 */
@Composable
private fun ProfileCard(state: SettingsUiState, onEditProfile: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val profileName = state.savedPseudo?.takeIf { it.isNotBlank() } ?: state.displayName
  AppCard {
    Row(
        modifier = Modifier.padding(vertical = Dimens.cardPadding),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      ProfileAvatar(
          photoUrl = state.photoUrl,
          size = SettingsLayout.profileAvatarSize,
          iconSize = SettingsLayout.profileAvatarIconSize,
          contentDescription = stringResource(R.string.settings_profile_photo),
          photoTestTag = SettingsTestTags.PROFILE_PHOTO,
          placeholderTestTag = SettingsTestTags.PROFILE_PLACEHOLDER,
      )
      Column(Modifier.weight(1f)) {
        SingleLineText(
            text = profileName ?: state.email.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.testTag(SettingsTestTags.PROFILE_NAME),
        )
        if (profileName != null && state.email != null) {
          SingleLineText(
              text = state.email,
              style = MaterialTheme.typography.bodyMedium,
              color = colors.onSurfaceVariant,
              modifier = Modifier.testTag(SettingsTestTags.PROFILE_EMAIL),
          )
        }
      }
      OutlinedIconButton(
          onClick = onEditProfile,
          border = BorderStroke(Dimens.borderWidth, colors.outlineVariant),
          // No fixed size: Material gives the button its own size and its minimum touch target.
          modifier = Modifier.testTag(SettingsTestTags.EDIT_PROFILE),
      ) {
        Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = stringResource(R.string.edit_profile_title),
            modifier = Modifier.size(Dimens.iconSmall),
        )
      }
    }
  }
}

/**
 * How the user is signed in, with Sign out and, for Google accounts, Switch Google account. A
 * failed switch shows its reason in a banner.
 */
@Composable
private fun AccountCard(
    state: SettingsUiState,
    onSwitchGoogleAccount: () -> Unit,
    onSignOut: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  // Accounts signed in another way are shown like email accounts, without a switch action.
  val isGoogle = state.provider == SignInProvider.GOOGLE
  AppCard(modifier = Modifier.testTag(SettingsTestTags.ACCOUNT_CARD)) {
    Column(
        modifier = Modifier.padding(vertical = Dimens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
      Row(
          horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
            text =
                stringResource(
                    if (isGoogle) R.string.settings_google_account
                    else R.string.settings_email_account),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.weight(1f).testTag(SettingsTestTags.ACCOUNT_TITLE),
        )
        AppTag(
            text =
                stringResource(
                    if (isGoogle) R.string.settings_connected
                    else R.string.settings_signed_in_with_email),
            modifier = Modifier.testTag(SettingsTestTags.ACCOUNT_STATUS),
        )
      }
      Text(
          text =
              stringResource(
                  if (isGoogle) R.string.settings_google_description
                  else R.string.settings_email_description),
          style = MaterialTheme.typography.bodyMedium,
          color = colors.onSurfaceVariant,
      )
      if (isGoogle) {
        AppSecondaryButton(
            text = stringResource(R.string.settings_switch_google_account),
            onClick = onSwitchGoogleAccount,
            loading = state.isSwitchingAccount,
            loadingTestTag = SettingsTestTags.SWITCH_LOADING,
            modifier = Modifier.testTag(SettingsTestTags.SWITCH_GOOGLE_ACCOUNT),
        )
        state.accountError?.let { error ->
          AppBanner(
              message = stringResource(error.messageRes()),
              tone = AppBannerTone.ERROR,
              testTag = SettingsTestTags.ACCOUNT_ERROR,
          )
        }
      }
      AppSecondaryButton(
          text = stringResource(R.string.auth_sign_out),
          onClick = onSignOut,
          enabled = !state.isSwitchingAccount,
          modifier = Modifier.testTag(SettingsTestTags.SIGN_OUT),
      )
    }
  }
}

/**
 * The household's name, member count and invite code, with Leave household. Tapping the name and
 * member count opens the members list. Private households cannot be joined by anyone else, so their
 * invite code is not shown. Leaving a private household deletes it.
 */
@Composable
private fun HouseholdSection(
    state: SettingsUiState,
    leaveNeedsConnection: Boolean,
    onShowMembers: () -> Unit,
    onLeaveHousehold: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
    Text(
        text = stringResource(R.string.settings_household),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = colors.onSurface,
        modifier = Modifier.semantics { heading() },
    )
    AppCard(modifier = Modifier.testTag(SettingsTestTags.HOUSEHOLD_CARD)) {
      AppListRow(
          title = state.householdName,
          subtitle =
              pluralStringResource(
                  R.plurals.settings_members, state.memberCount, state.memberCount),
          onClick = onShowMembers,
          onClickLabel = stringResource(R.string.settings_show_members),
          titleMaxLines = ComponentLayout.WRAPPED_LINES,
          leading = {
            IconTile(Icons.Outlined.Home, colors.primaryContainer, colors.onPrimaryContainer)
          },
          trailing = { Chevron() },
          titleModifier = Modifier.testTag(SettingsTestTags.HOUSEHOLD_NAME),
          subtitleModifier = Modifier.testTag(SettingsTestTags.HOUSEHOLD_MEMBERS),
          modifier = Modifier.testTag(SettingsTestTags.SHOW_MEMBERS),
      )
      if (state.fridgeType != FridgeType.PRIVATE) {
        RowDivider()
        AppListRow(
            title = state.inviteCode,
            subtitle = stringResource(R.string.settings_invite_code),
            leading = {
              IconTile(Icons.Outlined.Key, colors.primaryContainer, colors.onPrimaryContainer)
            },
            trailing = {
              CopyInviteCodeButton(
                  inviteCode = state.inviteCode,
                  modifier = Modifier.testTag(SettingsTestTags.COPY_INVITE_CODE),
              )
            },
            titleModifier = Modifier.testTag(SettingsTestTags.INVITE_CODE),
        )
      }
      RowDivider()
      AppListRow(
          title = stringResource(R.string.leave_household),
          titleColor = if (leaveNeedsConnection) colors.onSurfaceVariant else colors.error,
          onClick = onLeaveHousehold,
          enabled = !leaveNeedsConnection,
          leading = {
            IconTile(
                Icons.AutoMirrored.Outlined.ExitToApp,
                colors.errorContainer,
                colors.onErrorContainer)
          },
          trailing = { Chevron() },
          modifier = Modifier.testTag(SettingsTestTags.LEAVE_HOUSEHOLD),
      )
      if (leaveNeedsConnection) LeaveOfflineNotice()
    }
  }
}

/**
 * Tells the user that leaving a shared household needs a connection, so a disabled button is never
 * silent.
 */
@Composable
private fun LeaveOfflineNotice() {
  Text(
      text = stringResource(R.string.leave_household_offline),
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag(SettingsTestTags.LEAVE_OFFLINE),
  )
}

/** A row that opens the notification settings sub-page. */
@Composable
private fun NotificationSettingsEntry(onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  AppCard {
    AppListRow(
        title = stringResource(R.string.notification_settings_entry_title),
        subtitle = stringResource(R.string.notification_settings_entry_description),
        onClick = onClick,
        titleMaxLines = ComponentLayout.WRAPPED_LINES,
        subtitleMaxLines = ComponentLayout.WRAPPED_LINES,
        leading = {
          IconTile(
              Icons.Outlined.Notifications, colors.tertiaryContainer, colors.onTertiaryContainer)
        },
        trailing = { Chevron() },
        modifier = Modifier.testTag(NotificationSettingsTestTags.OPEN_ENTRY),
    )
  }
}

/** Icon in a rounded box, shown at the start of the household and notification rows. */
@Composable
private fun IconTile(icon: ImageVector, container: Color, content: Color) {
  Box(
      modifier =
          Modifier.size(SettingsLayout.cardIconBoxSize)
              .clip(RoundedCornerShape(SettingsLayout.cardIconBoxCornerRadius))
              .background(container),
      contentAlignment = Alignment.Center,
  ) {
    Icon(imageVector = icon, contentDescription = null, tint = content)
  }
}

/** The arrow at the end of a row that opens another screen. */
@Composable
private fun Chevron() {
  Icon(
      imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

/** The line between two rows of a card. */
@Composable
private fun RowDivider() {
  HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** The text that explains why switching to another Google account failed. */
private fun SettingsAccountError.messageRes(): Int =
    when (this) {
      SettingsAccountError.GOOGLE_UNAVAILABLE -> R.string.settings_switch_unavailable
      SettingsAccountError.NETWORK -> R.string.settings_switch_network
      SettingsAccountError.SWITCH_FAILED -> R.string.settings_switch_failed
    }

@Composable
private fun LeaveHouseholdDialog(
    householdName: String,
    privateFridge: Boolean,
    leaveNeedsConnection: Boolean,
    state: LeaveHouseholdUiState,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val leaveBlocked = state.error == LeaveHouseholdError.PRIVATE_HOUSEHOLD
  AlertDialog(
      containerColor = colors.surface,
      modifier = Modifier.testTag(SettingsTestTags.LEAVE_DIALOG),
      onDismissRequest = { if (!state.isLeaving) onCancel() },
      title = { Text(stringResource(R.string.leave_household_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
          Text(
              if (leaveBlocked) stringResource(R.string.leave_private_household_blocked)
              else if (privateFridge)
                  stringResource(R.string.delete_private_household_message, householdName)
              else stringResource(R.string.leave_household_message, householdName))
          // Offline, the explanation replaces a failure message that would only repeat it.
          if (leaveNeedsConnection && !leaveBlocked) LeaveOfflineNotice()
          state.error
              ?.takeUnless { leaveBlocked || leaveNeedsConnection }
              ?.let { error ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                      imageVector = Icons.Filled.Error,
                      contentDescription = null,
                      tint = colors.error,
                      modifier = Modifier.size(Dimens.iconSmall),
                  )
                  Text(
                      text =
                          stringResource(
                              when (error) {
                                LeaveHouseholdError.NO_SESSION ->
                                    R.string.leave_household_no_session
                                LeaveHouseholdError.PRIVATE_HOUSEHOLD ->
                                    R.string.leave_private_household_blocked
                                LeaveHouseholdError.LEAVE_FAILED -> R.string.leave_household_failed
                                LeaveHouseholdError.DELETE_FAILED ->
                                    R.string.delete_household_failed
                              }),
                      style = MaterialTheme.typography.labelLarge,
                      color = colors.error,
                      modifier = Modifier.testTag(SettingsTestTags.LEAVE_ERROR),
                  )
                }
              }
        }
      },
      confirmButton = {
        if (state.isLeaving && !leaveBlocked) {
          CircularProgressIndicator(
              modifier =
                  Modifier.size(SettingsLayout.dialogProgressSize)
                      .testTag(SettingsTestTags.LEAVE_LOADING),
              strokeWidth = Dimens.progressStrokeWidth,
          )
        } else if (!leaveBlocked) {
          Button(
              onClick = onConfirm,
              enabled = !leaveNeedsConnection,
              shape = MaterialTheme.shapes.medium,
              colors =
                  ButtonDefaults.buttonColors(
                      containerColor = colors.errorContainer,
                      contentColor = colors.onErrorContainer),
              modifier = Modifier.testTag(SettingsTestTags.LEAVE_CONFIRM),
          ) {
            Text(
                stringResource(
                    when {
                      state.error != null -> R.string.household_retry
                      privateFridge -> R.string.delete_household_confirm
                      else -> R.string.leave
                    }))
          }
        }
      },
      dismissButton = {
        TextButton(
            onClick = onCancel,
            enabled = !state.isLeaving,
            modifier = Modifier.testTag(SettingsTestTags.LEAVE_CANCEL),
        ) {
          Text(stringResource(R.string.cancel))
        }
      },
  )
}
