// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.receipts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.sharemate.R
import com.android.sharemate.ui.components.AppBackButton
import com.android.sharemate.ui.navigation.NavigationTestTags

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
          Modifier.fillMaxWidth().padding(vertical = 8.dp),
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

@Composable
/** Displays the completed portion of the three-step receipt workflow. */
fun ReceiptProgress(completed: Int) {
  Row(
      Modifier.fillMaxWidth().padding(vertical = 16.dp).semantics {
        progressBarRangeInfo = ProgressBarRangeInfo(completed.toFloat(), 0f..3f, 2)
      },
      horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { index ->
          Box(
              Modifier.weight(1f)
                  .height(5.dp)
                  .background(
                      if (index < completed) MaterialTheme.colorScheme.primary
                      else MaterialTheme.colorScheme.outlineVariant,
                      RoundedCornerShape(5.dp)))
        }
      }
}

@Composable
/** Centers secondary-page titles independently of back navigation and trailing actions. */
fun ReceiptHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    backTag: String = ReceiptDashboardTestTags.BACK,
    actions: @Composable (() -> Unit)? = null,
) {
  Box(Modifier.fillMaxWidth().heightIn(min = 52.dp), contentAlignment = Alignment.Center) {
    if (onBack != null) AppBackButton(onBack, backTag, Modifier.align(Alignment.CenterStart))
    Text(
        title,
        fontSize = 26.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier =
            if (onBack == null)
                Modifier.align(Alignment.CenterStart).testTag(NavigationTestTags.PAGE_CONTENT)
            else Modifier)
    actions?.let { content -> Box(Modifier.align(Alignment.CenterEnd)) { content() } }
  }
}
