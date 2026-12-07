// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.finance

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.sharemate.R
import com.android.sharemate.model.finance.FinanceAmounts
import com.android.sharemate.model.finance.FinanceAmounts.MAX_EXPENSE_CENTS
import com.android.sharemate.model.finance.ManualDebtOutcome
import com.android.sharemate.model.finance.ManualDebtStatus
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.theme.Dimens
import java.math.BigDecimal

/** Semantics tags for entering and confirming a manual debt. */
internal object ManualDebtTestTags {
  const val OPEN = "manual_debt_open"
  const val RECIPIENT = "manual_debt_recipient"
  const val AMOUNT = "manual_debt_amount"
  const val REVIEW = "manual_debt_review"
  const val CONFIRM = "manual_debt_confirm"
  const val EDIT = "manual_debt_edit"
  const val DELETE = "manual_debt_delete"
}

/** Shows manual-debt actions and local queue status for this household. */
@Composable
internal fun ManualDebtControl(
    model: ManualDebtViewModel,
    recipients: Map<String, String>,
    ownDebts: List<SharedExpense>,
) {
  val status by model.state.collectAsStateWithLifecycle()
  var opened by rememberSaveable { mutableStateOf(false) }
  var editing by rememberSaveable { mutableStateOf<String?>(null) }
  var deleting by rememberSaveable { mutableStateOf<String?>(null) }
  val locale = LocalConfiguration.current.locales[0]
  val enabled =
      status != null && status != ManualDebtStatus.PENDING && status != ManualDebtStatus.SAVING
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
    if (recipients.isNotEmpty()) {
      AppPrimaryButton(
          text = stringResource(R.string.manual_debt_add),
          onClick = { opened = true },
          modifier = Modifier.testTag(ManualDebtTestTags.OPEN),
          enabled = enabled)
    }
    val feedback =
        when (status) {
          ManualDebtStatus.SAVING -> R.string.manual_debt_saving
          ManualDebtStatus.PENDING -> R.string.manual_debt_pending
          ManualDebtStatus.FAILED -> R.string.manual_debt_queue_failed
          else -> null
        }
    if (feedback != null) {
      Text(
          stringResource(feedback),
          color =
              if (status == ManualDebtStatus.FAILED) MaterialTheme.colorScheme.error
              else MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium)
    }
    if (ownDebts.isNotEmpty()) {
      Text(stringResource(R.string.manual_debt_own), style = MaterialTheme.typography.titleMedium)
      Text(stringResource(R.string.manual_debt_correction_policy))
      ownDebts.forEach { debt ->
        Text(debtDescription(debt, recipients, locale))
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
          TextButton(
              enabled = enabled && recipients.isNotEmpty(),
              onClick = { editing = debt.id },
              modifier = Modifier.testTag(ManualDebtTestTags.EDIT)) {
                Text(stringResource(R.string.manual_debt_edit))
              }
          TextButton(
              enabled = enabled,
              onClick = { deleting = debt.id },
              modifier = Modifier.testTag(ManualDebtTestTags.DELETE)) {
                Text(stringResource(R.string.manual_debt_delete))
              }
        }
      }
    }
  }
  if (opened && recipients.isNotEmpty()) {
    ManualDebtDialog(recipients, enabled, { opened = false }) { recipient, amount ->
      if (model.submit(recipient, amount, recipients.getValue(recipient))) opened = false
    }
  }
  ownDebts
      .firstOrNull { it.id == editing }
      ?.let { debt ->
        key(debt) {
          ManualDebtDialog(recipients, enabled, { editing = null }, debt) { recipient, amount ->
            if (model.correct(debt, recipient, amount, recipients.getValue(recipient)))
                editing = null
          }
        }
      }
  ownDebts
      .firstOrNull { it.id == deleting }
      ?.let { debt ->
        val name = recipients[debt.paidBy] ?: stringResource(R.string.manual_debt_former_member)
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.manual_debt_delete_title)) },
            text = { Text(debtDescription(debt, recipients, locale)) },
            confirmButton = {
              TextButton(
                  enabled = enabled,
                  onClick = { if (model.delete(debt, name)) deleting = null },
                  modifier = Modifier.testTag(ManualDebtTestTags.CONFIRM)) {
                    Text(stringResource(R.string.manual_debt_delete))
                  }
            },
            dismissButton = {
              TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) }
            })
      }
}

@Composable
private fun debtDescription(
    debt: SharedExpense,
    recipients: Map<String, String>,
    locale: java.util.Locale
) =
    stringResource(
        R.string.balances_you_owe,
        recipients[debt.paidBy] ?: stringResource(R.string.manual_debt_former_member),
        formatFinanceAmount(debt.totalAmountCents, locale))

/**
 * Lets the user choose from [recipients] and review the amount before calling [onConfirm] with the
 * recipient ID and cents. [original] seeds the form and is shown beside the proposed correction.
 * [enabled] gates saving and [onDismiss] closes the form without saving.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManualDebtDialog(
    recipients: Map<String, String>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    original: SharedExpense? = null,
    onConfirm: (String, Long) -> Unit,
) {
  var recipientId by rememberSaveable { mutableStateOf(original?.paidBy) }
  var amount by rememberSaveable {
    mutableStateOf(
        original
            ?.let {
              BigDecimal.valueOf(it.totalAmountCents, FinanceAmounts.DECIMAL_SCALE).toPlainString()
            }
            .orEmpty())
  }
  var expanded by remember { mutableStateOf(false) }
  val recipient = recipientId?.takeIf(recipients::containsKey)
  val locale = LocalConfiguration.current.locales[0]
  val cents = FinanceAmounts.parseExpenseCents(amount, locale)
  val changed =
      original == null || original.paidBy != recipient || original.totalAmountCents != cents
  var reviewing by rememberSaveable { mutableStateOf(false) }
  if (reviewing && recipient != null && cents != null) {
    AlertDialog(
        onDismissRequest = { reviewing = false },
        title = { Text(stringResource(R.string.manual_debt_review)) },
        text = {
          val updated =
              stringResource(
                  R.string.balances_you_owe,
                  recipients.getValue(recipient),
                  formatFinanceAmount(cents, locale))
          Text(
              if (original == null) updated
              else
                  stringResource(
                      R.string.manual_debt_change_summary,
                      debtDescription(original, recipients, locale),
                      updated))
        },
        confirmButton = {
          TextButton(
              enabled = enabled,
              onClick = { onConfirm(recipient, cents) },
              modifier = Modifier.testTag(ManualDebtTestTags.CONFIRM)) {
                Text(stringResource(R.string.manual_debt_save))
              }
        },
        dismissButton = {
          TextButton(onClick = { reviewing = false }) { Text(stringResource(R.string.cancel)) }
        })
    return
  }
  AlertDialog(
      onDismissRequest = onDismiss,
      title = {
        Text(
            stringResource(
                if (original == null) R.string.manual_debt_add
                else R.string.manual_debt_edit_title))
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
          ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            OutlinedTextField(
                value = recipients[recipient].orEmpty(),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                label = { Text(stringResource(R.string.manual_debt_recipient)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                modifier =
                    Modifier.fillMaxWidth().menuAnchor().testTag(ManualDebtTestTags.RECIPIENT))
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
              recipients.entries
                  .sortedBy { it.value }
                  .forEach { (id, name) ->
                    DropdownMenuItem(
                        text = { Text(name) },
                        onClick = {
                          recipientId = id
                          expanded = false
                        })
                  }
            }
          }
          OutlinedTextField(
              value = amount,
              onValueChange = { amount = it },
              modifier = Modifier.fillMaxWidth().testTag(ManualDebtTestTags.AMOUNT),
              singleLine = true,
              label = {
                Text(stringResource(R.string.manual_debt_amount, FinanceAmounts.CURRENCY_CODE))
              },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              isError = amount.isNotBlank() && cents == null,
              supportingText = {
                if (amount.isNotBlank() && cents == null) {
                  Text(
                      stringResource(
                          R.string.manual_debt_invalid,
                          formatFinanceAmount(MAX_EXPENSE_CENTS, locale)))
                }
              })
        }
      },
      confirmButton = {
        TextButton(
            enabled = enabled && recipient != null && cents != null && changed,
            onClick = { reviewing = true },
            modifier = Modifier.testTag(ManualDebtTestTags.REVIEW)) {
              Text(stringResource(R.string.manual_debt_review))
            }
      },
      dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

/** Formats the foreground sync message for a terminal debt outcome. */
internal fun ManualDebtOutcome.message(context: Context): String {
  if (succeeded) return context.getString(R.string.manual_debt_recorded)
  return context.getString(
      if (conflict) R.string.manual_debt_conflict else R.string.manual_debt_failed,
      creditorName ?: context.getString(R.string.manual_debt_former_member),
      formatFinanceAmount(amountCents, context.resources.configuration.locales[0]))
}
