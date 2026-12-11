// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.finance

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.finance.DirectExpenseRepository
import com.android.sharemate.model.finance.HouseholdFinanceRepository
import com.android.sharemate.model.finance.ManualDebtQueue
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.profile.UserProfileRepository
import kotlinx.coroutines.flow.flowOf

/**
 * Receipts subpage for shared-household balances and reimbursement history. The ViewModel checks
 * household access before observing the ledger. [manualDebtOwner] retains queued debt feedback
 * across visits when supplied by the signed-in household flow.
 */
@Composable
fun BalancesRoute(
    finances: HouseholdFinanceRepository,
    households: com.android.sharemate.model.household.HouseholdRepository,
    auth: AuthRepository,
    household: Household,
    userId: String,
    profiles: UserProfileRepository,
    onBack: () -> Unit,
    creditorExpenses: DirectExpenseRepository? = null,
    manualDebts: ManualDebtQueue? = null,
    manualDebtOwner: ViewModelStoreOwner? = LocalViewModelStoreOwner.current,
    expenseChanges: ExpenseChangesViewModel? = null,
) {
  val debts =
      manualDebts?.let { queue ->
        viewModel<ManualDebtViewModel>(
            viewModelStoreOwner = checkNotNull(manualDebtOwner),
            key = "manual_debt_${userId}_${household.id}",
            factory =
                viewModelFactory {
                  initializer { ManualDebtViewModel(queue, creditorExpenses, household.id, userId) }
                })
      }
  val model: SettlementViewModel =
      viewModel(
          key = "balances_${userId}_${household.id}_${household.type}",
          factory =
              viewModelFactory {
                initializer {
                  SettlementViewModel(
                      finances,
                      households,
                      auth,
                      household.id,
                      userId,
                      debts?.pendingDirectDebtIds ?: flowOf(emptySet()),
                      createSavedStateHandle(),
                      profiles = profiles,
                      expenseChanges = expenseChanges)
                }
              })
  val expenses by model.managedExpenses.collectAsStateWithLifecycle(emptyList())
  val expenseFeedback = expenseChanges?.feedback?.collectAsStateWithLifecycle()?.value.orEmpty()
  val state by model.state.collectAsStateWithLifecycle()
  val recipients by model.manualDebtRecipients.collectAsStateWithLifecycle(emptyMap())
  val ownDebts by model.ownManualDebts.collectAsStateWithLifecycle(emptyList())
  val dialogs = rememberManualDebtDialogState()
  val photos = (state as? SettlementUiState.Ready)?.memberPhotos.orEmpty()
  // Manual debts need a known household, even an empty offline one.
  val manual =
      debts?.takeIf { state is SettlementUiState.Ready || state is SettlementUiState.Offline }
  // The dialogs outlive the hidden manual debts: close them, or Retry would reopen them.
  LaunchedEffect(manual == null) { if (manual == null) dialogs.closeAll() }
  SettlementBalances(
      state,
      model::retryLoading,
      model::settle,
      model::retrySettlement,
      onBack,
      onSetVoided = model::setSettlementVoided,
      expenseChangeRejected = expenseFeedback.containsValue(ExpenseFeedback.REJECTED),
      expenseControls =
          if (state is SettlementUiState.Ready && expenses.isNotEmpty()) {
            { ExpenseControls(expenses, model::changeExpense) }
          } else null,
      manualDebtAction = manual?.let { { ManualDebtAction(it, recipients, dialogs) } },
      manualDebtList =
          manual?.let { { ManualDebtList(it, recipients, ownDebts, photos, dialogs) } })
  if (manual != null) ManualDebtDialogs(manual, recipients, ownDebts, photos, dialogs)
}
