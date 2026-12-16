// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.sharemate.R
import com.android.sharemate.model.finance.EqualSplit
import com.android.sharemate.model.finance.FinanceAmounts
import com.android.sharemate.model.finance.FinanceAmounts.MAX_EXPENSE_CENTS
import com.android.sharemate.model.finance.ManualDebtDirection
import com.android.sharemate.model.finance.ManualDebtOutcome
import com.android.sharemate.model.finance.ManualDebtStatus
import com.android.sharemate.model.finance.PendingManualDebts
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppDropdownField
import com.android.sharemate.ui.components.AppListRow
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

  /** Banner with the local queue status of the last debt: saving, synced or failed. */
  const val STATUS = "manual_debt_status"

  /** Banner with the number of debts waiting for the server, shown next to a failure. */
  const val PENDING = "manual_debt_pending"

  /** What each selected member owes, under the amount of an "owes me" debt. */
  const val EACH_OWES = "manual_debt_each_owes"

  /** Banner in the review saying until when a debt can be changed. */
  const val REVIEW_POLICY = "manual_debt_review_policy"

  /** Tag of the review row with what the member [memberId] owes. */
  fun share(memberId: String) = "manual_debt_share_$memberId"

  /** Tag of the checkbox row of the member [memberId] in the "owes me" list. */
  fun debtor(memberId: String) = "manual_debt_debtor_$memberId"

  /** Tag of the option that selects [direction]. */
  fun direction(direction: ManualDebtDirection) = "manual_debt_direction_${direction.name}"
}

/**
 * Which manual-debt dialog is open: the add form, the edit form of the debt with the ID [editing]
 * or the delete confirmation of [deleting]. Shared by [ManualDebtAction], [ManualDebtList] and
 * [ManualDebtDialogs], which the Balances screen places apart, and saved across recreation.
 */
@Stable
internal class ManualDebtDialogState(
    opened: Boolean = false,
    editing: String? = null,
    deleting: String? = null,
) {
  /** Whether the form that adds a debt is open. */
  var opened by mutableStateOf(opened)
  /** ID of the debt being edited, if any. */
  var editing by mutableStateOf(editing)
  /** ID of the debt waiting for the delete confirmation, if any. */
  var deleting by mutableStateOf(deleting)

  /** Closes every dialog, so none reopens by itself when the manual debts are shown again. */
  fun closeAll() {
    opened = false
    editing = null
    deleting = null
  }

  companion object {
    /** Saves the three fields as a list. */
    val Saver =
        listSaver<ManualDebtDialogState, Any?>(
            save = { listOf(it.opened, it.editing, it.deleting) },
            restore = {
              ManualDebtDialogState(it[0] as Boolean, it[1] as String?, it[2] as String?)
            })
  }
}

/** Remembers a [ManualDebtDialogState] across recreation, with every dialog closed at first. */
@Composable
internal fun rememberManualDebtDialogState(): ManualDebtDialogState =
    rememberSaveable(saver = ManualDebtDialogState.Saver) { ManualDebtDialogState() }

/**
 * Whether a debt can be saved now: the queue is known and no request is being saved on this device.
 * Debts waiting for the server never block another one.
 */
@Composable
private fun ManualDebtViewModel.canWrite(): Boolean {
  val status by state.collectAsStateWithLifecycle()
  return status != null && status != ManualDebtStatus.SAVING
}

/**
 * The local queue status of the last debt as a banner, the number of debts waiting for the server
 * as another one (so a refusal never hides what still waits), and the button that opens the add
 * form when the household has other members ([recipients]).
 */
@Composable
internal fun ManualDebtAction(
    model: ManualDebtViewModel,
    recipients: Map<String, String>,
    dialogs: ManualDebtDialogState,
) {
  val status by model.state.collectAsStateWithLifecycle()
  val creditorDebtConfirmed by model.creditorDebtConfirmed.collectAsStateWithLifecycle(false)
  val pending by model.pendingCount.collectAsStateWithLifecycle()
  val enabled = model.canWrite()
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
    val feedback =
        when (status) {
          ManualDebtStatus.SAVING -> stringResource(R.string.manual_debt_saving)
          ManualDebtStatus.RECORDED ->
              stringResource(R.string.manual_debt_recorded).takeIf { creditorDebtConfirmed }
          ManualDebtStatus.FAILED -> stringResource(R.string.manual_debt_queue_failed)
          else -> null
        }
    if (feedback != null) {
      AppBanner(
          feedback,
          if (status == ManualDebtStatus.FAILED) AppBannerTone.ERROR else AppBannerTone.INFO,
          ManualDebtTestTags.STATUS)
    }
    if (pending > 0) {
      AppBanner(
          pluralStringResource(R.plurals.manual_debt_pending, pending, pending),
          AppBannerTone.INFO,
          ManualDebtTestTags.PENDING)
    }
    if (recipients.isNotEmpty()) {
      AppPrimaryButton(
          text = stringResource(R.string.manual_debt_add),
          onClick = { dialogs.opened = true },
          modifier = Modifier.testTag(ManualDebtTestTags.OPEN),
          enabled = enabled)
    }
  }
}

/**
 * "Manual debts you entered": [ownDebts], the manual debts the user entered as a debtor or as the
 * creditor, each with the photo of the other member and buttons to edit or delete it.
 */
@Composable
internal fun ManualDebtList(
    model: ManualDebtViewModel,
    recipients: Map<String, String>,
    ownDebts: List<SharedExpense>,
    photos: Map<String, String>,
    dialogs: ManualDebtDialogState,
) {
  if (ownDebts.isEmpty()) return
  val enabled = model.canWrite()
  val pendingDebts by model.pendingDebts.collectAsStateWithLifecycle(PendingManualDebts())
  val locale = LocalConfiguration.current.locales[0]
  val former = stringResource(R.string.manual_debt_former_member)
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
    Text(
        stringResource(R.string.manual_debt_own),
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(R.string.manual_debt_correction_policy),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
    AppCard {
      ownDebts.forEachIndexed { index, debt ->
        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerLow)
        val direction = model.directionOf(debt)
        // The photo is of the first name in the title, which lists the names in order.
        val counterpart =
            debt.membersFor(direction).minWith(compareBy({ recipients[it] ?: former }, { it }))
        AppListRow(
            title = counterpartyNames(debt, direction, recipients),
            subtitle = debtDescription(debt, direction, recipients, locale),
            leading = { MemberAvatar(counterpart, photos[counterpart]) })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          // A debt whose change waits for the server, or that an older app's request may touch,
          // cannot be changed again yet.
          val changeable = enabled && !pendingDebts.blocksChangeOf(debt.id)
          TextButton(
              enabled = changeable && recipients.isNotEmpty(),
              onClick = { dialogs.editing = debt.id },
              modifier = Modifier.testTag(ManualDebtTestTags.EDIT)) {
                Text(stringResource(R.string.manual_debt_edit))
              }
          TextButton(
              enabled = changeable,
              onClick = { dialogs.deleting = debt.id },
              colors =
                  ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
              modifier = Modifier.testTag(ManualDebtTestTags.DELETE)) {
                Text(stringResource(R.string.manual_debt_delete))
              }
        }
      }
    }
  }
}

/**
 * The dialog that [dialogs] has open: the add form, the edit form of one of [ownDebts], or the
 * delete confirmation. [photos] are shown next to the members to choose from.
 */
@Composable
internal fun ManualDebtDialogs(
    model: ManualDebtViewModel,
    recipients: Map<String, String>,
    ownDebts: List<SharedExpense>,
    photos: Map<String, String>,
    dialogs: ManualDebtDialogState,
) {
  val enabled = model.canWrite()
  val locale = LocalConfiguration.current.locales[0]
  if (dialogs.opened && recipients.isNotEmpty()) {
    ManualDebtDialog(recipients, enabled, { dialogs.opened = false }, photos = photos) {
        members,
        amount,
        direction ->
      model.submit(members, amount, direction, memberNames(members, recipients))
    }
  }
  // A saved correction changes the debt at once: the sheet keeps the debt it edited while it
  // slides down, instead of reopening with the new one.
  var corrected by remember { mutableStateOf<SharedExpense?>(null) }
  (corrected ?: ownDebts.firstOrNull { it.id == dialogs.editing })?.let { debt ->
    key(debt) {
      ManualDebtDialog(
          recipients,
          enabled,
          {
            corrected = null
            dialogs.editing = null
          },
          debt,
          model.directionOf(debt),
          photos) { members, amount, _ ->
            model.correct(debt, members, amount, memberNames(members, recipients)).also {
              if (it) corrected = debt
            }
          }
    }
  }
  ownDebts
      .firstOrNull { it.id == dialogs.deleting }
      ?.let { debt ->
        val direction = model.directionOf(debt)
        val names = counterpartyNames(debt, direction, recipients)
        AlertDialog(
            onDismissRequest = { dialogs.deleting = null },
            title = {
              Text(
                  stringResource(R.string.manual_debt_delete_title),
                  style = MaterialTheme.typography.headlineSmall)
            },
            text = {
              Text(
                  debtDescription(debt, direction, recipients, locale),
                  color = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            confirmButton = {
              TextButton(
                  enabled = enabled,
                  onClick = { if (model.delete(debt, names)) dialogs.deleting = null },
                  colors =
                      ButtonDefaults.textButtonColors(
                          contentColor = MaterialTheme.colorScheme.error),
                  modifier = Modifier.testTag(ManualDebtTestTags.CONFIRM)) {
                    Text(stringResource(R.string.manual_debt_delete))
                  }
            },
            dismissButton = {
              TextButton(onClick = { dialogs.deleting = null }) {
                Text(stringResource(R.string.cancel))
              }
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
 * [onDismiss] closes the form, once it has slid down. [onConfirm] returns whether the debt was
 * saved: the form then closes; otherwise it stays on the review. [photos] are shown next to the
 * members to choose from.
 */
@Composable
internal fun ManualDebtDialog(
    recipients: Map<String, String>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    original: SharedExpense? = null,
    originalDirection: ManualDebtDirection = ManualDebtDirection.I_OWE,
    photos: Map<String, String> = emptyMap(),
    onConfirm: (Set<String>, Long, ManualDebtDirection) -> Boolean,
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
  val review = reviewedMembers?.takeIf { it.isNotEmpty() && cents != null && cents >= it.size }
  // In the review, system Back returns to the form with its values instead of closing it.
  val backToForm = { reviewed = null }
  // One sheet holds both steps, so going to the review and back never closes it.
  BalancesSheet(
      title =
          stringResource(
              when {
                review != null -> R.string.manual_debt_review
                original == null -> R.string.manual_debt_add
                else -> R.string.manual_debt_edit_title
              }),
      onDismiss = onDismiss,
      secondaryLabel = stringResource(if (review != null) R.string.back else R.string.cancel),
      primaryLabel =
          stringResource(
              if (review != null) R.string.manual_debt_save else R.string.manual_debt_review),
      primaryEnabled =
          if (review != null) enabled
          else enabled && members.isNotEmpty() && cents != null && !tooSmall && changed,
      primaryTestTag =
          if (review != null) ManualDebtTestTags.CONFIRM else ManualDebtTestTags.REVIEW,
      onPrimary = {
        if (review != null && cents != null) onConfirm(review, cents, direction)
        else {
          reviewed = members.toList()
          false
        }
      },
      onStepBack = backToForm.takeIf { review != null }) {
        if (review != null && cents != null) {
          val names = review.map(recipients::getValue).sorted().joinToString()
          val updated =
              stringResource(
                  direction.reviewText(review.size), names, formatFinanceAmount(cents, locale))
          ReviewCard(
              if (original == null) updated
              else
                  stringResource(
                      R.string.manual_debt_change_summary,
                      debtDescription(original, originalDirection, recipients, locale),
                      updated),
              direction.sharesOf(review, cents),
              recipients,
              locale)
          AppBanner(
              stringResource(R.string.manual_debt_correction_policy),
              AppBannerTone.INFO,
              ManualDebtTestTags.REVIEW_POLICY)
          return@BalancesSheet
        }
        // An edit keeps the user's side of the debt, so it shows no direction picker.
        if (original == null) ManualDebtDirectionPicker(direction) { direction = it }
        when (direction) {
          ManualDebtDirection.I_OWE ->
              CreditorDropdown(recipients, photos, recipientId) { recipientId = it }
          ManualDebtDirection.OWED_TO_ME ->
              DebtorChecklist(recipients, photos, debtorIds.toSet()) { id, checked ->
                debtorIds = if (checked) debtorIds + id else debtorIds - id
              }
        }
        OutlinedTextField(
            value = amount,
            onValueChange = { amount = FinanceAmounts.acceptInput(it, amount) },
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
        if (direction == ManualDebtDirection.OWED_TO_ME &&
            members.isNotEmpty() &&
            cents != null &&
            !tooSmall) {
          EachOwes(EqualSplit.shares(cents, members).values, locale)
        }
      }
}

/** What each [direction] member owes of [cents]: all of it, or an equal split of it. */
private fun ManualDebtDirection.sharesOf(members: Set<String>, cents: Long): Map<String, Long> =
    when (this) {
      ManualDebtDirection.I_OWE -> members.associateWith { cents }
      ManualDebtDirection.OWED_TO_ME -> EqualSplit.shares(cents, members)
    }

/** "Each selected member owes" and the share, or the two shares when the cents do not divide. */
@Composable
private fun EachOwes(shares: Collection<Long>, locale: java.util.Locale) {
  val low = formatFinanceAmount(shares.min(), locale)
  val high = formatFinanceAmount(shares.max(), locale)
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(
        stringResource(R.string.manual_debt_each_owes),
        Modifier.weight(1f),
        style = MaterialTheme.typography.titleSmall)
    Text(
        if (low == high) low else stringResource(R.string.manual_debt_share_range, low, high),
        Modifier.testTag(ManualDebtTestTags.EACH_OWES),
        style = MaterialTheme.typography.titleSmall)
  }
}

/** The review [summary] in a tinted card, with one row per member and what they owe. */
@Composable
private fun ReviewCard(
    summary: String,
    shares: Map<String, Long>,
    recipients: Map<String, String>,
    locale: java.util.Locale,
) {
  val colors = MaterialTheme.colorScheme
  Surface(
      shape = MaterialTheme.shapes.medium,
      color = colors.surfaceContainerLow,
      modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(Dimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
              Text(summary, color = colors.onSurface, style = MaterialTheme.typography.titleSmall)
              shares.entries
                  .sortedBy { recipients[it.key] }
                  .forEach { (id, cents) ->
                    Row(Modifier.fillMaxWidth().testTag(ManualDebtTestTags.share(id))) {
                      Text(
                          recipients[id].orEmpty(),
                          Modifier.weight(1f),
                          color = colors.onSurfaceVariant)
                      Text(formatFinanceAmount(cents, locale), color = colors.onSurface)
                    }
                  }
            }
      }
}

/**
 * Single choice of the member the user owes, from [recipients], each with their photo from
 * [photos]; [onSelect] gets the chosen ID.
 */
@Composable
private fun CreditorDropdown(
    recipients: Map<String, String>,
    photos: Map<String, String>,
    selectedId: String?,
    onSelect: (String) -> Unit
) {
  AppDropdownField(
      options = recipients.entries.sortedBy { it.value }.map { it.key },
      selected = selectedId,
      value = recipients[selectedId].orEmpty(),
      optionLabel = { recipients[it].orEmpty() },
      onSelect = onSelect,
      fieldTag = ManualDebtTestTags.RECIPIENT,
      label = stringResource(ManualDebtDirection.I_OWE.memberLabel),
      optionLeadingIcon = { SmallMemberAvatar(it, photos[it]) })
}

/**
 * Checkboxes for every member of [recipients], each with their photo from [photos]; [onToggle] gets
 * the member ID and its new state.
 */
@Composable
private fun DebtorChecklist(
    recipients: Map<String, String>,
    photos: Map<String, String>,
    selectedIds: Set<String>,
    onToggle: (String, Boolean) -> Unit
) {
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
    Text(
        stringResource(ManualDebtDirection.OWED_TO_ME.memberLabel),
        style = MaterialTheme.typography.labelLarge)
    Surface(
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(Dimens.borderWidth, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface) {
          Column(Modifier.padding(horizontal = Dimens.spacingS)) {
            recipients.entries
                .sortedBy { it.value }
                .forEachIndexed { index, (id, name) ->
                  if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
                        SmallMemberAvatar(id, photos[id])
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                      }
                }
          }
        }
  }
}

/** The photo of the member [memberId] at the small size used next to a name in a dialog. */
@Composable
private fun SmallMemberAvatar(memberId: String, photoUrl: String?) =
    MemberAvatar(
        memberId, photoUrl, BalancesLayout.smallAvatarSize, BalancesLayout.smallAvatarIconSize)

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

/**
 * Two exclusive options in a pill, the selected one raised on the surface color; [onSelect]
 * receives the chosen direction.
 */
@Composable
private fun ManualDebtDirectionPicker(
    selected: ManualDebtDirection,
    onSelect: (ManualDebtDirection) -> Unit
) {
  val colors = MaterialTheme.colorScheme
  Row(
      Modifier.fillMaxWidth()
          .background(colors.surfaceContainerHigh, CircleShape)
          .padding(Dimens.spacingXxs)
          .selectableGroup()) {
        ManualDebtDirection.entries.forEach { option ->
          val active = option == selected
          Surface(
              selected = active,
              onClick = { onSelect(option) },
              shape = CircleShape,
              color = if (active) colors.surface else Color.Transparent,
              contentColor = if (active) colors.primary else colors.onSurfaceVariant,
              modifier =
                  Modifier.weight(1f)
                      .heightIn(min = Dimens.minTouchTarget - Dimens.spacingXs)
                      .testTag(ManualDebtTestTags.direction(option))) {
                Box(contentAlignment = Alignment.Center) {
                  Text(
                      stringResource(option.optionLabel),
                      style = MaterialTheme.typography.labelLarge)
                }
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
