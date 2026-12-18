// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import com.android.sharemate.R
import com.android.sharemate.model.finance.ExpenseChange
import com.android.sharemate.model.finance.FinanceAmounts
import com.android.sharemate.model.finance.SharedExpense
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date

internal enum class ExpenseFeedback {
  PENDING,
  REJECTED
}

internal data class ManagedExpense(
    val record: SharedExpense,
    val memberNames: Map<String, String?>,
    val feedback: ExpenseFeedback?,
)

/** Shows the payer's editable ledger entries without changing receipt inventory. */
@Composable
internal fun ExpenseControls(
    expenses: List<ManagedExpense>,
    onChange: (SharedExpense, ExpenseChange) -> Boolean,
) {
  var open by rememberSaveable { mutableStateOf(false) }
  var editing by rememberSaveable { mutableStateOf<String?>(null) }
  val locale = LocalConfiguration.current.locales[0]
  TextButton(onClick = { open = true }) { Text(stringResource(R.string.expenses_manage)) }
  if (!open) return
  val selected = expenses.firstOrNull { it.record.id == editing }
  if (selected != null &&
      selected.feedback != ExpenseFeedback.PENDING &&
      selected.record.voidedAt == null) {
    ExpenseEditDialog(selected, { editing = null }) { change ->
      if (onChange(selected.record, change)) editing = null
    }
    return
  }
  AlertDialog(
      onDismissRequest = {
        open = false
        editing = null
      },
      title = { Text(stringResource(R.string.expenses_manage)) },
      text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
          expenses.forEach { entry ->
            val expense = entry.record
            val isVoided = expense.voidedAt != null
            val amount = formatFinanceAmount(expense.totalAmountCents, locale)
            val enabled = entry.feedback != ExpenseFeedback.PENDING
            Text(
                stringResource(
                    if (isVoided) R.string.expense_voided_amount else R.string.expense_amount_label,
                    amount))
            expense.createdAt?.let { timestamp ->
              val dateFormat =
                  DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale)
              Text(
                  dateFormat.format(Date.from(timestamp)),
                  style = MaterialTheme.typography.bodySmall)
            }
            val unknownMember = stringResource(R.string.balances_unknown_member)
            val participants =
                expense.participants.orEmpty().joinToString { id ->
                  entry.memberNames[id] ?: unknownMember
                }
            Text(
                stringResource(R.string.expense_participants_label, participants),
                style = MaterialTheme.typography.bodySmall)
            val feedback =
                when (entry.feedback) {
                  ExpenseFeedback.PENDING -> R.string.expense_change_pending
                  ExpenseFeedback.REJECTED -> R.string.expense_change_rejected
                  null -> null
                }
            if (feedback != null) {
              Text(
                  stringResource(feedback),
                  Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Row {
              if (!isVoided) {
                TextButton(enabled = enabled, onClick = { editing = expense.id }) {
                  Text(stringResource(R.string.expense_edit))
                }
              }
              TextButton(
                  enabled = enabled,
                  onClick = { onChange(expense, ExpenseChange.SetVoided(!isVoided)) }) {
                    Text(
                        stringResource(
                            if (isVoided) R.string.expense_restore else R.string.expense_void))
                  }
            }
            HorizontalDivider()
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) }
      })
}

@Composable
private fun ExpenseEditDialog(
    entry: ManagedExpense,
    onDismiss: () -> Unit,
    onConfirm: (ExpenseChange.Edit) -> Unit,
) {
  val expense = entry.record
  val original = expense.participants.orEmpty().toSet()
  var amountInput by rememberSaveable(expense.id) { mutableStateOf<String?>(null) }
  var amountBeforeEditing by rememberSaveable(expense.id) { mutableLongStateOf(0L) }
  var participantSelection by rememberSaveable(expense.id) { mutableStateOf<List<String>?>(null) }
  val inputCents = amountInput?.let { FinanceAmounts.parseCents(it.replace(',', '.')) }
  // Keep the user's text while typing the same amount, but follow the ledger once it changes.
  val draft =
      amountInput.takeUnless {
        inputCents == amountBeforeEditing && inputCents != expense.totalAmountCents
      }
  val amount =
      draft
          ?: BigDecimal.valueOf(expense.totalAmountCents, FinanceAmounts.DECIMAL_SCALE)
              .toPlainString()
  val participants = participantSelection?.toSet() ?: original
  val cents = if (draft == null) expense.totalAmountCents else inputCents
  val amountInvalid = cents == null || cents > FinanceAmounts.MAX_EXPENSE_CENTS
  val changedAmount = cents?.takeUnless { it == expense.totalAmountCents }
  val changedParticipants = participants.takeUnless { it == original }
  val valid =
      cents != null &&
          cents <= FinanceAmounts.MAX_EXPENSE_CENTS &&
          participants.isNotEmpty() &&
          (changedParticipants == null || entry.memberNames.keys.containsAll(participants)) &&
          (changedAmount != null || changedParticipants != null)
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(stringResource(R.string.expense_edit)) },
      text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
          OutlinedTextField(
              value = amount,
              onValueChange = { typed ->
                val input = FinanceAmounts.acceptInput(typed)
                if (draft == null ||
                    FinanceAmounts.parseCents(input.replace(',', '.')) ==
                        expense.totalAmountCents) {
                  amountBeforeEditing = expense.totalAmountCents
                }
                amountInput = input
              },
              singleLine = true,
              label = { Text(stringResource(R.string.settlement_amount)) },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              isError = amountInvalid,
              supportingText = {
                if (amountInvalid) {
                  Text(
                      stringResource(
                          R.string.settlement_invalid,
                          formatFinanceAmount(
                              FinanceAmounts.MAX_EXPENSE_CENTS,
                              LocalConfiguration.current.locales[0])))
                }
              })
          Text(stringResource(R.string.purchase_participants))
          (entry.memberNames.keys + original).forEach { id ->
            val checked = id in participants
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(
                        value = checked,
                        role = Role.Checkbox,
                        onValueChange = { selected ->
                          val updated = if (selected) participants + id else participants - id
                          participantSelection = updated.takeUnless { it == original }?.toList()
                        }),
                verticalAlignment = Alignment.CenterVertically) {
                  Checkbox(checked = checked, onCheckedChange = null)
                  Text(entry.memberNames[id] ?: stringResource(R.string.balances_unknown_member))
                }
          }
        }
      },
      confirmButton = {
        TextButton(
            enabled = valid,
            onClick = { onConfirm(ExpenseChange.Edit(changedAmount, changedParticipants)) }) {
              Text(stringResource(R.string.expense_save))
            }
      },
      dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}
