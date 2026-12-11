package io.github.flypatang.khata.ui.reports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.report.MonthSummary
import io.github.flypatang.khata.core.report.MonthTotals
import io.github.flypatang.khata.core.report.Reports
import io.github.flypatang.khata.data.Repository
import io.github.flypatang.khata.data.Settings
import io.github.flypatang.khata.data.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.YearMonth

/**
 * One row of "Spending by category". [colorArgb] is 0 for uncategorised and deleted categories.
 * [percent] is the share of the month's expenses (integer), [barFraction] the width of the bar
 * relative to the largest row.
 */
data class CategorySpend(
    val name: String,
    val colorArgb: Int,
    val amountMinor: Long,
    val percent: Int,
    val barFraction: Float,
)

data class ReportsUiState(
    val settings: Settings = Settings(),
    val month: YearMonth,
    val summary: MonthSummary? = null,
    val spendRows: List<CategorySpend> = emptyList(),
    val trend: List<MonthTotals> = emptyList(),
)

class ReportsViewModel(
    private val repository: Repository,
    settingsStore: SettingsStore,
) : ViewModel() {

    private val selectedMonth = MutableStateFlow(YearMonth.now())

    val month: StateFlow<YearMonth> = selectedMonth.asStateFlow()

    val state: StateFlow<ReportsUiState> = combine(
        repository.transactions,
        repository.categories,
        settingsStore.settings,
        selectedMonth,
    ) { transactions, categories, settings, month ->
        buildState(transactions, categories, settings, month)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        ReportsUiState(month = YearMonth.now()),
    )

    fun selectMonth(month: YearMonth) {
        selectedMonth.value = month
    }

    private fun buildState(
        transactions: List<TransactionRecord>,
        categories: List<CategoryRecord>,
        settings: Settings,
        month: YearMonth,
    ): ReportsUiState {
        val summary = Reports.monthSummary(transactions, month)
        val categoriesById = categories.associateBy { it.id }
        val total = summary.expenseMinor
        val largest = summary.expenseByCategory.values.maxOfOrNull { it } ?: 0L

        val spendRows = summary.expenseByCategory
            .map { (categoryId, amount) ->
                val category = if (categoryId == null) null else categoriesById[categoryId]
                val name = when {
                    categoryId == null -> "Uncategorised"
                    category == null -> "Deleted category"
                    else -> category.name
                }
                CategorySpend(
                    name = name,
                    colorArgb = category?.colorArgb ?: 0,
                    amountMinor = amount,
                    percent = if (total > 0) (amount * 100 / total).toInt() else 0,
                    barFraction = if (largest > 0) amount.toFloat() / largest.toFloat() else 0f,
                )
            }
            .sortedByDescending { it.amountMinor }

        return ReportsUiState(
            settings = settings,
            month = month,
            summary = summary,
            spendRows = spendRows,
            trend = Reports.monthlyTrend(transactions, month, 6),
        )
    }
}
