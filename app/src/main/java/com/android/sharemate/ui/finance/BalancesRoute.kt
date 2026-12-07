// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.finance

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.finance.ExpenseChangesRepository
import com.android.sharemate.model.finance.HouseholdFinanceRepository
import com.android.sharemate.model.finance.ManualDebtQueue
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.profile.UserProfileRepository

/** Navigation path owned by the Receipts tab. */
internal const val BALANCES_ROUTE = "receipts/balances"

/**
 * Receipts subpage for shared-household balances. The entry is hidden for private fridges. Personal
 * payment history belongs to a separate feature. The ViewModel checks access again before reading
 * expenses; a changed household type creates a fresh instance.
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
    manualDebts: ManualDebtQueue? = null,
    expenseChanges: ExpenseChangesRepository? = null,
) {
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
                      createSavedStateHandle(),
                      profiles = profiles,
                      expenseChanges = expenseChanges)
                }
              })
  val state by model.state.collectAsStateWithLifecycle()
  val recipients by model.manualDebtRecipients.collectAsStateWithLifecycle(emptyMap())
  val ownDebts by model.ownManualDebts.collectAsStateWithLifecycle(emptyList())
  val debts =
      manualDebts?.let { queue ->
        viewModel<ManualDebtViewModel>(
            key = "manual_debt_${userId}_${household.id}",
            factory =
                viewModelFactory {
                  initializer { ManualDebtViewModel(queue, household.id, userId) }
                })
      }
  val expenses by model.managedExpenses.collectAsStateWithLifecycle(emptyList())
  SettlementBalances(
      state,
      model::retryLoading,
      model::settle,
      model::retrySettlement,
      onBack,
      expenseControls =
          if (state is SettlementUiState.Ready && expenses.isNotEmpty()) {
            { ExpenseControls(expenses, model::changeExpense) }
          } else null,
      manualDebt =
          if (debts != null &&
              (state is SettlementUiState.Ready || state is SettlementUiState.Offline)) {
            { ManualDebtControl(debts, recipients, ownDebts) }
          } else null)
}
