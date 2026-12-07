// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.sharemate.R
import com.android.sharemate.model.finance.FinanceAmounts
import com.android.sharemate.model.finance.FinanceAmounts.MAX_EXPENSE_CENTS
import com.android.sharemate.model.finance.ManualDebtDirection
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

  const val SPLIT_HINT = "manual_debt_split_hint"

  /** Tag of the checkbox row of the member [memberId] in the "owes me" list. */
  fun debtor(memberId: String) = "manual_debt_debtor_$memberId"

  /** Tag of the option that selects [direction]. */
  fun direction(direction: ManualDebtDirection) = "manual_debt_direction_${direction.name}"
}

/**
 * Shows manual-debt actions and local queue status for this household. [ownDebts] are the manual
 * debts the user entered, as a debtor or as the creditor, which they may still edit or delete.
 */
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
        Text(debtDescription(debt, model.directionOf(debt), recipients, locale))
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
    ManualDebtDialog(recipients, enabled, { opened = false }) { members, amount, direction ->
      if (model.submit(members, amount, direction, memberNames(members, recipients))) opened = false
    }
  }
  ownDebts
      .firstOrNull { it.id == editing }
      ?.let { debt ->
        key(debt) {
          ManualDebtDialog(
              recipients, enabled, { editing = null }, debt, model.directionOf(debt)) {
                  members,
                  amount,
                  _ ->
                if (model.correct(debt, members, amount, memberNames(members, recipients)))
                    editing = null
              }
        }
      }
  ownDebts
      .firstOrNull { it.id == deleting }
      ?.let { debt ->
        val direction = model.directionOf(debt)
        val names = counterpartyNames(debt, direction, recipients)
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.manual_debt_delete_title)) },
            text = { Text(debtDescription(debt, direction, recipients, locale)) },
            confirmButton = {
              TextButton(
                  enabled = enabled,
                  onClick = { if (model.delete(debt, names)) deleting = null },
                  modifier = Modifier.testTag(ManualDebtTestTags.CONFIRM)) {
                    Text(stringResource(R.string.manual_debt_delete))
                  }
            },
            dismissButton = {
              TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) }
            })
      }
}

/** Sorted names of [members], each a key of [recipients], for the sync result. */
private fun memberNames(members: Set<String>, recipients: Map<String, String>) =
    members.map(recipients::getValue).sorted().joinToString()

/** Sorted names of the other members of [debt], seen from the user's [direction]. */
@Composable
private fun counterpartyNames(
    debt: SharedExpense,
    direction: ManualDebtDirection,
    recipients: Map<String, String>
): String {
  val former = stringResource(R.string.manual_debt_former_member)
  return debt.membersFor(direction).map { recipients[it] ?: former }.sorted().joinToString()
}

/** The other members of this debt: its debtors when the user is the creditor, else the creditor. */
private fun SharedExpense.membersFor(direction: ManualDebtDirection): Set<String> =
    when (direction) {
      ManualDebtDirection.I_OWE -> setOf(paidBy)
      ManualDebtDirection.OWED_TO_ME -> shares.keys
    }

@Composable
private fun debtDescription(
    debt: SharedExpense,
    direction: ManualDebtDirection,
    recipients: Map<String, String>,
    locale: java.util.Locale
) =
    stringResource(
        direction.reviewText(debt.shares.size),
        counterpartyNames(debt, direction, recipients),
        formatFinanceAmount(debt.totalAmountCents, locale))

/**
 * Lets the user choose a direction and members from [recipients], then review the amount before
 * calling [onConfirm] with the member IDs, cents and direction. "I owe" takes one member; "Owes me"
 * takes several, and the amount is the total split equally between them. The review keeps the
 * members it showed; if one of them leaves [recipients], the form reopens instead of saving a
 * different split. [original] edits that debt, on the user's [originalDirection]: it seeds the
 * form, fixes the direction and is shown beside the correction. [enabled] gates saving and
 * [onDismiss] closes the form.
 */
@Composable
internal fun ManualDebtDialog(
    recipients: Map<String, String>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    original: SharedExpense? = null,
    originalDirection: ManualDebtDirection = ManualDebtDirection.I_OWE,
    onConfirm: (Set<String>, Long, ManualDebtDirection) -> Unit,
) {
  val originalMembers = original?.membersFor(originalDirection)
  var direction by rememberSaveable { mutableStateOf(originalDirection) }
  var recipientId by rememberSaveable {
    mutableStateOf(original?.paidBy?.takeIf { originalDirection == ManualDebtDirection.I_OWE })
  }
  var debtorIds by rememberSaveable {
    mutableStateOf(
        originalMembers
            ?.takeIf { originalDirection == ManualDebtDirection.OWED_TO_ME }
            ?.toList()
            .orEmpty())
  }
  var amount by rememberSaveable {
    mutableStateOf(
        original
            ?.let {
              BigDecimal.valueOf(it.totalAmountCents, FinanceAmounts.DECIMAL_SCALE).toPlainString()
            }
            .orEmpty())
  }
  val members =
      when (direction) {
        ManualDebtDirection.I_OWE -> listOfNotNull(recipientId)
        ManualDebtDirection.OWED_TO_ME -> debtorIds
      }.filterTo(linkedSetOf(), recipients::containsKey)
  val locale = LocalConfiguration.current.locales[0]
  val cents = FinanceAmounts.parseExpenseCents(amount, locale)
  val tooSmall = cents != null && cents < members.size
  val changed = original == null || members != originalMembers || original.totalAmountCents != cents
  // Members shown in the review, fixed when it opens; null while the form is shown.
  var reviewed by
      rememberSaveable(stateSaver = ReviewedMembersSaver) { mutableStateOf<List<String>?>(null) }
  val reviewedMembers = reviewed?.takeIf { recipients.keys.containsAll(it) }?.toSet()
  LaunchedEffect(reviewed, recipients) {
    if (reviewed != null && reviewedMembers == null) reviewed = null
  }
  if (!reviewedMembers.isNullOrEmpty() && cents != null && cents >= reviewedMembers.size) {
    val names = reviewedMembers.map(recipients::getValue).sorted().joinToString()
    AlertDialog(
        onDismissRequest = { reviewed = null },
        title = { Text(stringResource(R.string.manual_debt_review)) },
        text = {
          val updated =
              stringResource(
                  direction.reviewText(reviewedMembers.size),
                  names,
                  formatFinanceAmount(cents, locale))
          Text(
              if (original == null) updated
              else
                  stringResource(
                      R.string.manual_debt_change_summary,
                      debtDescription(original, originalDirection, recipients, locale),
                      updated))
        },
        confirmButton = {
          TextButton(
              enabled = enabled,
              onClick = { onConfirm(reviewedMembers, cents, direction) },
              modifier = Modifier.testTag(ManualDebtTestTags.CONFIRM)) {
                Text(stringResource(R.string.manual_debt_save))
              }
        },
        dismissButton = {
          TextButton(onClick = { reviewed = null }) { Text(stringResource(R.string.cancel)) }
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
        // Scrolls so the amount stays reachable with many members or the keyboard open.
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
              // An edit keeps the user's side of the debt, so it shows no direction picker.
              if (original == null) ManualDebtDirectionPicker(direction) { direction = it }
              when (direction) {
                ManualDebtDirection.I_OWE ->
                    CreditorDropdown(recipients, recipientId) { recipientId = it }
                ManualDebtDirection.OWED_TO_ME ->
                    DebtorChecklist(recipients, debtorIds.toSet()) { id, checked ->
                      debtorIds = if (checked) debtorIds + id else debtorIds - id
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
                  isError = (amount.isNotBlank() && cents == null) || tooSmall,
                  supportingText = {
                    when {
                      amount.isNotBlank() && cents == null ->
                          Text(
                              stringResource(
                                  R.string.manual_debt_invalid,
                                  formatFinanceAmount(MAX_EXPENSE_CENTS, locale)))
                      tooSmall ->
                          Text(
                              stringResource(
                                  R.string.manual_debt_too_small,
                                  formatFinanceAmount(members.size.toLong(), locale)))
                      direction == ManualDebtDirection.OWED_TO_ME ->
                          Text(
                              stringResource(R.string.manual_debt_split_hint),
                              modifier = Modifier.testTag(ManualDebtTestTags.SPLIT_HINT))
                    }
                  })
            }
      },
      confirmButton = {
        TextButton(
            enabled = enabled && members.isNotEmpty() && cents != null && !tooSmall && changed,
            onClick = { reviewed = members.toList() },
            modifier = Modifier.testTag(ManualDebtTestTags.REVIEW)) {
              Text(stringResource(R.string.manual_debt_review))
            }
      },
      dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

/** Single choice of the member the user owes, from [recipients]; [onSelect] gets the chosen ID. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreditorDropdown(
    recipients: Map<String, String>,
    selectedId: String?,
    onSelect: (String) -> Unit
) {
  var expanded by remember { mutableStateOf(false) }
  ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
    OutlinedTextField(
        value = recipients[selectedId].orEmpty(),
        onValueChange = {},
        readOnly = true,
        singleLine = true,
        label = { Text(stringResource(ManualDebtDirection.I_OWE.memberLabel)) },
        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
        modifier = Modifier.fillMaxWidth().menuAnchor().testTag(ManualDebtTestTags.RECIPIENT))
    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      recipients.entries
          .sortedBy { it.value }
          .forEach { (id, name) ->
            DropdownMenuItem(
                text = { Text(name) },
                onClick = {
                  onSelect(id)
                  expanded = false
                })
          }
    }
  }
}

/** Checkboxes for every member of [recipients]; [onToggle] gets the member ID and its new state. */
@Composable
private fun DebtorChecklist(
    recipients: Map<String, String>,
    selectedIds: Set<String>,
    onToggle: (String, Boolean) -> Unit
) {
  Column {
    Text(
        stringResource(ManualDebtDirection.OWED_TO_ME.memberLabel),
        style = MaterialTheme.typography.labelLarge)
    recipients.entries
        .sortedBy { it.value }
        .forEach { (id, name) ->
          val checked = id in selectedIds
          Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
              modifier =
                  Modifier.fillMaxWidth()
                      .toggleable(
                          value = checked,
                          role = Role.Checkbox,
                          onValueChange = { onToggle(id, it) })
                      .minimumInteractiveComponentSize()
                      .testTag(ManualDebtTestTags.debtor(id))) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(name)
              }
        }
  }
}

/** Saves the reviewed members, kept read-only in state, as a bundle-friendly list. */
private val ReviewedMembersSaver =
    Saver<List<String>?, ArrayList<String>>(save = { it?.let(::ArrayList) }, restore = { it })

/** Label of the member field: who the user owes, or who owes the user. */
private val ManualDebtDirection.memberLabel: Int
  get() =
      when (this) {
        ManualDebtDirection.I_OWE -> R.string.manual_debt_recipient
        ManualDebtDirection.OWED_TO_ME -> R.string.manual_debt_debtor
      }

/** Review sentence for [memberCount] members, formatted with their names and the amount. */
private fun ManualDebtDirection.reviewText(memberCount: Int): Int =
    when {
      this == ManualDebtDirection.I_OWE -> R.string.balances_you_owe
      memberCount == 1 -> R.string.manual_debt_owes_you
      else -> R.string.manual_debt_owe_you_split
    }

/** Short option label for the direction picker. */
private val ManualDebtDirection.optionLabel: Int
  get() =
      when (this) {
        ManualDebtDirection.I_OWE -> R.string.manual_debt_direction_i_owe
        ManualDebtDirection.OWED_TO_ME -> R.string.manual_debt_direction_owed_to_me
      }

/** Two exclusive options showing [selected]; [onSelect] receives the chosen direction. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManualDebtDirectionPicker(
    selected: ManualDebtDirection,
    onSelect: (ManualDebtDirection) -> Unit
) {
  val options = ManualDebtDirection.entries
  SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
    options.forEachIndexed { index, option ->
      SegmentedButton(
          selected = option == selected,
          onClick = { onSelect(option) },
          shape = SegmentedButtonDefaults.itemShape(index, options.size),
          modifier = Modifier.testTag(ManualDebtTestTags.direction(option))) {
            Text(stringResource(option.optionLabel))
          }
    }
  }
}

/** Formats the foreground sync message for a terminal debt outcome. */
internal fun ManualDebtOutcome.message(context: Context): String {
  if (succeeded) return context.getString(R.string.manual_debt_recorded)
  return context.getString(
      if (conflict) R.string.manual_debt_conflict else R.string.manual_debt_failed,
      creditorName ?: context.getString(R.string.manual_debt_former_member),
      formatFinanceAmount(amountCents, context.resources.configuration.locales[0]))
}
