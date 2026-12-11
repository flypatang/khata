package io.github.flypatang.khata.core.report

import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.BudgetRecord
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.model.TxType
import java.time.LocalDate
import java.time.YearMonth

data class MonthSummary(
    val incomeMinor: Long, val expenseMinor: Long,
    /** Expense totals per category id; null key = uncategorised. */
    val expenseByCategory: Map<Long?, Long>,
    val incomeByCategory: Map<Long?, Long>,
)
data class MonthTotals(val month: YearMonth, val incomeMinor: Long, val expenseMinor: Long)
data class BudgetProgress(val budget: BudgetRecord, val spentMinor: Long)

object Reports {
    /** accountId -> opening balance + income - expense - transfers out + transfers in. Every
     *  account appears, including those with no transactions. */
    fun balances(accounts: List<AccountRecord>, transactions: List<TransactionRecord>): Map<Long, Long> {
        val balances = LinkedHashMap<Long, Long>()
        for (account in accounts) balances[account.id] = account.openingBalanceMinor
        fun adjust(accountId: Long, delta: Long) {
            // Transactions that point at an account not in the list are ignored.
            val current = balances[accountId] ?: return
            balances[accountId] = current + delta
        }
        for (t in transactions) {
            when (t.type) {
                TxType.INCOME -> adjust(t.accountId, t.amountMinor)
                TxType.EXPENSE -> adjust(t.accountId, -t.amountMinor)
                TxType.TRANSFER -> {
                    adjust(t.accountId, -t.amountMinor)
                    t.toAccountId?.let { adjust(it, t.amountMinor) }
                }
            }
        }
        return balances
    }

    /** Transfers count as neither income nor expense. */
    fun monthSummary(transactions: List<TransactionRecord>, month: YearMonth): MonthSummary {
        var income = 0L
        var expense = 0L
        val expenseByCategory = LinkedHashMap<Long?, Long>()
        val incomeByCategory = LinkedHashMap<Long?, Long>()
        for (t in transactions) {
            if (monthOf(t.dateEpochDay) != month) continue
            when (t.type) {
                TxType.INCOME -> {
                    income += t.amountMinor
                    incomeByCategory[t.categoryId] = (incomeByCategory[t.categoryId] ?: 0L) + t.amountMinor
                }
                TxType.EXPENSE -> {
                    expense += t.amountMinor
                    expenseByCategory[t.categoryId] = (expenseByCategory[t.categoryId] ?: 0L) + t.amountMinor
                }
                TxType.TRANSFER -> Unit
            }
        }
        return MonthSummary(income, expense, expenseByCategory, incomeByCategory)
    }

    /** [months] entries ending at [endMonth], oldest first, with zeros for empty months. */
    fun monthlyTrend(transactions: List<TransactionRecord>, endMonth: YearMonth, months: Int): List<MonthTotals> {
        if (months < 1) return emptyList()
        val income = HashMap<YearMonth, Long>()
        val expense = HashMap<YearMonth, Long>()
        for (t in transactions) {
            when (t.type) {
                TxType.INCOME -> income.merge(monthOf(t.dateEpochDay), t.amountMinor, Long::plus)
                TxType.EXPENSE -> expense.merge(monthOf(t.dateEpochDay), t.amountMinor, Long::plus)
                TxType.TRANSFER -> Unit
            }
        }
        return (months - 1 downTo 0).map { back ->
            val month = endMonth.minusMonths(back.toLong())
            MonthTotals(month, income[month] ?: 0L, expense[month] ?: 0L)
        }
    }

    /** Spending is the sum of expenses in the month for each budget's category, in budget order. */
    fun budgetProgress(
        budgets: List<BudgetRecord>,
        transactions: List<TransactionRecord>,
        month: YearMonth,
    ): List<BudgetProgress> {
        val spentByCategory = HashMap<Long, Long>()
        for (t in transactions) {
            val categoryId = t.categoryId ?: continue
            if (t.type != TxType.EXPENSE || monthOf(t.dateEpochDay) != month) continue
            spentByCategory.merge(categoryId, t.amountMinor, Long::plus)
        }
        return budgets.map { BudgetProgress(it, spentByCategory[it.categoryId] ?: 0L) }
    }

    private fun monthOf(epochDay: Long): YearMonth = YearMonth.from(LocalDate.ofEpochDay(epochDay))
}
