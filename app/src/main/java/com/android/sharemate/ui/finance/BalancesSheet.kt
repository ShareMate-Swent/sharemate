// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.components.AppSecondaryButton
import com.android.sharemate.ui.theme.Dimens

/**
 * The bottom sheet of the Balances forms: a [title], the [content], then a secondary and a primary
 * action side by side. It opens fully expanded; the content scrolls while the actions stay pinned
 * below it, reachable with the keyboard open.
 *
 * @param title The sheet's heading.
 * @param onDismiss Called when the user swipes the sheet away or taps outside it.
 * @param secondaryLabel The label of the secondary action, such as Cancel or Back.
 * @param onSecondary Called by the secondary action.
 * @param primaryLabel The label of the primary action.
 * @param primaryEnabled Whether the primary action can be tapped.
 * @param primaryTestTag Test tag of the primary action.
 * @param onPrimary Called by the primary action.
 * @param content The form or review between the title and the actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BalancesSheet(
    title: String,
    onDismiss: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    primaryLabel: String,
    primaryEnabled: Boolean,
    primaryTestTag: String,
    onPrimary: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
  ModalBottomSheet(
      onDismissRequest = onDismiss,
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = MaterialTheme.colorScheme.surface,
  ) {
    Column(
        Modifier.fillMaxWidth()
            .imePadding()
            .padding(horizontal = Dimens.screenHorizontalPadding)
            .padding(bottom = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
          // Only the form scrolls: the actions stay pinned below it, above the keyboard.
          Column(
              Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
              verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                Text(
                    title,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.headlineSmall)
                content()
              }
          Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            AppSecondaryButton(
                text = secondaryLabel, onClick = onSecondary, modifier = Modifier.weight(1f))
            AppPrimaryButton(
                text = primaryLabel,
                onClick = onPrimary,
                enabled = primaryEnabled,
                modifier = Modifier.weight(1f).testTag(primaryTestTag))
          }
        }
  }
}
