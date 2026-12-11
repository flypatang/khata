package io.github.flypatang.khata.core.model

import kotlinx.serialization.Serializable

/*
 * The portable data model. These records are what a backup contains and what the pure
 * logic in :core operates on. The Android app maps its Room entities to and from them.
 *
 * Money is always a Long count of minor units (paise, cents). Never a floating point number.
 * Dates are epoch days (java.time.LocalDate.toEpochDay()); timestamps are epoch milliseconds.
 */

enum class AccountType { CASH, BANK, CARD, SAVINGS, INVESTMENT, LOAN }

enum class TxType { EXPENSE, INCOME, TRANSFER }

enum class CategoryKind { EXPENSE, INCOME }

enum class Frequency { DAILY, WEEKLY, MONTHLY, YEARLY }

@Serializable
data class AccountRecord(
    val id: Long,
    val name: String,
    val type: AccountType,
    val openingBalanceMinor: Long = 0,
    val archived: Boolean = false,
    val createdAt: Long = 0,
)

@Serializable
data class CategoryRecord(
    val id: Long,
    val name: String,
    val kind: CategoryKind,
    val colorArgb: Int = 0,
    val archived: Boolean = false,
)

/**
 * [amountMinor] is always positive; [type] gives it its direction.
 * EXPENSE takes money out of [accountId], INCOME puts it in, TRANSFER moves it from
 * [accountId] to [toAccountId]. Only a TRANSFER has a [toAccountId]; a TRANSFER has no category.
 */
@Serializable
data class TransactionRecord(
    val id: Long,
    val type: TxType,
    val amountMinor: Long,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val dateEpochDay: Long,
    val payee: String = "",
    val note: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** A monthly spending limit for one expense category. At most one per category. */
@Serializable
data class BudgetRecord(
    val id: Long,
    val categoryId: Long,
    val amountMinor: Long,
)

/** A template that turns into a real transaction on [nextDateEpochDay], then moves forward. */
@Serializable
data class RecurringRecord(
    val id: Long,
    val type: TxType,
    val amountMinor: Long,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val payee: String = "",
    val note: String = "",
    val frequency: Frequency,
    val interval: Int = 1,
    val nextDateEpochDay: Long,
    val endDateEpochDay: Long? = null,
    /**
     * The day of the month a MONTHLY or YEARLY rule aims for (1..31), so that a rule on the 31st
     * returns to the 31st after a short month. 0 means "the day of [nextDateEpochDay]".
     */
    val anchorDayOfMonth: Int = 0,
)

/** Everything the app knows. One of these, gzipped and encrypted, is a backup file. */
@Serializable
data class Snapshot(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAt: Long,
    val appVersion: String = "",
    val accounts: List<AccountRecord> = emptyList(),
    val categories: List<CategoryRecord> = emptyList(),
    val transactions: List<TransactionRecord> = emptyList(),
    val budgets: List<BudgetRecord> = emptyList(),
    val recurring: List<RecurringRecord> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}
