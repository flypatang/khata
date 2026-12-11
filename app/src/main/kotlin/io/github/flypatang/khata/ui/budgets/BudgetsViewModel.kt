package io.github.flypatang.khata.ui.budgets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.core.model.BudgetRecord
import io.github.flypatang.khata.core.model.CategoryKind
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.report.Reports
import io.github.flypatang.khata.data.Repository
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.data.SettingsStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth

/** One non-archived expense category for the current month. */
data class BudgetRow(
    val category: CategoryRecord,
    val spentMinor: Long,
    val budget: BudgetRecord?,
)

data class BudgetsUiState(
    val settings: Settings = Settings(),
    val month: YearMonth,
    val rows: List<BudgetRow> = emptyList(),
    /** Sum of the budgets of the rows shown. */
    val totalBudgetedMinor: Long = 0,
    /** Spent this month in the categories that have a budget. */
    val totalSpentMinor: Long = 0,
) {
    val remainingMinor: Long get() = totalBudgetedMinor - totalSpentMinor
}

class BudgetsViewModel(
    private val repository: Repository,
    settingsStore: SettingsStore,
) : ViewModel() {

    private val month: YearMonth = YearMonth.now()

    val state: StateFlow<BudgetsUiState> = combine(
        repository.transactions,
        repository.categories,
        repository.budgets,
        settingsStore.settings,
    ) { transactions, categories, budgets, settings ->
        val summary = Reports.monthSummary(transactions, month)
        val budgetByCategory = budgets.associateBy { it.categoryId }
        // Categories with a budget first; the stable sort keeps the repository order otherwise.
        val rows = categories
            .filter { it.kind == CategoryKind.EXPENSE && !it.archived }
            .map { c ->
                BudgetRow(
                    category = c,
                    spentMinor = summary.expenseByCategory[c.id] ?: 0L,
                    budget = budgetByCategory[c.id],
                )
            }
            .sortedByDescending { it.budget != null }
        val budgeted = rows.filter { it.budget != null }
        BudgetsUiState(
            settings = settings,
            month = month,
            rows = rows,
            totalBudgetedMinor = budgeted.sumOf { it.budget?.amountMinor ?: 0L },
            totalSpentMinor = budgeted.sumOf { it.spentMinor },
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        BudgetsUiState(month = month),
    )

    /** amountMinor <= 0 removes the budget. */
    fun setBudget(categoryId: Long, amountMinor: Long) {
        viewModelScope.launch { repository.setBudget(categoryId, amountMinor) }
    }
}
