package com.android.sharemate.ui.finance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.finance.ExpenseChange
import com.android.sharemate.model.finance.ExpenseChangesRepository
import com.android.sharemate.model.finance.SharedExpense
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Keeps feedback for one account and household while the user navigates away from Balances. */
class ExpenseChangesViewModel(private val repository: ExpenseChangesRepository) : ViewModel() {
  private val changes = MutableStateFlow(emptyMap<String, ExpenseFeedback>())
  internal val feedback = changes.asStateFlow()

  internal fun queue(expense: SharedExpense, change: ExpenseChange): Boolean {
    val confirmation =
        try {
          repository.queueChange(expense, change)
        } catch (_: IllegalArgumentException) {
          return false
        }
    changes.update { it + (expense.id to ExpenseFeedback.PENDING) }
    viewModelScope.launch {
      val result = confirmation.await()
      changes.update {
        if (result.isSuccess) it - expense.id else it + (expense.id to ExpenseFeedback.REJECTED)
      }
    }
    return true
  }
}
