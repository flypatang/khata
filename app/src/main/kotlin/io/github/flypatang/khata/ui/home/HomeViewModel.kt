package io.github.flypatang.khata.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.flypatang.khata.AppContainer
import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.report.Reports
import io.github.flypatang.khata.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.YearMonth

data class AccountBalance(val account: AccountRecord, val balanceMinor: Long)

data class HomeUiState(
    val settings: Settings = Settings(),
    /** Sum of the balances of the accounts that are not archived. */
    val totalMinor: Long = 0,
    val accounts: List<AccountBalance> = emptyList(),
    val incomeMinor: Long = 0,
    val expenseMinor: Long = 0,
    val recent: List<TransactionRecord> = emptyList(),
    val accountsById: Map<Long, AccountRecord> = emptyMap(),
    val categoriesById: Map<Long, CategoryRecord> = emptyMap(),
)

class HomeViewModel(container: AppContainer) : ViewModel() {
    /** The current month; the screen calls [refreshClock] on resume so it never goes stale. */
    private val clock = MutableStateFlow(YearMonth.now())

    fun refreshClock() {
        clock.value = YearMonth.now()
    }

    val state: StateFlow<HomeUiState> = combine(
        container.repository.accounts,
        container.repository.categories,
        container.repository.transactions,
        container.settingsStore.settings,
        clock,
    ) { accounts, categories, transactions, settings, month ->
        val balances = Reports.balances(accounts, transactions)
        val active = accounts.filter { !it.archived }
        val thisMonth = Reports.monthSummary(transactions, month)
        HomeUiState(
            settings = settings,
            totalMinor = active.sumOf { balances[it.id] ?: 0L },
            accounts = active.map { AccountBalance(it, balances[it.id] ?: 0L) },
            incomeMinor = thisMonth.incomeMinor,
            expenseMinor = thisMonth.expenseMinor,
            // The repository already orders transactions newest first.
            recent = transactions.take(10),
            accountsById = accounts.associateBy { it.id },
            categoriesById = categories.associateBy { it.id },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())
}
