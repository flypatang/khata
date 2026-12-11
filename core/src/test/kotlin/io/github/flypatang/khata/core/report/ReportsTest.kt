package io.github.flypatang.khata.core.report

import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.AccountType
import io.github.flypatang.khata.core.model.BudgetRecord
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.model.TxType
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

class ReportsTest {
    private fun day(y: Int, m: Int, d: Int): Long = LocalDate.of(y, m, d).toEpochDay()

    private fun tx(
        id: Long,
        type: TxType,
        amount: Long,
        date: Long,
        account: Long = 1,
        to: Long? = null,
        category: Long? = null,
    ) = TransactionRecord(
        id = id, type = type, amountMinor = amount, accountId = account, toAccountId = to,
        categoryId = category, dateEpochDay = date,
    )

    // ---- balances ----

    @Test
    fun balanceIsOpeningPlusIncomeMinusExpense() {
        val accounts = listOf(AccountRecord(1, "Cash", AccountType.CASH, openingBalanceMinor = 1000))
        val txs = listOf(
            tx(1, TxType.INCOME, 500, day(2026, 1, 1)),
            tx(2, TxType.EXPENSE, 200, day(2026, 1, 2)),
        )
        assertEquals(mapOf(1L to 1300L), Reports.balances(accounts, txs))
    }

    @Test
    fun transfersMoveMoneyBetweenAccountsAndNetToZero() {
        val accounts = listOf(
            AccountRecord(1, "Cash", AccountType.CASH, openingBalanceMinor = 1000),
            AccountRecord(2, "Bank", AccountType.BANK, openingBalanceMinor = 50),
        )
        val txs = listOf(tx(1, TxType.TRANSFER, 300, day(2026, 1, 1), account = 1, to = 2))
        assertEquals(mapOf(1L to 700L, 2L to 350L), Reports.balances(accounts, txs))
    }

    @Test
    fun everyAccountAppearsEvenWithoutTransactions() {
        val accounts = listOf(
            AccountRecord(1, "Cash", AccountType.CASH),
            AccountRecord(7, "Loan", AccountType.LOAN, openingBalanceMinor = -9000),
        )
        assertEquals(mapOf(1L to 0L, 7L to -9000L), Reports.balances(accounts, emptyList()))
    }

    @Test
    fun transactionsForUnknownAccountsAreIgnored() {
        val accounts = listOf(AccountRecord(1, "Cash", AccountType.CASH, openingBalanceMinor = 100))
        val txs = listOf(
            tx(1, TxType.EXPENSE, 10, day(2026, 1, 1), account = 99),
            tx(2, TxType.TRANSFER, 10, day(2026, 1, 1), account = 1, to = 98),
        )
        assertEquals(mapOf(1L to 90L), Reports.balances(accounts, txs))
    }

    @Test
    fun balancesIgnoreDatesAndArchivedFlagSinceAllTransactionsCount() {
        val accounts = listOf(AccountRecord(1, "Old", AccountType.CASH, archived = true))
        val txs = listOf(tx(1, TxType.INCOME, 5, day(1999, 1, 1)), tx(2, TxType.INCOME, 5, day(2099, 1, 1)))
        assertEquals(mapOf(1L to 10L), Reports.balances(accounts, txs))
    }

    // ---- monthSummary ----

    @Test
    fun monthSummaryTotalsIncomeAndExpense() {
        val month = YearMonth.of(2026, 3)
        val txs = listOf(
            tx(1, TxType.INCOME, 1000, day(2026, 3, 1), category = 5),
            tx(2, TxType.EXPENSE, 300, day(2026, 3, 10), category = 7),
            tx(3, TxType.EXPENSE, 200, day(2026, 3, 11), category = 7),
            tx(4, TxType.EXPENSE, 50, day(2026, 3, 12), category = null),
        )
        val s = Reports.monthSummary(txs, month)
        assertEquals(1000L, s.incomeMinor)
        assertEquals(550L, s.expenseMinor)
        assertEquals(mapOf<Long?, Long>(7L to 500L, null to 50L), s.expenseByCategory)
        assertEquals(mapOf<Long?, Long>(5L to 1000L), s.incomeByCategory)
    }

    @Test
    fun transfersCountAsNeitherIncomeNorExpense() {
        val s = Reports.monthSummary(
            listOf(tx(1, TxType.TRANSFER, 999, day(2026, 3, 5), account = 1, to = 2)),
            YearMonth.of(2026, 3),
        )
        assertEquals(0L, s.incomeMinor)
        assertEquals(0L, s.expenseMinor)
        assertEquals(emptyMap(), s.expenseByCategory)
        assertEquals(emptyMap(), s.incomeByCategory)
    }

    @Test
    fun monthBoundariesAreInclusiveAndExact() {
        val txs = listOf(
            tx(1, TxType.EXPENSE, 1, day(2026, 2, 28)),
            tx(2, TxType.EXPENSE, 10, day(2026, 3, 1)),
            tx(3, TxType.EXPENSE, 100, day(2026, 3, 31)),
            tx(4, TxType.EXPENSE, 1000, day(2026, 4, 1)),
        )
        assertEquals(110L, Reports.monthSummary(txs, YearMonth.of(2026, 3)).expenseMinor)
    }

    @Test
    fun emptyMonthIsAllZero() {
        val s = Reports.monthSummary(emptyList(), YearMonth.of(2026, 3))
        assertEquals(MonthSummary(0, 0, emptyMap(), emptyMap()), s)
    }

    // ---- monthlyTrend ----

    @Test
    fun trendIsOldestFirstEndingAtEndMonth() {
        val trend = Reports.monthlyTrend(emptyList(), YearMonth.of(2026, 12), 3)
        assertEquals(
            listOf(YearMonth.of(2026, 10), YearMonth.of(2026, 11), YearMonth.of(2026, 12)),
            trend.map { it.month },
        )
    }

    @Test
    fun trendFillsEmptyMonthsWithZeros() {
        val txs = listOf(
            tx(1, TxType.INCOME, 700, day(2026, 1, 15)),
            tx(2, TxType.EXPENSE, 300, day(2026, 3, 2)),
        )
        val trend = Reports.monthlyTrend(txs, YearMonth.of(2026, 3), 4)
        assertEquals(
            listOf(
                MonthTotals(YearMonth.of(2025, 12), 0L, 0L),
                MonthTotals(YearMonth.of(2026, 1), 700L, 0L),
                MonthTotals(YearMonth.of(2026, 2), 0L, 0L),
                MonthTotals(YearMonth.of(2026, 3), 0L, 300L),
            ),
            trend,
        )
    }

    @Test
    fun trendCrossesYearBoundary() {
        val txs = listOf(tx(1, TxType.EXPENSE, 42, day(2025, 12, 31)), tx(2, TxType.EXPENSE, 8, day(2026, 1, 1)))
        val trend = Reports.monthlyTrend(txs, YearMonth.of(2026, 1), 2)
        assertEquals(listOf(42L, 8L), trend.map { it.expenseMinor })
    }

    @Test
    fun trendIgnoresTransfersAndTransactionsOutsideWindow() {
        val txs = listOf(
            tx(1, TxType.TRANSFER, 500, day(2026, 2, 1), account = 1, to = 2),
            tx(2, TxType.EXPENSE, 9, day(2025, 1, 1)),
            tx(3, TxType.EXPENSE, 9, day(2027, 1, 1)),
            tx(4, TxType.INCOME, 4, day(2026, 2, 5)),
        )
        val trend = Reports.monthlyTrend(txs, YearMonth.of(2026, 2), 2)
        assertEquals(listOf(0L, 4L), trend.map { it.incomeMinor })
        assertEquals(listOf(0L, 0L), trend.map { it.expenseMinor })
    }

    @Test
    fun trendOfZeroOrNegativeMonthsIsEmpty() {
        assertEquals(emptyList(), Reports.monthlyTrend(emptyList(), YearMonth.of(2026, 1), 0))
        assertEquals(emptyList(), Reports.monthlyTrend(emptyList(), YearMonth.of(2026, 1), -2))
    }

    @Test
    fun trendOfOneMonthIsJustEndMonth() {
        val txs = listOf(tx(1, TxType.EXPENSE, 5, day(2026, 6, 6)))
        assertEquals(listOf(MonthTotals(YearMonth.of(2026, 6), 0L, 5L)), Reports.monthlyTrend(txs, YearMonth.of(2026, 6), 1))
    }

    // ---- budgetProgress ----

    @Test
    fun budgetProgressSumsExpensesInMonthForItsCategory() {
        val budgets = listOf(BudgetRecord(1, categoryId = 7, amountMinor = 1000), BudgetRecord(2, categoryId = 8, amountMinor = 500))
        val txs = listOf(
            tx(1, TxType.EXPENSE, 300, day(2026, 5, 1), category = 7),
            tx(2, TxType.EXPENSE, 200, day(2026, 5, 31), category = 7),
            tx(3, TxType.EXPENSE, 999, day(2026, 6, 1), category = 7),
            tx(4, TxType.INCOME, 999, day(2026, 5, 2), category = 7),
            tx(5, TxType.TRANSFER, 999, day(2026, 5, 3), account = 1, to = 2, category = 8),
            tx(6, TxType.EXPENSE, 1, day(2026, 5, 4), category = null),
        )
        val progress = Reports.budgetProgress(budgets, txs, YearMonth.of(2026, 5))
        assertEquals(listOf(BudgetProgress(budgets[0], 500L), BudgetProgress(budgets[1], 0L)), progress)
    }

    // ---- overflow ----

    @Test
    fun monthSummarySaturatesInsteadOfWrapping() {
        val txs = listOf(
            tx(1, TxType.EXPENSE, Long.MAX_VALUE, day(2026, 3, 1), category = 7),
            tx(2, TxType.EXPENSE, Long.MAX_VALUE, day(2026, 3, 2), category = 7),
            tx(3, TxType.INCOME, Long.MAX_VALUE, day(2026, 3, 3), category = 5),
            tx(4, TxType.INCOME, Long.MAX_VALUE, day(2026, 3, 4), category = 5),
        )
        val s = Reports.monthSummary(txs, YearMonth.of(2026, 3))
        assertEquals(Long.MAX_VALUE, s.expenseMinor)
        assertEquals(Long.MAX_VALUE, s.incomeMinor)
        assertEquals(mapOf<Long?, Long>(7L to Long.MAX_VALUE), s.expenseByCategory)
        assertEquals(mapOf<Long?, Long>(5L to Long.MAX_VALUE), s.incomeByCategory)
    }

    @Test
    fun balancesSaturateAtBothLimits() {
        val accounts = listOf(AccountRecord(1, "Cash", AccountType.CASH))
        val expenses = listOf(
            tx(1, TxType.EXPENSE, Long.MAX_VALUE, day(2026, 1, 1)),
            tx(2, TxType.EXPENSE, Long.MAX_VALUE, day(2026, 1, 2)),
        )
        assertEquals(mapOf(1L to Long.MIN_VALUE), Reports.balances(accounts, expenses))

        val incomes = listOf(
            tx(1, TxType.INCOME, Long.MAX_VALUE, day(2026, 1, 1)),
            tx(2, TxType.INCOME, Long.MAX_VALUE, day(2026, 1, 2)),
        )
        assertEquals(mapOf(1L to Long.MAX_VALUE), Reports.balances(accounts, incomes))
    }

    @Test
    fun transferSaturatesOnDestination() {
        val accounts = listOf(
            AccountRecord(1, "Cash", AccountType.CASH, openingBalanceMinor = Long.MAX_VALUE - 5),
            AccountRecord(2, "Bank", AccountType.BANK, openingBalanceMinor = Long.MAX_VALUE),
        )
        val txs = listOf(tx(1, TxType.TRANSFER, 100, day(2026, 1, 1), account = 1, to = 2))
        assertEquals(mapOf(1L to Long.MAX_VALUE - 105, 2L to Long.MAX_VALUE), Reports.balances(accounts, txs))
    }

    @Test
    fun monthlyTrendSaturates() {
        val txs = listOf(
            tx(1, TxType.EXPENSE, Long.MAX_VALUE, day(2026, 2, 1)),
            tx(2, TxType.EXPENSE, Long.MAX_VALUE, day(2026, 2, 2)),
            tx(3, TxType.INCOME, Long.MAX_VALUE, day(2026, 2, 3)),
            tx(4, TxType.INCOME, Long.MAX_VALUE, day(2026, 2, 4)),
        )
        val feb = Reports.monthlyTrend(txs, YearMonth.of(2026, 2), 1).single()
        assertEquals(Long.MAX_VALUE, feb.expenseMinor)
        assertEquals(Long.MAX_VALUE, feb.incomeMinor)
    }

    @Test
    fun budgetProgressSaturates() {
        val budgets = listOf(BudgetRecord(1, categoryId = 7, amountMinor = 1000))
        val txs = listOf(
            tx(1, TxType.EXPENSE, Long.MAX_VALUE, day(2026, 5, 1), category = 7),
            tx(2, TxType.EXPENSE, Long.MAX_VALUE, day(2026, 5, 2), category = 7),
        )
        assertEquals(Long.MAX_VALUE, Reports.budgetProgress(budgets, txs, YearMonth.of(2026, 5)).single().spentMinor)
    }

    @Test
    fun budgetProgressKeepsBudgetOrderAndIsEmptyForNoBudgets() {
        assertEquals(emptyList(), Reports.budgetProgress(emptyList(), emptyList(), YearMonth.of(2026, 5)))
        val budgets = listOf(BudgetRecord(9, 3, 10), BudgetRecord(4, 1, 10))
        assertEquals(listOf(9L, 4L), Reports.budgetProgress(budgets, emptyList(), YearMonth.of(2026, 5)).map { it.budget.id })
    }
}
