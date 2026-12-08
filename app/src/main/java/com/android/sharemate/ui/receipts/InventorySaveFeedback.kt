// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.android.sharemate.R
import com.android.sharemate.model.item.ExpenseProgress
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.theme.Dimens

/** Stable Compose test tags for inventory save feedback and recovery actions. */
object InventorySaveTestTags {
  const val STATUS = "inventory_save_status"
  const val RETRY = "inventory_save_retry"

  /** Button that sets aside a purchase with a rejected expense. */
  const val SET_ASIDE = "purchase_set_aside"

  /** Button that reopens a purchase that was set aside. */
  const val RECOVER_DEFERRED = "purchase_recover_deferred"
}

/**
 * Shows inventory save status as a banner, then a retry button and a set-aside link when available.
 */
@Composable
internal fun InventorySaveFeedback(
    state: InventorySaveState?,
    sharedHousehold: Boolean,
    onSetAside: () -> Unit = {},
    onRetry: () -> Unit,
) {
  val message =
      when {
        !sharedHousehold -> R.string.inventory_save_shared_only
        state?.submission?.expense != null && state.submission.inventoryConfirmed ->
            when (state.submission.expenseProgress) {
              ExpenseProgress.CONFIRMED -> R.string.purchase_save_success
              ExpenseProgress.REJECTED -> R.string.purchase_save_rejected
              ExpenseProgress.UNKNOWN -> R.string.purchase_save_unknown
              ExpenseProgress.QUEUED -> R.string.purchase_save_pending
            }
        state == null || state.phase == InventorySavePhase.READY -> null
        state.phase == InventorySavePhase.LOADING -> R.string.inventory_save_loading
        state.phase == InventorySavePhase.SUBMITTING -> R.string.inventory_save_submitting
        state.phase == InventorySavePhase.PENDING -> R.string.inventory_save_pending
        state.phase == InventorySavePhase.CONFIRMED -> R.string.inventory_save_success
        state.phase == InventorySavePhase.RECOVERY_FAILED -> R.string.inventory_save_recovery_failed
        else -> R.string.inventory_save_failed
      }
  message?.let {
    AppBanner(
        stringResource(it, InventorySubmission.MAX_ITEMS),
        saveFeedbackTone(it),
        InventorySaveTestTags.STATUS,
        Modifier.padding(vertical = Dimens.spacingXs))
  }
  if (state?.phase == InventorySavePhase.FAILED &&
      state.submission != null &&
      !state.invalidInput ||
      state?.phase == InventorySavePhase.RECOVERY_FAILED ||
      state?.submission?.expenseProgress in
          setOf(ExpenseProgress.UNKNOWN, ExpenseProgress.REJECTED)) {
    AppPrimaryButton(
        text = stringResource(R.string.household_retry),
        onClick = onRetry,
        modifier = Modifier.testTag(InventorySaveTestTags.RETRY))
  }
  if (state?.phase == InventorySavePhase.PENDING &&
      state.submission?.inventoryConfirmed == true &&
      state.submission.expenseProgress == ExpenseProgress.REJECTED) {
    // A text link under the main action, as in the mockup.
    TextButton(
        onClick = onSetAside,
        modifier = Modifier.fillMaxWidth().testTag(InventorySaveTestTags.SET_ASIDE)) {
          Text(
              stringResource(R.string.purchase_set_aside),
              color = MaterialTheme.colorScheme.primary)
        }
  }
}

/** Green for a save that went through, red when it failed or was refused, amber otherwise. */
internal fun saveFeedbackTone(message: Int): AppBannerTone =
    when (message) {
      R.string.purchase_save_success,
      R.string.inventory_save_success,
      R.string.inventory_save_loading,
      R.string.inventory_save_submitting,
      R.string.receipt_sync_saving -> AppBannerTone.INFO
      R.string.purchase_save_rejected,
      R.string.inventory_save_failed,
      R.string.inventory_save_recovery_failed,
      R.string.receipt_save_changes_failed -> AppBannerTone.ERROR
      else -> AppBannerTone.WARNING
    }
