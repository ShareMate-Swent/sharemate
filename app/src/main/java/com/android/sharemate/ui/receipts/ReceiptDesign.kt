// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import com.android.sharemate.R
import com.android.sharemate.ui.components.AppBackButton
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.theme.Dimens

@Composable
internal fun ReceiptExitDialog(
    busy: Boolean,
    failed: Boolean,
    title: String = stringResource(R.string.receipt_exit_title),
    saveLabel: String = stringResource(R.string.receipt_save_draft),
    discardLabel: String = stringResource(R.string.receipt_discard),
    onSaveDraft: () -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
    errorMessage: String = stringResource(R.string.receipt_exit_failed),
) {
  AlertDialog(
      onDismissRequest = { if (!busy) onDismiss() },
      title = { Text(title) },
      text = { if (failed) Text(errorMessage, color = MaterialTheme.colorScheme.error) },
      confirmButton = {
        TextButton(
            onClick = onSaveDraft,
            enabled = !busy,
            modifier = Modifier.testTag(ReceiptDashboardTestTags.SAVE_DRAFT)) {
              Text(saveLabel)
            }
      },
      dismissButton = {
        TextButton(
            onClick = onDiscard,
            enabled = !busy,
            modifier = Modifier.testTag(ReceiptDashboardTestTags.DISCARD)) {
              Text(discardLabel)
            }
      })
}

@Composable
internal fun ReceiptSyncFeedback(
    state: InventorySaveState?,
    fallback: InventorySavePhase,
    editFailed: Boolean,
    onRetry: () -> Unit
) {
  val phase = state?.phase ?: fallback
  val message =
      when {
        editFailed ||
            phase in setOf(InventorySavePhase.FAILED, InventorySavePhase.RECOVERY_FAILED) ->
            R.string.receipt_save_changes_failed
        phase in setOf(InventorySavePhase.LOADING, InventorySavePhase.SUBMITTING) ->
            R.string.receipt_sync_saving
        phase == InventorySavePhase.PENDING -> R.string.receipt_sync_pending
        else -> null
      }
  if (message != null)
      Row(
          Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
          verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(message),
                Modifier.weight(1f).testTag(InventorySaveTestTags.STATUS),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (phase !in setOf(InventorySavePhase.LOADING, InventorySavePhase.SUBMITTING)) {
              TextButton(
                  onClick = onRetry, modifier = Modifier.testTag(InventorySaveTestTags.RETRY)) {
                    Text(stringResource(R.string.receipt_sync_retry))
                  }
            }
          }
}

/** The three steps of a receipt, in order: photo, review and share. */
private val RECEIPT_STEPS =
    listOf(R.string.receipt_step_photo, R.string.receipt_step_review, R.string.receipt_step_share)

/**
 * The three steps of a receipt as numbered pills: the [completed] ones carry a check, the current
 * one is filled like them, and the later ones are outlined. Screen readers get the progress.
 *
 * @param completed How many steps are done, from 0 to 3.
 */
@Composable
fun ReceiptProgress(completed: Int) {
  val colors = MaterialTheme.colorScheme
  Row(
      Modifier.fillMaxWidth().padding(vertical = Dimens.spacingS).semantics {
        progressBarRangeInfo =
            ProgressBarRangeInfo(completed.toFloat(), 0f..RECEIPT_STEPS.size.toFloat(), 2)
      },
      horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        RECEIPT_STEPS.forEachIndexed { index, label ->
          val reached = index <= completed
          Surface(
              shape = CircleShape,
              color = if (reached) colors.primary else colors.surface,
              contentColor = if (reached) colors.onPrimary else colors.onSurfaceVariant,
              border = if (reached) null else BorderStroke(Dimens.borderWidth, colors.outline),
              modifier = Modifier.weight(1f)) {
                Row(
                    Modifier.padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingXs),
                    horizontalArrangement =
                        Arrangement.spacedBy(Dimens.spacingXxs, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                      if (index < completed)
                          Icon(
                              Icons.Default.Check,
                              contentDescription = null,
                              modifier = Modifier.size(Dimens.iconSmall))
                      Text(
                          stringResource(R.string.receipt_step, index + 1, stringResource(label)),
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                          style = MaterialTheme.typography.labelMedium)
                    }
              }
        }
      }
}

/** Page header: the back button when [onBack] is set, the title on the left, then [actions]. */
@Composable
fun ReceiptHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    backTag: String = ReceiptDashboardTestTags.BACK,
    actions: @Composable (() -> Unit)? = null,
) {
  Row(
      Modifier.fillMaxWidth().heightIn(min = Dimens.minTouchTarget),
      horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
      verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) AppBackButton(onBack, backTag)
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier =
                Modifier.weight(1f)
                    .then(
                        if (onBack == null) Modifier.testTag(NavigationTestTags.PAGE_CONTENT)
                        else Modifier))
        actions?.invoke()
      }
}
