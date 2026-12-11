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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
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

    /** The current month. Ticks over on its own (see init) so a long-lived ViewModel does not show a stale month. */
    private val month = MutableStateFlow(YearMonth.now())

    init {
        viewModelScope.launch {
            while (isActive) {
                delay(60_000)
                month.value = YearMonth.now()
            }
        }
    }

    val state: StateFlow<BudgetsUiState> = combine(
        repository.transactions,
        repository.categories,
        repository.budgets,
        settingsStore.settings,
        month,
    ) { transactions, categories, budgets, settings, _ ->
        // Recomputed on every emission, so a re-emission after midnight picks up the new month.
        val currentMonth = YearMonth.now()
        val summary = Reports.monthSummary(transactions, currentMonth)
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
            month = currentMonth,
            rows = rows,
            totalBudgetedMinor = budgeted.sumOf { it.budget?.amountMinor ?: 0L },
            totalSpentMinor = budgeted.sumOf { it.spentMinor },
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        BudgetsUiState(month = YearMonth.now()),
    )

    /** amountMinor <= 0 removes the budget. */
    fun setBudget(categoryId: Long, amountMinor: Long) {
        viewModelScope.launch { repository.setBudget(categoryId, amountMinor) }
    }
}
