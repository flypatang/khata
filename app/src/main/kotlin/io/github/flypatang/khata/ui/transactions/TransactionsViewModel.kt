package io.github.flypatang.khata.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.AppContainer
import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

data class TransactionsFilter(val month: YearMonth, val query: String)

data class TransactionsUiState(
    val settings: Settings = Settings(),
    val month: YearMonth = YearMonth.now(),
    val query: String = "",
    val accounts: Map<Long, AccountRecord> = emptyMap(),
    val categories: Map<Long, CategoryRecord> = emptyMap(),
    /** Transactions of the month grouped by day, newest day first. */
    val groups: List<Pair<Long, List<TransactionRecord>>> = emptyList(),
)

class TransactionsViewModel(container: AppContainer) : ViewModel() {
    private val repository = container.repository
    private val filter = MutableStateFlow(TransactionsFilter(YearMonth.now(), ""))

    val state: StateFlow<TransactionsUiState> = combine(
        filter,
        repository.accounts,
        repository.categories,
        repository.transactions,
        container.settingsStore.settings,
    ) { f, accounts, categories, transactions, settings ->
        val categoriesById = categories.associateBy { it.id }
        val query = f.query.trim()
        val inMonth = transactions.filter {
            YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) == f.month
        }
        val matching = if (query.isEmpty()) {
            inMonth
        } else {
            inMonth.filter { t ->
                t.payee.contains(query, ignoreCase = true) ||
                    t.note.contains(query, ignoreCase = true) ||
                    (t.categoryId?.let { categoriesById[it]?.name }
                        ?.contains(query, ignoreCase = true) == true)
            }
        }
        TransactionsUiState(
            settings = settings,
            month = f.month,
            query = f.query,
            accounts = accounts.associateBy { it.id },
            categories = categoriesById,
            groups = matching.groupBy { it.dateEpochDay }.map { (day, list) -> day to list },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TransactionsUiState())

    fun setMonth(month: YearMonth) = filter.update { it.copy(month = month) }

    fun setQuery(query: String) = filter.update { it.copy(query = query) }
}
