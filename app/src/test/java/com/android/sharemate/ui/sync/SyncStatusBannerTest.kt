// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.sync

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.android.sharemate.R
import com.android.sharemate.model.sync.SyncStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The global banner shows the right text for each [SyncStatus] and nothing while online. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SyncStatusBannerTest {
  @get:Rule val compose = createComposeRule()
  private val context = ApplicationProvider.getApplicationContext<Context>()

  @Test
  fun eachStatusShowsItsOwnMessageAndOnlineShowsNone() {
    var status by mutableStateOf<SyncStatus>(SyncStatus.Online)
    compose.setContent { MaterialTheme { SyncStatusBanner(status) } }
    compose.onNodeWithTag(SyncStatusTestTags.OFFLINE).assertDoesNotExist()
    compose.onNodeWithTag(SyncStatusTestTags.SYNCING).assertDoesNotExist()

    status = SyncStatus.Offline
    compose.waitForIdle()
    compose
        .onNodeWithTag(SyncStatusTestTags.OFFLINE)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.sync_banner_offline))
    compose.onNodeWithTag(SyncStatusTestTags.SYNCING).assertDoesNotExist()

    status = SyncStatus.Syncing
    compose.waitForIdle()
    compose
        .onNodeWithTag(SyncStatusTestTags.SYNCING)
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.sync_banner_syncing))
    compose.onNodeWithTag(SyncStatusTestTags.OFFLINE).assertDoesNotExist()
  }

  @Test
  fun theStatusLocalIsOnlineWhenNothingProvidesIt() {
    var seen: SyncStatus? = null
    compose.setContent { seen = LocalSyncStatus.current }
    compose.waitForIdle()
    org.junit.Assert.assertEquals(SyncStatus.Online, seen)
  }
}
