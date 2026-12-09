// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.compose.ui.unit.dp

/** Sizes used only by the Balances screen and its dialogs. Shared sizes live in `Dimens`. */
internal object BalancesLayout {
  /** Diameter of a member's photo in a debt row. */
  val avatarSize = 44.dp

  /** Icon size of the placeholder shown when a member in a debt row has no photo. */
  val avatarIconSize = 22.dp

  /** Diameter of a member's photo next to a name in a debt dialog. */
  val smallAvatarSize = 32.dp

  /** Icon size of the placeholder of [smallAvatarSize]. */
  val smallAvatarIconSize = 18.dp

  /** Diameter of the round pastel bubble above a status message, such as "No outstanding debts". */
  val statusBubbleSize = 96.dp

  /** Size of the icon inside the status bubble. */
  val statusIconSize = 40.dp
}
