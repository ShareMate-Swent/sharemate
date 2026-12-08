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
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.components.AppSecondaryButton
import com.android.sharemate.ui.theme.Dimens
import kotlinx.coroutines.launch

/**
 * The bottom sheet of the Balances forms: a [title], the [content], then a secondary and a primary
 * action side by side. It opens fully expanded; the content scrolls while the actions stay pinned
 * below it, reachable with the keyboard open.
 *
 * On a second step ([onStepBack] given), nothing the user typed is thrown away: system Back calls
 * [onStepBack] and slides the sheet back up, and a swipe or a tap outside the sheet is ignored.
 *
 * @param title The sheet's heading.
 * @param onDismiss Called when the user presses Back, swipes the sheet away or taps outside it, on
 *   the first step.
 * @param onStepBack Returns to the previous step on system Back; null on the first step.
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
    onStepBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
  val stepBack by rememberUpdatedState(onStepBack)
  // A swipe and a tap outside ask to hide the sheet first: vetoed on a second step. One stable
  // lambda, because the sheet state is remembered with it as a key.
  val keepOnSecondStep = remember {
    { value: SheetValue -> value != SheetValue.Hidden || stepBack == null }
  }
  val sheetState =
      rememberModalBottomSheetState(
          skipPartiallyExpanded = true, confirmValueChange = keepOnSecondStep)
  val scope = rememberCoroutineScope()
  ModalBottomSheet(
      // System Back hides the sheet without asking, then lands here: on a second step, go back
      // and show the sheet again, since a hidden sheet would stay on screen and block it.
      onDismissRequest = {
        val back = stepBack
        if (back == null) onDismiss()
        else {
          back()
          scope.launch { sheetState.show() }
        }
      },
      sheetState = sheetState,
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
