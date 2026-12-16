// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import com.android.sharemate.R
import com.android.sharemate.model.finance.Debt
import com.android.sharemate.model.finance.FinanceAmounts
import com.android.sharemate.model.finance.Settlement
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.theme.Dimens
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date

/**
 * Settlement presentation; persistence and payment guards belong to the ViewModel.
 * [manualDebtAction] is shown under the net balance, [manualDebtList] after the debts, then the
 * reimbursement history, whose payments the payer can void or restore with [onSetVoided].
 */
@Composable
internal fun SettlementBalances(
    state: SettlementUiState,
    onRetry: () -> Unit,
    onSettle: (Debt, Long) -> Boolean,
    onRetrySettlement: () -> Unit,
    onBack: (() -> Unit)? = null,
    onSetVoided: (Settlement, Boolean) -> Unit,
    manualDebtAction: (@Composable () -> Unit)? = null,
    manualDebtList: (@Composable () -> Unit)? = null,
    expenseControls: (@Composable () -> Unit)? = null,
    expenseChangeRejected: Boolean = false,
) {
  var recipient by rememberSaveable { mutableStateOf<String?>(null) }
  val ready = state as? SettlementUiState.Ready
  val phase = ready?.submission?.phase
  val canSettle = phase == SettlementPhase.IDLE || phase == SettlementPhase.REJECTED
  val balances =
      when (state) {
        SettlementUiState.Loading -> BalancesUiState.Loading
        SettlementUiState.Unavailable -> BalancesUiState.Unavailable
        SettlementUiState.Error -> BalancesUiState.Error
        SettlementUiState.Offline -> BalancesUiState.Offline
        SettlementUiState.InvalidData -> BalancesUiState.InvalidData
        is SettlementUiState.Ready ->
            BalancesUiState.Ready(
                state.currentUserId,
                state.summary,
                state.memberNames,
                state.memberPhotos,
                canCopyRepayments = state.isSynced && !state.hasPendingWrites)
      }
  val syncMessage =
      when {
        ready?.hasPendingWrites == true -> R.string.settlement_provisional
        ready?.isSynced == false -> R.string.settlement_cached_balances
        else -> null
      }
  val feedbackMessage =
      when (phase) {
        SettlementPhase.FAILED -> R.string.settlement_uncertain
        SettlementPhase.REJECTED -> R.string.settlement_rejected
        SettlementPhase.SUBMITTING,
        SettlementPhase.AWAITING_CONFIRMATION -> R.string.settlement_pending
        else -> ready?.failure?.message
      }
  val failed =
      phase == SettlementPhase.REJECTED || phase == SettlementPhase.FAILED || ready?.failure != null
  BalancesScreen(
      balances,
      onRetry,
      onSettle = if (canSettle) ({ recipient = it.creditorId }) else null,
      onBack = onBack,
      actions =
          if (manualDebtAction != null || expenseControls != null) {
            {
              Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                manualDebtAction?.invoke()
                expenseControls?.invoke()
              }
            }
          } else null,
      footer = manualDebtList,
      canSettleDebt = { it.creditorId in ready?.recipientIds.orEmpty() },
      settlementHistory = ready?.let { { settlementHistory(it, onSetVoided) } },
      feedback =
          if (syncMessage != null || feedbackMessage != null || expenseChangeRejected) {
            {
              SettlementFeedback(
                  syncMessage,
                  feedbackMessage,
                  failed,
                  phase == SettlementPhase.FAILED,
                  onRetrySettlement,
                  expenseChangeRejected)
            }
          } else null)
  val debt =
      ready?.summary?.debts?.firstOrNull {
        it.debtorId == ready.currentUserId &&
            it.creditorId == recipient &&
            it.creditorId in ready.recipientIds
      }
  // Recording a payment blocks the next one and may settle the debt: the sheet keeps the debt it
  // was opened with while it slides down.
  var paid by remember { mutableStateOf<Debt?>(null) }
  val shown = paid ?: debt?.takeIf { canSettle }
  if (ready != null && shown != null) {
    SettleUpDialog(
        shown,
        ready.memberNames[shown.creditorId] ?: stringResource(R.string.balances_unknown_member),
        onDismiss = {
          paid = null
          recipient = null
        },
        onConfirm = { amount -> onSettle(shown, amount).also { if (it) paid = shown } })
  } else {
    LaunchedEffect(debt, canSettle) { recipient = null }
  }
}

/**
 * Banners above the balances: [syncMessage] while the balances wait for the server, then the state
 * of the last payment or reimbursement change ([message]), red when it [failed]. A retry button
 * follows when the payment could not be confirmed ([canRetry]).
 */
@Composable
private fun SettlementFeedback(
    syncMessage: Int?,
    message: Int?,
    failed: Boolean,
    canRetry: Boolean,
    onRetrySettlement: () -> Unit,
    expenseChangeRejected: Boolean,
) {
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
    if (syncMessage != null) {
      AppBanner(stringResource(syncMessage), AppBannerTone.WARNING, BalancesTestTags.CACHED)
    }
    if (message != null) {
      AppBanner(
          stringResource(message),
          if (failed) AppBannerTone.ERROR else AppBannerTone.INFO,
          BalancesTestTags.SETTLEMENT_STATUS,
          Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    if (expenseChangeRejected) {
      Text(
          stringResource(R.string.expense_change_rejected),
          modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodyLarge)
    }
    if (canRetry) {
      AppPrimaryButton(text = stringResource(R.string.household_retry), onClick = onRetrySettlement)
    }
  }
}

private val SettlementWriteFailure.message: Int
  get() =
      when (this) {
        SettlementWriteFailure.CREATION_REJECTED -> R.string.settlement_rejected
        SettlementWriteFailure.ONLY_PAYER -> R.string.settlement_only_payer
        SettlementWriteFailure.VOID_REJECTED -> R.string.settlement_void_rejected
        SettlementWriteFailure.RESTORE_REJECTED -> R.string.settlement_restore_rejected
      }

private const val SETTLEMENT_ROW_KEY_PREFIX = "settlement:"

private fun LazyListScope.settlementHistory(
    state: SettlementUiState.Ready,
    onSetVoided: (Settlement, Boolean) -> Unit,
) {
  if (state.settlements.isEmpty()) return
  item {
    Text(stringResource(R.string.settlement_history), style = MaterialTheme.typography.titleMedium)
  }
  items(
      state.settlements.sortedByDescending { it.createdAt },
      key = { SETTLEMENT_ROW_KEY_PREFIX + it.id },
  ) { settlement ->
    val locale = LocalConfiguration.current.locales[0]
    val payer = memberLabel(settlement.payerId, state.currentUserId, state.memberNames)
    val recipient = memberLabel(settlement.recipientId, state.currentUserId, state.memberNames)
    val amount = formatFinanceAmount(settlement.amountCents, locale)
    val isVoided = settlement.voidedAt != null
    val payment = stringResource(R.string.settlement_history_payment, payer, amount, recipient)
    AppCard(modifier = Modifier.testTag(BalancesTestTags.SETTLEMENT_ROW)) {
      Column(
          Modifier.padding(vertical = Dimens.cardPadding),
          verticalArrangement = Arrangement.spacedBy(Dimens.spacingXxs),
      ) {
        Text(payment, style = MaterialTheme.typography.titleMedium)
        settlement.createdAt?.let { time ->
          val dateFormat =
              DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale)
          Text(dateFormat.format(Date.from(time)), style = MaterialTheme.typography.bodySmall)
        }
        if (isVoided) Text(stringResource(R.string.settlement_voided))
        if (settlement.id in state.pendingSettlementIds) {
          Text(stringResource(R.string.settlement_row_pending))
        }
        if (settlement.payerId == state.currentUserId) {
          var confirmVoid by rememberSaveable(isVoided) { mutableStateOf(false) }
          val description =
              if (isVoided) R.string.settlement_restore_description
              else R.string.settlement_void_description
          val label = stringResource(description, amount, recipient)
          TextButton(
              onClick = { if (isVoided) onSetVoided(settlement, false) else confirmVoid = true },
              enabled = settlement.id !in state.changingSettlementIds,
              modifier =
                  Modifier.testTag(
                          if (isVoided) BalancesTestTags.SETTLEMENT_RESTORE
                          else BalancesTestTags.SETTLEMENT_VOID)
                      .semantics { contentDescription = label },
          ) {
            Text(
                stringResource(
                    if (isVoided) R.string.settlement_restore else R.string.settlement_void))
          }
          if (confirmVoid) {
            AlertDialog(
                onDismissRequest = { confirmVoid = false },
                title = { Text(stringResource(R.string.settlement_void)) },
                text = {
                  Text(stringResource(R.string.settlement_void_confirmation, amount, recipient))
                },
                confirmButton = {
                  TextButton(
                      onClick = {
                        confirmVoid = false
                        onSetVoided(settlement, true)
                      },
                      modifier = Modifier.testTag(BalancesTestTags.SETTLEMENT_VOID_CONFIRM),
                  ) {
                    Text(stringResource(R.string.settlement_void))
                  }
                },
                dismissButton = {
                  TextButton(onClick = { confirmVoid = false }) {
                    Text(stringResource(R.string.cancel))
                  }
                },
            )
          }
        }
      }
    }
  }
}

/**
 * A bottom sheet that confirms the recipient and exact cents of a payment, and warns accessibly
 * when it is more than the displayed debt. [onConfirm] records the payment and returns whether it
 * was accepted: the sheet then slides down and calls [onDismiss]; otherwise it stays open.
 */
@Composable
internal fun SettleUpDialog(
    debt: Debt,
    recipient: String,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Boolean
) {
  var input by
      rememberSaveable(debt.creditorId) {
        mutableStateOf(
            BigDecimal.valueOf(debt.amountCents, FinanceAmounts.DECIMAL_SCALE).toPlainString())
      }
  val cents =
      FinanceAmounts.parseCents(input.replace(',', '.'))
          ?.takeIf(FinanceAmounts::isValidSettlementAmount)
  val excess = cents?.takeIf { it > debt.amountCents }?.minus(debt.amountCents)
  val locale = LocalConfiguration.current.locales[0]
  BalancesSheet(
      title = stringResource(R.string.settlement_with, recipient),
      onDismiss = onDismiss,
      secondaryLabel = stringResource(R.string.cancel),
      primaryLabel = stringResource(R.string.settlement_confirm),
      primaryEnabled = cents != null,
      primaryTestTag = BalancesTestTags.SETTLEMENT_CONFIRM,
      onPrimary = { cents?.let(onConfirm) ?: false }) {
        Text(
            stringResource(
                R.string.settlement_recipient,
                recipient,
                formatFinanceAmount(debt.amountCents, locale)),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = input,
            onValueChange = { input = FinanceAmounts.acceptInput(it, input) },
            modifier = Modifier.fillMaxWidth().testTag(BalancesTestTags.SETTLEMENT_AMOUNT),
            singleLine = true,
            label = { Text(stringResource(R.string.settlement_amount)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            isError = cents == null,
            supportingText = {
              Text(
                  if (cents == null)
                      stringResource(
                          R.string.settlement_invalid,
                          formatFinanceAmount(FinanceAmounts.MAX_EXPENSE_CENTS, locale))
                  else stringResource(R.string.settlement_input_hint))
            })
        if (excess != null) {
          AppBanner(
              stringResource(R.string.settlement_overpay, formatFinanceAmount(excess, locale)),
              AppBannerTone.WARNING,
              BalancesTestTags.SETTLEMENT_OVERPAY,
              Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        AppBanner(
            stringResource(R.string.settlement_record_only),
            AppBannerTone.INFO,
            BalancesTestTags.SETTLEMENT_RECORD_ONLY)
      }
}
