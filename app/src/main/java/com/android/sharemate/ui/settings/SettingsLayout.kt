// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.settings

import androidx.compose.ui.unit.dp

/** Sizes used only by the Settings screen. Shared sizes live in `Dimens`. */
internal object SettingsLayout {
  val horizontalPadding = 20.dp
  val cardCornerRadius = 24.dp
  val cardIconBoxSize = 44.dp
  val cardIconBoxCornerRadius = 12.dp
  val dialogProgressSize = 24.dp

  /** Size of the profile photo in the profile card of Settings. */
  val profileAvatarSize = 56.dp

  /** Icon size of the placeholder avatar in the profile card of Settings. */
  val profileAvatarIconSize = 28.dp

  /** Visible size of the round pencil button that opens the Edit profile page. */
  val editButtonSize = 44.dp

  // Edit profile page.
  /** Size of the profile photo on the Edit profile page. */
  val editAvatarSize = 88.dp

  /** Icon size of the placeholder avatar on the Edit profile page. */
  val editAvatarIconSize = 48.dp

  /** Size of the round camera badge that shows the photo can be changed. */
  val editBadgeSize = 32.dp

  /** Size of the camera icon inside the badge. */
  val editBadgeIconSize = 16.dp
}
