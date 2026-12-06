// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.android.sharemate.model.finance.ManualDebtStatus
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.theme.Dimens

/** Semantics tags for entering and confirming a manual debt. */
internal object ManualDebtTestTags {
  const val OPEN = "manual_debt_open"
  const val RECIPIENT = "manual_debt_recipient"
  const val AMOUNT = "manual_debt_amount"
  const val REVIEW = "manual_debt_review"
  const val CONFIRM = "manual_debt_confirm"
}

/** Shows the debt action and queue status for [model], using [recipients] as ID-to-name options. */
@Composable
internal fun ManualDebtControl(model: ManualDebtViewModel, recipients: Map<String, String>) {
  val status by model.state.collectAsStateWithLifecycle()
  var opened by rememberSaveable { mutableStateOf(false) }
  val enabled =
      recipients.isNotEmpty() &&
          status != null &&
          status != ManualDebtStatus.PENDING &&
          status != ManualDebtStatus.SAVING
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
          ManualDebtStatus.RECORDED -> R.string.manual_debt_recorded
          ManualDebtStatus.FAILED -> R.string.manual_debt_failed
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
  }
  if (opened && recipients.isNotEmpty()) {
    ManualDebtDialog(recipients, enabled, { opened = false }) { recipient, amount ->
      if (model.submit(recipient, amount)) opened = false
    }
  }
}

/**
 * Lets the user choose from [recipients] and review the amount before calling [onConfirm] with the
 * recipient ID and cents. [enabled] gates saving and [onDismiss] closes the form without saving.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManualDebtDialog(
    recipients: Map<String, String>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, Long) -> Unit,
) {
  var recipientId by rememberSaveable { mutableStateOf<String?>(null) }
  var amount by rememberSaveable { mutableStateOf("") }
  var expanded by remember { mutableStateOf(false) }
  val recipient = recipientId?.takeIf(recipients::containsKey)
  val locale = LocalConfiguration.current.locales[0]
  val cents = FinanceAmounts.parseExpenseCents(amount, locale)
  var reviewing by rememberSaveable { mutableStateOf(false) }
  if (reviewing && recipient != null && cents != null) {
    AlertDialog(
        onDismissRequest = { reviewing = false },
        title = { Text(stringResource(R.string.manual_debt_review)) },
        text = {
          Text(
              stringResource(
                  R.string.balances_you_owe,
                  recipients.getValue(recipient),
                  formatFinanceAmount(cents, locale)))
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
      title = { Text(stringResource(R.string.manual_debt_add)) },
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
            enabled = enabled && recipient != null && cents != null,
            onClick = { reviewing = true },
            modifier = Modifier.testTag(ManualDebtTestTags.REVIEW)) {
              Text(stringResource(R.string.manual_debt_review))
            }
      },
      dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}
