// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.sync

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.android.sharemate.R
import com.android.sharemate.model.sync.SyncStatus
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.startup.ShareMateLaunch
import com.android.sharemate.ui.theme.Dimens

/** Test tags of the global sync banner. */
object SyncStatusTestTags {
  /** Message of the banner shown while the app is offline. */
  const val OFFLINE = "sync_banner_offline"

  /** Message of the banner shown while local writes are being synchronized. */
  const val SYNCING = "sync_banner_syncing"
}

/**
 * The current [SyncStatus], decided by `SyncStatusMonitor` and provided once at the root of the
 * signed-in app. Screens only read it, for example to disable an action that needs the network;
 * none of them decides on its own. It is [SyncStatus.Online] when nothing provides it, which is
 * what tests of a single screen want.
 */
val LocalSyncStatus = compositionLocalOf<SyncStatus> { SyncStatus.Online }

/**
 * The application root with [status] provided to every screen through [LocalSyncStatus], so the
 * screens below read it without anything wrapping them.
 *
 * @param status What [LocalSyncStatus] holds.
 * @param content The application.
 */
@Composable
fun SyncAwareLaunch(status: SyncStatus, content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalSyncStatus provides status) { ShareMateLaunch(content) }
}

/**
 * The global banner for [status]: a warning while offline, an information while syncing, and
 * nothing while online. It sits under the status bar, and takes no room while online. It is a
 * polite live region, so screen readers announce it once.
 *
 * @param status What to show.
 * @param modifier Applied to the banner.
 */
@Composable
fun SyncStatusBanner(status: SyncStatus, modifier: Modifier = Modifier) {
  val padded =
      modifier
          .statusBarsPadding()
          .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs)
  when (status) {
    SyncStatus.Online -> Unit
    SyncStatus.Syncing ->
        AppBanner(
            message = stringResource(R.string.sync_banner_syncing),
            tone = AppBannerTone.INFO,
            testTag = SyncStatusTestTags.SYNCING,
            modifier = padded)
    SyncStatus.Offline ->
        AppBanner(
            message = stringResource(R.string.sync_banner_offline),
            tone = AppBannerTone.WARNING,
            testTag = SyncStatusTestTags.OFFLINE,
            modifier = padded)
  }
}
