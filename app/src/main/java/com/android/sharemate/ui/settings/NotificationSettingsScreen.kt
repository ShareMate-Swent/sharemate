// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.android.sharemate.R
import com.android.sharemate.model.user.ExpirationPreferences
import com.android.sharemate.notifications.AppNotificationType
import com.android.sharemate.notifications.NotificationPermission
import com.android.sharemate.ui.components.AppBackHeader
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppListRow
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.components.AppRowDivider
import com.android.sharemate.ui.components.AppSecondaryButton
import com.android.sharemate.ui.components.ComponentLayout
import com.android.sharemate.ui.components.ScrollingColumn
import com.android.sharemate.ui.theme.Dimens

/** Test tags used by [NotificationSettingsScreen]. */
object NotificationSettingsTestTags {
  /** The row in Settings that opens this screen. */
  const val OPEN_ENTRY = "notification_settings_entry"
  /** The back arrow of the screen. */
  const val BACK = "notification_settings_back"
  /** The title of the screen. */
  const val TITLE = "notification_settings_title"
  /** The phone status block: the banner about the notification permission and its button. */
  const val SYSTEM_CARD = "notification_settings_system_card"
  /** The text telling whether the phone allows notifications. */
  const val SYSTEM_STATUS = "notification_settings_system_status"
  /** The button that opens the phone's notification settings. */
  const val OPEN_SYSTEM_SETTINGS = "notification_settings_open_system"

  /** The card for a section of notification types. */
  internal fun sectionCard(section: NotificationSection) =
      "notification_settings_section_${section.name}"

  /** The master switch for a section. */
  internal fun sectionSwitch(section: NotificationSection) =
      "notification_settings_section_switch_${section.name}"

  /** The button that expands or collapses the section's individual options. */
  internal fun sectionExpand(section: NotificationSection) =
      "notification_settings_section_expand_${section.name}"

  /** The switch for an individual notification type. */
  internal fun typeSwitch(type: AppNotificationType) =
      "notification_settings_type_switch_${type.name}"

  /** The card holding the "expiring soon" window. */
  const val SOON_CARD = "notification_settings_soon_card"
  /** The number of days of the "expiring soon" window. */
  const val SOON_VALUE = "notification_settings_soon_value"
  /** The button that lengthens the "expiring soon" window. */
  const val SOON_INCREASE = "notification_settings_soon_increase"
  /** The button that shortens the "expiring soon" window. */
  const val SOON_DECREASE = "notification_settings_soon_decrease"
  /** The card holding both reminder frequencies. */
  const val FREQUENCY_CARD = "notification_settings_frequency_card"
  /** The switch turning the repeated reminder on or off while expiring soon. */
  const val SOON_REPEAT_SWITCH = "notification_settings_soon_repeat_switch"
  /** The days between two reminders while expiring soon. */
  const val SOON_REPEAT_VALUE = "notification_settings_soon_repeat_value"
  /** The button that lengthens the repeat while expiring soon. */
  const val SOON_REPEAT_INCREASE = "notification_settings_soon_repeat_increase"
  /** The button that shortens the repeat while expiring soon. */
  const val SOON_REPEAT_DECREASE = "notification_settings_soon_repeat_decrease"
  /** The switch turning the repeated reminder on or off once expired. */
  const val EXPIRED_REPEAT_SWITCH = "notification_settings_expired_repeat_switch"
  /** The days between two reminders once expired. */
  const val EXPIRED_REPEAT_VALUE = "notification_settings_expired_repeat_value"
  /** The button that lengthens the repeat once expired. */
  const val EXPIRED_REPEAT_INCREASE = "notification_settings_expired_repeat_increase"
  /** The button that shortens the repeat once expired. */
  const val EXPIRED_REPEAT_DECREASE = "notification_settings_expired_repeat_decrease"
  /** The message shown when a change could not be saved. */
  const val SAVE_ERROR = "notification_settings_save_error"
  /** The message shown when the saved settings could not be read. */
  const val LOAD_ERROR = "notification_settings_load_error"
  /** The button that reads the saved settings again after a failure. */
  const val RETRY = "notification_settings_retry"
}

/**
 * The notification settings sub-page of Settings: phone permissions, notification switches and
 * expiry timing.
 *
 * @param isSystemAllowed Whether the system currently lets the app show notifications.
 * @param onRetryLoad Asked when the user taps "Retry" after the saved settings could not be read.
 */
@Composable
fun NotificationSettingsScreen(
    state: NotificationSettingsUiState,
    isSystemAllowed: Boolean,
    onBack: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onNotificationTypesChange: (Set<AppNotificationType>, Boolean) -> Unit,
    onSoonDaysChange: (Int) -> Unit,
    onSoonRepeatChange: (Int?) -> Unit,
    onExpiredRepeatChange: (Int?) -> Unit,
    onRetryLoad: () -> Unit,
) {
  Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
    Column(
        modifier =
            Modifier.fillMaxSize()
                .padding(
                    horizontal = Dimens.screenHorizontalPadding,
                    vertical = Dimens.screenVerticalPadding),
    ) {
      if (state.saveFailed) {
        // Outside the scrolling column, so a refused save stays in view whatever the scroll
        // position.
        Box(modifier = Modifier.padding(bottom = Dimens.spacingL)) {
          AppBanner(
              message = stringResource(R.string.notification_settings_save_failed),
              tone = AppBannerTone.ERROR,
              testTag = NotificationSettingsTestTags.SAVE_ERROR,
          )
        }
      }
      ScrollingColumn(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        AppBackHeader(
            title = stringResource(R.string.notification_settings_title),
            onBack = onBack,
            backTestTag = NotificationSettingsTestTags.BACK,
            backContentDescription = stringResource(R.string.notification_settings_back),
            titleModifier = Modifier.testTag(NotificationSettingsTestTags.TITLE),
            titleMaxLines = ComponentLayout.WRAPPED_LINES,
        )
        SystemPermissionStatus(isSystemAllowed, onOpenSystemSettings)
        if (state.loadFailed) LoadFailure(onRetryLoad)
        NotificationSection.entries.forEach { section ->
          NotificationSectionCard(section, state.disabledTypes, onNotificationTypesChange)
        }
        if (state.isLoaded) {
          SoonCard(state.preferences, onSoonDaysChange)
          FrequencyCard(state.preferences, onSoonRepeatChange, onExpiredRepeatChange)
        }
      }
    }
  }
}

/**
 * Whether the phone lets the app show notifications, as a banner, with the button that opens the
 * phone's own settings. The button stays available when notifications are allowed, to change the
 * details there.
 */
@Composable
private fun SystemPermissionStatus(isAllowed: Boolean, onOpenSystemSettings: () -> Unit) {
  Column(
      modifier = Modifier.testTag(NotificationSettingsTestTags.SYSTEM_CARD),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
  ) {
    AppBanner(
        message =
            stringResource(
                if (isAllowed) R.string.notification_settings_system_allowed
                else R.string.notification_settings_system_blocked),
        tone = if (isAllowed) AppBannerTone.INFO else AppBannerTone.WARNING,
        testTag = NotificationSettingsTestTags.SYSTEM_STATUS,
    )
    AppSecondaryButton(
        text = stringResource(R.string.notification_settings_open_system),
        onClick = onOpenSystemSettings,
        modifier = Modifier.testTag(NotificationSettingsTestTags.OPEN_SYSTEM_SETTINGS),
    )
  }
}

/** The reason the saved settings are missing, with the button that reads them again. */
@Composable
private fun LoadFailure(onRetryLoad: () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
    AppBanner(
        message = stringResource(R.string.notification_settings_load_failed),
        tone = AppBannerTone.ERROR,
        testTag = NotificationSettingsTestTags.LOAD_ERROR,
    )
    AppPrimaryButton(
        text = stringResource(R.string.notification_settings_retry),
        onClick = onRetryLoad,
        modifier = Modifier.testTag(NotificationSettingsTestTags.RETRY),
    )
  }
}

/** Groups notification types under one title and master switch. */
internal enum class NotificationSection(
    @StringRes val title: Int,
    val items: Map<AppNotificationType, Int>,
) {
  CHAT(
      R.string.notification_settings_chat,
      mapOf(AppNotificationType.CHAT_MESSAGE to R.string.notification_settings_chat)),
  FOOD(
      R.string.notification_settings_food,
      mapOf(
          AppNotificationType.FOOD_EATEN to R.string.notification_settings_eaten,
          AppNotificationType.EXPIRATION to R.string.notification_settings_expiry)),
  GROCERIES(
      R.string.notification_settings_groceries,
      mapOf(
          AppNotificationType.ITEM_ADDED to R.string.notification_settings_item_added,
          AppNotificationType.RECEIPT_ADDED to R.string.notification_settings_receipt_added)),
}

/**
 * One section: its master switch, and, for a section with several types, an arrow that shows a
 * switch for each of them.
 */
@Composable
private fun NotificationSectionCard(
    section: NotificationSection,
    disabledTypes: Set<AppNotificationType>,
    onChange: (Set<AppNotificationType>, Boolean) -> Unit,
) {
  val title = stringResource(section.title)
  val types = section.items.keys
  val enabledCount = types.count { it !in disabledTypes }
  var expanded by rememberSaveable { mutableStateOf(false) }

  AppCard(modifier = Modifier.testTag(NotificationSettingsTestTags.sectionCard(section))) {
    AppListRow(
        title = title,
        subtitle =
            if (enabledCount in 1 until types.size) {
              pluralStringResource(
                  R.plurals.notification_settings_enabled_count,
                  enabledCount,
                  enabledCount,
                  types.size)
            } else null,
        titleMaxLines = ComponentLayout.WRAPPED_LINES,
        subtitleMaxLines = ComponentLayout.WRAPPED_LINES,
        trailing = {
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (types.size > 1) {
              SectionExpander(section, title, expanded) { expanded = !expanded }
            }
            SectionSwitch(section, title, enabledCount > 0) { onChange(types, it) }
          }
        },
    )
    if (expanded) {
      section.items.forEach { (type, label) ->
        AppRowDivider()
        TypeSwitchRow(type, stringResource(label), type !in disabledTypes, onChange)
      }
    }
  }
}

/** The arrow that shows or hides the switch of each type of [section]. */
@Composable
private fun SectionExpander(
    section: NotificationSection,
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
  IconButton(
      onClick = onToggle,
      modifier = Modifier.testTag(NotificationSettingsTestTags.sectionExpand(section))) {
        Icon(
            if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription =
                stringResource(
                    if (expanded) R.string.notification_settings_collapse_section
                    else R.string.notification_settings_expand_section,
                    title))
      }
}

/** The master switch of [section], named by its [title] for screen readers. */
@Composable
private fun SectionSwitch(
    section: NotificationSection,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
  Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier =
          Modifier.testTag(NotificationSettingsTestTags.sectionSwitch(section)).semantics {
            contentDescription = title
          })
}

/** A row with the switch of one notification type. */
@Composable
private fun TypeSwitchRow(
    type: AppNotificationType,
    name: String,
    enabled: Boolean,
    onChange: (Set<AppNotificationType>, Boolean) -> Unit,
) {
  AppListRow(
      title = name,
      titleMaxLines = ComponentLayout.WRAPPED_LINES,
      trailing = {
        Switch(
            checked = enabled,
            onCheckedChange = { onChange(setOf(type), it) },
            modifier =
                Modifier.testTag(NotificationSettingsTestTags.typeSwitch(type)).semantics {
                  contentDescription = name
                })
      },
  )
}

/** The padding and spacing shared by the cards that hold a title, a text and controls. */
@Composable
private fun CardBody(content: @Composable () -> Unit) {
  Column(
      modifier = Modifier.padding(vertical = Dimens.cardPadding),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
  ) {
    content()
  }
}

/** The title of a card with the text that explains it. */
@Composable
private fun CardHeading(@StringRes title: Int, @StringRes description: Int) {
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXxs)) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
        text = stringResource(description),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/** How many days before the expiration date food counts as expiring soon. */
@Composable
private fun SoonCard(preferences: ExpirationPreferences, onSoonDaysChange: (Int) -> Unit) {
  AppCard(modifier = Modifier.testTag(NotificationSettingsTestTags.SOON_CARD)) {
    CardBody {
      CardHeading(
          R.string.notification_settings_soon_title,
          R.string.notification_settings_soon_description)
      DaysStepper(
          value = preferences.soonDays,
          range = ExpirationPreferences.SOON_DAYS_RANGE,
          onChange = onSoonDaysChange,
          valueTag = NotificationSettingsTestTags.SOON_VALUE,
          increaseTag = NotificationSettingsTestTags.SOON_INCREASE,
          decreaseTag = NotificationSettingsTestTags.SOON_DECREASE)
    }
  }
}

/** How often the reminders repeat while food is expiring soon and once it has expired. */
@Composable
private fun FrequencyCard(
    preferences: ExpirationPreferences,
    onSoonRepeatChange: (Int?) -> Unit,
    onExpiredRepeatChange: (Int?) -> Unit,
) {
  AppCard(modifier = Modifier.testTag(NotificationSettingsTestTags.FREQUENCY_CARD)) {
    CardBody {
      CardHeading(
          R.string.notification_settings_frequency_title,
          R.string.notification_settings_frequency_description)
      RepeatSetting(
          label = stringResource(R.string.notification_settings_soon_repeat),
          value = preferences.soonRepeatDays,
          onChange = onSoonRepeatChange,
          switchTag = NotificationSettingsTestTags.SOON_REPEAT_SWITCH,
          valueTag = NotificationSettingsTestTags.SOON_REPEAT_VALUE,
          increaseTag = NotificationSettingsTestTags.SOON_REPEAT_INCREASE,
          decreaseTag = NotificationSettingsTestTags.SOON_REPEAT_DECREASE)
      AppRowDivider()
      RepeatSetting(
          label = stringResource(R.string.notification_settings_expired_repeat),
          value = preferences.expiredRepeatDays,
          onChange = onExpiredRepeatChange,
          switchTag = NotificationSettingsTestTags.EXPIRED_REPEAT_SWITCH,
          valueTag = NotificationSettingsTestTags.EXPIRED_REPEAT_VALUE,
          increaseTag = NotificationSettingsTestTags.EXPIRED_REPEAT_INCREASE,
          decreaseTag = NotificationSettingsTestTags.EXPIRED_REPEAT_DECREASE)
    }
  }
}

/** A switch for "repeat or never", and the number of days between reminders while it is on. */
@Composable
private fun RepeatSetting(
    label: String,
    value: Int?,
    onChange: (Int?) -> Unit,
    switchTag: String,
    valueTag: String,
    increaseTag: String,
    decreaseTag: String,
) {
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
    AppListRow(
        title = label,
        titleMaxLines = ComponentLayout.WRAPPED_LINES,
        trailing = {
          Switch(
              checked = value != null,
              onCheckedChange = { on ->
                onChange(if (on) ExpirationPreferences.DEFAULT_REPEAT_DAYS else null)
              },
              modifier = Modifier.testTag(switchTag).semantics { contentDescription = label })
        },
    )
    if (value != null) {
      DaysStepper(
          value = value,
          range = ExpirationPreferences.REPEAT_DAYS_RANGE,
          onChange = onChange,
          valueTag = valueTag,
          increaseTag = increaseTag,
          decreaseTag = decreaseTag)
    }
  }
}

/** Picks a whole number of days within [range] with minus and plus buttons. */
@Composable
private fun DaysStepper(
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
    valueTag: String,
    increaseTag: String,
    decreaseTag: String,
) {
  Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(
            onClick = { onChange(value - 1) },
            enabled = value > range.first,
            modifier = Modifier.testTag(decreaseTag)) {
              Icon(
                  Icons.Filled.Remove,
                  contentDescription = stringResource(R.string.notification_settings_decrease))
            }
        Text(
            text = pluralStringResource(R.plurals.notification_settings_days, value, value),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = Dimens.spacingM).testTag(valueTag))
        FilledTonalIconButton(
            onClick = { onChange(value + 1) },
            enabled = value < range.last,
            modifier = Modifier.testTag(increaseTag)) {
              Icon(
                  Icons.Filled.Add,
                  contentDescription = stringResource(R.string.notification_settings_increase))
            }
      }
}

/** Whether the system currently lets the app post notifications, refreshed when the app resumes. */
@Composable
fun rememberSystemNotificationsAllowed(): Boolean {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var allowed by remember { mutableStateOf(areNotificationsAllowed(context)) }
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) allowed = areNotificationsAllowed(context)
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }
  return allowed
}

private fun areNotificationsAllowed(context: Context): Boolean =
    !NotificationPermission.shouldRequest(context) &&
        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()

/** Opens the phone's own notification settings for this app. */
fun openSystemNotificationSettings(context: Context) {
  val intent =
      Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
          .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  context.startActivity(intent)
}
