// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import com.android.sharemate.R
import com.android.sharemate.model.finance.Debt
import com.android.sharemate.model.finance.FinanceAmounts
import com.android.sharemate.ui.components.AppBackHeader
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppListRow
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.components.AppTag
import com.android.sharemate.ui.components.AppTagDefaults
import com.android.sharemate.ui.components.ComponentLayout
import com.android.sharemate.ui.components.SingleLineText
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.profile.ProfileAvatar
import com.android.sharemate.ui.theme.Dimens
import com.android.sharemate.ui.theme.ShareMateTheme
import com.android.sharemate.ui.theme.StatusColor
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** Stable semantics identifiers for balance rendering and interaction tests. */
object BalancesTestTags {
  /** Entry button inside Receipts, visible only for eligible shared members. */
  const val ENTRY = "receipts_balances"
  /** Returns to the Receipts dashboard. */
  const val BACK = "balances_back"
  /** Initial progress indicator. */
  const val LOADING = "balances_loading"
  /** Current member's formatted net balance. */
  const val SUMMARY = "balances_summary"
  /** Retry action after observation failure or a server timeout. */
  const val RETRY = "balances_retry"
  /** Amount field of the settle-up dialog. */
  const val SETTLEMENT_AMOUNT = "settlement_amount"
  /** Button that records the payment in the settle-up dialog. */
  const val SETTLEMENT_CONFIRM = "settlement_confirm"
  /** Button on a debt the user owes that opens the settle-up dialog. */
  const val SETTLE = "balances_settle"
  /** The scrolling list of the screen, below the header. */
  const val LIST = "balances_list"
  /** Copies the currently displayed repayment suggestions. */
  const val COPY_REPAYMENTS = "balances_copy_repayments"
  /** Banner of the settle-up dialog saying that no money is transferred in the app. */
  const val SETTLEMENT_RECORD_ONLY = "settlement_record_only"
  /** Banner saying the balances come from the cache and wait for the server. */
  const val CACHED = "balances_cached"
  /** Banner with the state of the last payment: pending, uncertain or declined. */
  const val SETTLEMENT_STATUS = "settlement_status"

  /** Warning of the settle-up dialog when the amount is more than the debt. */
  const val SETTLEMENT_OVERPAY = "settlement_overpay"
  /** A row of the reimbursement history. */
  const val SETTLEMENT_ROW = "settlement_row"
  /** Opens the confirmation to void a reimbursement. */
  const val SETTLEMENT_VOID = "settlement_void"
  /** Confirms that the reimbursement should be voided. */
  const val SETTLEMENT_VOID_CONFIRM = "settlement_void_confirm"
  /** Restores a voided reimbursement. */
  const val SETTLEMENT_RESTORE = "settlement_restore"

  /** Tag of the photo of the member [memberId], present whenever they have one. */
  fun photo(memberId: String) = "balances_member_photo_$memberId"

  /** Tag of the placeholder avatar of the member [memberId], shown until their photo loads. */
  fun placeholder(memberId: String) = "balances_member_placeholder_$memberId"
}

/**
 * Renders financial state without reading profiles or accessing persistence.
 *
 * The header leads back to Receipts when [onBack] is given. A ready state shows the user's net
 * balance with [actions] under it, then who owes whom, each debt with the photo of the other
 * member, then [footer] and [settlementHistory]. A debt the user owes gets a "Settle up" button
 * when [onSettle] is given and [canSettleDebt] accepts it. [feedback] shows settlement status above
 * everything else.
 */
@Composable
fun BalancesScreen(
    state: BalancesUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onSettle: ((Debt) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    feedback: (@Composable () -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    settlementHistory: (LazyListScope.() -> Unit)? = null,
    canSettleDebt: (Debt) -> Boolean = { true },
) {
  val status = ShareMateTheme.statusColors
  Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
    Column(
        Modifier.padding(
            start = Dimens.screenHorizontalPadding,
            top = Dimens.screenVerticalPadding,
            end = Dimens.screenHorizontalPadding)) {
          BalancesHeader(onBack)
          LazyColumn(
              modifier = Modifier.fillMaxWidth().weight(1f).testTag(BalancesTestTags.LIST),
              contentPadding = PaddingValues(vertical = Dimens.spacingL),
              verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
          ) {
            if (feedback != null) item { feedback() }
            when (state) {
              BalancesUiState.Loading ->
                  item {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                      CircularProgressIndicator(Modifier.testTag(BalancesTestTags.LOADING))
                    }
                  }
              BalancesUiState.Unavailable ->
                  item {
                    BalanceStatus(
                        Icons.Outlined.Lock,
                        AppTagDefaults.colors(),
                        stringResource(R.string.balances_unavailable))
                  }
              BalancesUiState.InvalidData ->
                  item {
                    BalanceStatus(
                        Icons.Outlined.ErrorOutline,
                        status.expired,
                        stringResource(R.string.balances_invalid_data))
                  }
              BalancesUiState.Offline ->
                  item {
                    BalanceStatus(
                        Icons.Outlined.CloudOff,
                        status.expiringSoon,
                        stringResource(R.string.balances_offline),
                        onRetry)
                  }
              BalancesUiState.Error ->
                  item {
                    BalanceStatus(
                        Icons.Outlined.ErrorOutline,
                        status.expired,
                        stringResource(R.string.balances_error),
                        onRetry)
                  }
              is BalancesUiState.Ready -> {
                item { BalanceHero(state, actions) }
                item { DebtList(state, onSettle, canSettleDebt) }
              }
            }
            if (state !is BalancesUiState.Ready && actions != null) item { actions() }
            if (footer != null) item { footer() }
            settlementHistory?.invoke(this)
          }
        }
  }
}

/** The title, with a back button to Receipts when [onBack] is given. */
@Composable
private fun BalancesHeader(onBack: (() -> Unit)?) {
  val title = stringResource(R.string.balances_title)
  val titleTag = Modifier.testTag(NavigationTestTags.PAGE_CONTENT)
  if (onBack != null) {
    AppBackHeader(
        title = title,
        onBack = onBack,
        backTestTag = BalancesTestTags.BACK,
        backContentDescription = stringResource(R.string.balances_back),
        titleModifier = titleTag)
  } else {
    SingleLineText(title, MaterialTheme.typography.headlineSmall, titleTag)
  }
}

/**
 * The user's signed net balance in large type, with [actions] below it. The sign alone says the
 * direction, so no "You owe" label sits above it.
 */
@Composable
private fun BalanceHero(state: BalancesUiState.Ready, actions: (@Composable () -> Unit)?) {
  val locale = LocalConfiguration.current.locales[0]
  val colors = MaterialTheme.colorScheme
  val cents = state.summary.netBalancesCents[state.currentUserId] ?: 0L
  Column(
      Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingXxs)) {
        Text(
            formatSignedFinanceAmount(cents, locale),
            Modifier.testTag(BalancesTestTags.SUMMARY),
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.displayMedium)
        Text(
            stringResource(R.string.balances_your_balance),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge)
        if (actions != null) Box(Modifier.padding(top = Dimens.spacingS)) { actions() }
      }
}

/** "Who owes whom": a card of debt rows, or a settled message when there is no debt. */
@Composable
private fun DebtList(
    state: BalancesUiState.Ready,
    onSettle: ((Debt) -> Unit)?,
    canSettleDebt: (Debt) -> Boolean,
) {
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
    Text(
        stringResource(R.string.balances_debts),
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleMedium)
    val debts = state.summary.debts
    if (debts.isEmpty()) {
      BalanceStatus(
          Icons.Outlined.CheckCircleOutline,
          ShareMateTheme.statusColors.fresh,
          stringResource(R.string.balances_empty))
    } else {
      AppCard {
        debts.forEachIndexed { index, debt ->
          if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerLow)
          DebtRow(debt, state, onSettle?.takeIf { canSettleDebt(debt) })
        }
      }
      if (state.canCopyRepayments) CopyRepaymentSummary(debts, state.memberNames)
    }
  }
}

/**
 * One debt, seen from the signed-in user: the other member's photo and name with what they owe as a
 * colored tag, or both names for a debt between two other members. A debt the user owes gets a
 * "Settle up" button when [onSettle] is given.
 */
@Composable
private fun DebtRow(debt: Debt, state: BalancesUiState.Ready, onSettle: ((Debt) -> Unit)?) {
  val locale = LocalConfiguration.current.locales[0]
  val me = state.currentUserId
  val names = state.memberNames
  val youOwe = debt.debtorId == me
  val owedToYou = debt.creditorId == me
  val otherId = if (youOwe) debt.creditorId else debt.debtorId
  val otherName = memberLabel(otherId, me, names)
  val tag: Pair<String, StatusColor> =
      when {
        youOwe ->
            formatSignedFinanceAmount(-debt.amountCents, locale) to
                ShareMateTheme.statusColors.expired
        owedToYou ->
            formatSignedFinanceAmount(debt.amountCents, locale) to ShareMateTheme.statusColors.fresh
        else -> formatUnsignedFinanceAmount(debt.amountCents, locale) to AppTagDefaults.colors()
      }
  Column {
    AppListRow(
        title =
            if (youOwe || owedToYou) otherName
            else
                stringResource(
                    R.string.balances_row_between,
                    otherName,
                    memberLabel(debt.creditorId, me, names)),
        subtitle =
            when {
              youOwe -> stringResource(R.string.balances_row_you_owe, otherName)
              owedToYou -> stringResource(R.string.balances_row_owes_you)
              else -> stringResource(R.string.balances_row_between_subtitle)
            },
        leading = { MemberAvatar(otherId, state.memberPhotos[otherId]) },
        trailing = { AppTag(tag.first, colors = tag.second) })
    if (youOwe && onSettle != null) {
      Row(
          Modifier.fillMaxWidth().padding(bottom = Dimens.spacingS),
          horizontalArrangement = Arrangement.End) {
            Button(
                onClick = { onSettle(debt) },
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = ComponentLayout.chipHorizontalPadding),
                modifier =
                    Modifier.height(ComponentLayout.chipHeight).testTag(BalancesTestTags.SETTLE)) {
                  Text(
                      stringResource(R.string.settlement_action),
                      style = MaterialTheme.typography.labelLarge)
                }
          }
    }
  }
}

/**
 * The round photo of the member [memberId], or a placeholder when [photoUrl] is null or fails. It
 * is decorative: the member's name is always shown next to it.
 */
@Composable
internal fun MemberAvatar(
    memberId: String,
    photoUrl: String?,
    size: Dp = BalancesLayout.avatarSize,
    iconSize: Dp = BalancesLayout.avatarIconSize,
) {
  ProfileAvatar(
      photoUrl = photoUrl,
      size = size,
      iconSize = iconSize,
      contentDescription = null,
      photoTestTag = BalancesTestTags.photo(memberId),
      placeholderTestTag = BalancesTestTags.placeholder(memberId))
}

/**
 * A centered status: an [icon] in a pastel bubble of [colors], a [message], and a retry button when
 * [onRetry] is given.
 */
@Composable
private fun BalanceStatus(
    icon: ImageVector,
    colors: StatusColor,
    message: String,
    onRetry: (() -> Unit)? = null,
) {
  Column(
      Modifier.fillMaxWidth().padding(vertical = Dimens.spacingL),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        Box(
            Modifier.size(BalancesLayout.statusBubbleSize)
                .background(colors.container, CircleShape),
            contentAlignment = Alignment.Center) {
              Icon(
                  icon,
                  contentDescription = null,
                  tint = colors.content,
                  modifier = Modifier.size(BalancesLayout.statusIconSize))
            }
        Text(
            message,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium)
        if (onRetry != null) {
          AppPrimaryButton(
              text = stringResource(R.string.household_retry),
              onClick = onRetry,
              modifier = Modifier.testTag(BalancesTestTags.RETRY))
        }
      }
}

/** Formats the current member or a known household member for balance and payment rows. */
@Composable
internal fun memberLabel(
    userId: String,
    currentUserId: String,
    names: Map<String, String>,
): String =
    if (userId == currentUserId) stringResource(R.string.balances_you)
    else names[userId] ?: stringResource(R.string.balances_unknown_member)

/** Formats exact integer cents as CHF for the supplied locale without floating-point rounding. */
internal fun formatFinanceAmount(cents: Long, locale: Locale): String =
    NumberFormat.getCurrencyInstance(locale)
        .apply { currency = Currency.getInstance(FinanceAmounts.CURRENCY_CODE) }
        .formatCents(cents)

/**
 * Formats the size of exact integer cents with the currency code after the number and no sign, such
 * as `15.00 CHF`, for a debt that involves neither side as the current user. The number keeps the
 * [locale]'s separators.
 */
internal fun formatUnsignedFinanceAmount(cents: Long, locale: Locale): String =
    NumberFormat.getNumberInstance(locale).formatCents(cents, absolute = true) +
        FinanceAmounts.AMOUNT_CURRENCY_SEPARATOR +
        FinanceAmounts.CURRENCY_CODE

/**
 * Formats exact integer cents as a signed balance with the currency code after the number, such as
 * `+30.00 CHF`, `-92.88 CHF` or `0.00 CHF`. The number keeps the [locale]'s separators; the sign is
 * explicit so a debt never reads like a credit.
 */
internal fun formatSignedFinanceAmount(cents: Long, locale: Locale): String {
  val sign =
      when {
        cents > 0 -> FinanceAmounts.SIGN_POSITIVE
        cents < 0 -> FinanceAmounts.SIGN_NEGATIVE
        else -> FinanceAmounts.SIGN_NONE
      }
  return sign + formatUnsignedFinanceAmount(cents, locale)
}

/**
 * Formats exact integer cents with [FinanceAmounts.DECIMAL_SCALE] fraction digits and no
 * floating-point rounding; the one place that sets the finance scale on a formatter. With
 * [absolute], the sign is dropped (also for [Long.MIN_VALUE]).
 */
private fun NumberFormat.formatCents(cents: Long, absolute: Boolean = false): String {
  minimumFractionDigits = FinanceAmounts.DECIMAL_SCALE
  maximumFractionDigits = FinanceAmounts.DECIMAL_SCALE
  val value = BigDecimal.valueOf(cents, FinanceAmounts.DECIMAL_SCALE)
  return format(if (absolute) value.abs() else value)
}
