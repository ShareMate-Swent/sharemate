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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
 * Every way of closing slides the sheet down before [onDismiss] runs, once: a swipe, a tap outside,
 * system Back, the secondary action on the first step, and a primary action that returns true.
 * System Back while the sheet slides down lets it finish sliding. If the sheet leaves composition
 * while an action slides it down, [onDismiss] still runs, once. While the sheet slides down, its
 * actions are disabled, so a double tap saves only once.
 *
 * On a second step ([onStepBack] given), nothing the user typed is thrown away: system Back and the
 * secondary action call [onStepBack], system Back slides the sheet back up, and a swipe or a tap
 * outside the sheet is ignored.
 *
 * @param title The sheet's heading.
 * @param onDismiss Called once the sheet has slid down.
 * @param onStepBack Returns to the previous step on system Back and on the secondary action; null
 *   on the first step, where the secondary action closes the sheet.
 * @param secondaryLabel The label of the secondary action, such as Cancel or Back.
 * @param primaryLabel The label of the primary action.
 * @param primaryEnabled Whether the primary action can be tapped.
 * @param primaryTestTag Test tag of the primary action.
 * @param onPrimary Called by the primary action; returns true to close the sheet, for example once
 *   the form was saved, and false to keep it open, for example when the save failed.
 * @param content The form or review between the title and the actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BalancesSheet(
    title: String,
    onDismiss: () -> Unit,
    secondaryLabel: String,
    primaryLabel: String,
    primaryEnabled: Boolean,
    primaryTestTag: String,
    onPrimary: () -> Boolean,
    onStepBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
  val stepBack by rememberUpdatedState(onStepBack)
  val dismiss by rememberUpdatedState(onDismiss)
  // Whether an action closes the sheet; it then ignores further actions and steps.
  var closing by remember { mutableStateOf(false) }
  // A swipe and a tap outside ask to hide the sheet first: vetoed on a second step, unless an
  // action closes it, so the sheet then counts as hidden once it is down. One stable lambda,
  // because the sheet state is remembered with it as a key.
  val keepOnSecondStep = remember {
    { value: SheetValue -> value != SheetValue.Hidden || stepBack == null || closing }
  }
  val sheetState =
      rememberModalBottomSheetState(
          skipPartiallyExpanded = true, confirmValueChange = keepOnSecondStep)
  val scope = rememberCoroutineScope()
  var dismissed by remember { mutableStateOf(false) }
  // Calls onDismiss once, even if Back or a swipe also ends the slide down.
  val finish = {
    if (!dismissed) {
      dismissed = true
      dismiss()
    }
  }
  // Slides the sheet down, then lets the caller take it out of composition. System Back during
  // the slide starts its own hide, which cancels this one: the sheet keeps sliding and
  // onDismissRequest finishes once it is down, so finish only if the sheet is hidden here.
  val close = {
    if (!closing) {
      closing = true
      scope.launch { sheetState.hide() }.invokeOnCompletion { if (!sheetState.isVisible) finish() }
    }
  }
  // A sheet taken out of composition while it slides down never ends its slide: still tell the
  // caller, so the state it keeps for the slide is cleared and cannot reopen the sheet.
  DisposableEffect(Unit) { onDispose { if (closing) finish() } }
  ModalBottomSheet(
      // System Back hides the sheet without asking, then lands here: on a second step, go back
      // and show the sheet again, since a hidden sheet would stay on screen and block it.
      onDismissRequest = {
        val back = stepBack
        if (back == null || closing) finish()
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
                text = secondaryLabel,
                onClick = { if (!closing) onStepBack?.invoke() ?: close() },
                enabled = !closing,
                modifier = Modifier.weight(1f))
            AppPrimaryButton(
                text = primaryLabel,
                // Checked here too: a second tap can land before the disabled button is drawn.
                onClick = { if (!closing && onPrimary()) close() },
                enabled = primaryEnabled && !closing,
                modifier = Modifier.weight(1f).testTag(primaryTestTag))
          }
        }
  }
}
