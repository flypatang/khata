package io.github.flypatang.khata.data

import androidx.room.withTransaction
import io.github.flypatang.khata.core.csv.CsvTransaction
import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.AccountType
import io.github.flypatang.khata.core.model.BudgetRecord
import io.github.flypatang.khata.core.model.CategoryKind
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.model.RecurringRecord
import io.github.flypatang.khata.core.model.Snapshot
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.model.TxType
import io.github.flypatang.khata.core.money.MoneyFormat
import io.github.flypatang.khata.core.recurring.Recurrence
import io.github.flypatang.khata.data.db.AccountEntity
import io.github.flypatang.khata.data.db.BudgetEntity
import io.github.flypatang.khata.data.db.CategoryEntity
import io.github.flypatang.khata.data.db.KhataDatabase
import io.github.flypatang.khata.data.db.TransactionEntity
import io.github.flypatang.khata.data.db.toEntity
import io.github.flypatang.khata.data.db.toRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate

class Repository(private val db: KhataDatabase) {

    val accounts: Flow<List<AccountRecord>> =
        db.accountDao().observeAll().map { list -> list.map { it.toRecord() } }

    val categories: Flow<List<CategoryRecord>> =
        db.categoryDao().observeAll().map { list -> list.map { it.toRecord() } }

    val transactions: Flow<List<TransactionRecord>> =
        db.transactionDao().observeAll().map { list -> list.map { it.toRecord() } }

    val budgets: Flow<List<BudgetRecord>> =
        db.budgetDao().observeAll().map { list -> list.map { it.toRecord() } }

    val recurring: Flow<List<RecurringRecord>> =
        db.recurringDao().observeAll().map { list -> list.map { it.toRecord() } }

    suspend fun getTransaction(id: Long): TransactionRecord? =
        db.transactionDao().get(id)?.toRecord()

    /** id == 0 inserts, otherwise updates. Returns the row id. Sets createdAt/updatedAt. */
    suspend fun saveAccount(a: AccountRecord): Long {
        val now = System.currentTimeMillis()
        return db.withTransaction {
            val dao = db.accountDao()
            if (a.id == 0L) {
                dao.insert(a.copy(createdAt = now).toEntity())
            } else {
                val entity = a.copy(createdAt = dao.get(a.id)?.createdAt ?: now).toEntity()
                if (dao.update(entity) == 0) dao.insert(entity)
                a.id
            }
        }
    }

    suspend fun saveCategory(c: CategoryRecord): Long = db.withTransaction {
        val dao = db.categoryDao()
        val entity = c.toEntity()
        if (c.id == 0L) {
            dao.insert(entity)
        } else {
            if (dao.update(entity) == 0) dao.insert(entity)
            c.id
        }
    }

    /**
     * Validates and normalises the record: amountMinor must be positive; a TRANSFER needs a
     * toAccountId different from accountId and has no category; other types have no toAccountId.
     * @throws IllegalArgumentException when the invariants do not hold
     */
    suspend fun saveTransaction(t: TransactionRecord): Long {
        val n = t.normalised()
        val now = System.currentTimeMillis()
        return db.withTransaction {
            val dao = db.transactionDao()
            if (n.id == 0L) {
                dao.insert(n.copy(createdAt = now, updatedAt = now).toEntity())
            } else {
                val existing = dao.get(n.id)
                val entity = n.copy(createdAt = existing?.createdAt ?: now, updatedAt = now).toEntity()
                if (dao.update(entity) == 0) dao.insert(entity)
                n.id
            }
        }
    }

    /**
     * Same invariants as [saveTransaction]. The chosen next date sets the day-of-month anchor, so
     * a rule saved on the 31st keeps returning to the 31st (see Recurrence.due).
     */
    suspend fun saveRecurring(r: RecurringRecord): Long {
        val base = r.normalised()
        return db.withTransaction {
            val dao = db.recurringDao()
            // Keep the stored anchor when the next date is unchanged (e.g. only the note was edited
            // on a rule whose date was clamped: anchor 31, next date 28 Feb). Otherwise derive it.
            val existing = if (base.id != 0L) dao.get(base.id) else null
            val anchor = if (existing != null &&
                existing.nextDateEpochDay == base.nextDateEpochDay &&
                existing.anchorDayOfMonth in 1..31
            ) {
                existing.anchorDayOfMonth
            } else {
                LocalDate.ofEpochDay(base.nextDateEpochDay).dayOfMonth
            }
            val n = base.copy(anchorDayOfMonth = anchor)
            val entity = n.toEntity()
            if (n.id == 0L) {
                dao.insert(entity)
            } else {
                if (dao.update(entity) == 0) dao.insert(entity)
                n.id
            }
        }
    }

    /** amountMinor <= 0 removes the category's budget. */
    suspend fun setBudget(categoryId: Long, amountMinor: Long) {
        db.withTransaction {
            val dao = db.budgetDao()
            if (amountMinor <= 0) {
                dao.deleteByCategory(categoryId)
            } else {
                val existing = dao.forCategory(categoryId)
                if (existing == null) {
                    dao.insert(BudgetEntity(categoryId = categoryId, amountMinor = amountMinor))
                } else {
                    dao.update(existing.copy(amountMinor = amountMinor))
                }
            }
        }
    }

    suspend fun deleteTransaction(id: Long) = db.transactionDao().deleteById(id)

    suspend fun deleteRecurring(id: Long) = db.recurringDao().deleteById(id)

    /** Refuses (returns false) when transactions or recurring rules still use the account. */
    suspend fun deleteAccount(id: Long): Boolean = db.withTransaction {
        val inUse = db.transactionDao().countForAccount(id) > 0 ||
            db.recurringDao().countForAccount(id) > 0
        if (inUse) {
            false
        } else {
            db.accountDao().deleteById(id)
            true
        }
    }

    /** Clears categoryId on the transactions and recurring rules that used it, removes its budget. */
    suspend fun deleteCategory(id: Long) = db.withTransaction {
        db.transactionDao().clearCategory(id)
        db.recurringDao().clearCategory(id)
        db.budgetDao().deleteByCategory(id)
        db.categoryDao().deleteById(id)
    }

    /** Inserts the default categories and a "Cash" account when the database is empty. */
    suspend fun seedIfEmpty() {
        db.withTransaction {
            val accountDao = db.accountDao()
            val categoryDao = db.categoryDao()
            if (accountDao.count() == 0 && categoryDao.count() == 0) {
                accountDao.insert(
                    AccountEntity(name = "Cash", type = AccountType.CASH, createdAt = System.currentTimeMillis()),
                )
                categoryDao.insertAll(
                    SEED_EXPENSE_CATEGORIES.map { (name, color) ->
                        CategoryEntity(name = name, kind = CategoryKind.EXPENSE, colorArgb = color)
                    } + SEED_INCOME_CATEGORIES.map { (name, color) ->
                        CategoryEntity(name = name, kind = CategoryKind.INCOME, colorArgb = color)
                    },
                )
            }
        }
    }

    /** Turns due recurring rules into transactions (core Recurrence.due). Returns how many were made. */
    suspend fun materialiseRecurring(todayEpochDay: Long): Int = db.withTransaction {
        val now = System.currentTimeMillis()
        val txDao = db.transactionDao()
        val recurringDao = db.recurringDao()
        var made = 0
        for (entity in recurringDao.getAll()) {
            val rule = entity.toRecord()
            val result = Recurrence.due(rule, todayEpochDay)
            for (day in result.dueEpochDays) {
                txDao.insert(
                    TransactionEntity(
                        type = rule.type,
                        amountMinor = rule.amountMinor,
                        accountId = rule.accountId,
                        toAccountId = rule.toAccountId,
                        categoryId = rule.categoryId,
                        dateEpochDay = day,
                        payee = rule.payee,
                        note = rule.note,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
                made++
            }
            if (result.finished) {
                recurringDao.deleteById(rule.id)
            } else {
                // Write back directly, not through saveRecurring: the anchor must stay as it was.
                // A rule with no anchor (0) gets the day of its current start date, so that it
                // does not drift once the start date moves.
                val anchor = if (entity.anchorDayOfMonth in 1..31) {
                    entity.anchorDayOfMonth
                } else {
                    LocalDate.ofEpochDay(entity.nextDateEpochDay).dayOfMonth
                }
                recurringDao.update(
                    entity.copy(nextDateEpochDay = result.nextDateEpochDay, anchorDayOfMonth = anchor),
                )
            }
        }
        made
    }

    suspend fun exportSnapshot(appVersion: String): Snapshot = db.withTransaction {
        Snapshot(
            exportedAt = System.currentTimeMillis(),
            appVersion = appVersion,
            accounts = db.accountDao().getAll().map { it.toRecord() },
            categories = db.categoryDao().getAll().map { it.toRecord() },
            transactions = db.transactionDao().getAll().map { it.toRecord() },
            budgets = db.budgetDao().getAll().map { it.toRecord() },
            recurring = db.recurringDao().getAll().map { it.toRecord() },
        )
    }

    /** In one database transaction: delete everything, insert the snapshot keeping its ids. */
    suspend fun restoreSnapshot(snapshot: Snapshot) {
        db.withTransaction {
            db.transactionDao().deleteAll()
            db.budgetDao().deleteAll()
            db.recurringDao().deleteAll()
            db.categoryDao().deleteAll()
            db.accountDao().deleteAll()

            db.accountDao().insertAll(snapshot.accounts.map { it.toEntity() })
            db.categoryDao().insertAll(snapshot.categories.map { it.toEntity() })
            db.transactionDao().insertAll(snapshot.transactions.map { it.toEntity() })
            db.budgetDao().insertAll(snapshot.budgets.map { it.toEntity() })
            db.recurringDao().insertAll(snapshot.recurring.map { it.toEntity() })
        }
    }

    /**
     * Appends rows, creating accounts and categories that do not exist by (case-insensitive) name.
     * Accounts created here are BANK; categories take the kind of the transaction. A blank
     * category becomes null. Rows with a blank account name, or a TRANSFER with a blank
     * to_account, or whose to_account is the same account as its account, are skipped. Returns the number of rows inserted.
     * @throws IllegalArgumentException when a row breaks the transaction invariants; the whole
     * import is rolled back.
     */
    suspend fun importCsv(rows: List<CsvTransaction>): Int = db.withTransaction {
        val now = System.currentTimeMillis()
        val accountIds = HashMap<String, Long>()
        db.accountDao().getAll().forEach { accountIds.putIfAbsent(it.name.trim().lowercase(), it.id) }
        val categoryIds = HashMap<Pair<CategoryKind, String>, Long>()
        db.categoryDao().getAll().forEach {
            categoryIds.putIfAbsent(it.kind to it.name.trim().lowercase(), it.id)
        }

        suspend fun accountId(name: String): Long {
            val trimmed = name.trim()
            require(trimmed.isNotEmpty()) { "Account name must not be blank" }
            return accountIds.getOrPut(trimmed.lowercase()) {
                db.accountDao().insert(
                    AccountEntity(name = trimmed, type = AccountType.BANK, createdAt = now),
                )
            }
        }

        suspend fun categoryId(name: String, kind: CategoryKind): Long? {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return null
            return categoryIds.getOrPut(kind to trimmed.lowercase()) {
                db.categoryDao().insert(
                    CategoryEntity(name = trimmed, kind = kind, colorArgb = FALLBACK_CATEGORY_COLOR),
                )
            }
        }

        val txDao = db.transactionDao()
        var inserted = 0
        for (row in rows) {
            if (row.account.isBlank()) continue
            if (row.type == TxType.TRANSFER && row.toAccount.isBlank()) continue
            // Names that resolve to the same account (e.g. differing only by case) make no transfer.
            if (row.type == TxType.TRANSFER &&
                row.account.trim().equals(row.toAccount.trim(), ignoreCase = true)
            ) continue
            val accountId = accountId(row.account)
            val toAccountId = if (row.type == TxType.TRANSFER) accountId(row.toAccount) else null
            val categoryKind = when (row.type) {
                TxType.EXPENSE -> CategoryKind.EXPENSE
                TxType.INCOME -> CategoryKind.INCOME
                TxType.TRANSFER -> null
            }
            val categoryId = categoryKind?.let { categoryId(row.category, it) }
            val record = TransactionRecord(
                id = 0,
                type = row.type,
                amountMinor = row.amountMinor,
                accountId = accountId,
                toAccountId = toAccountId,
                categoryId = categoryId,
                dateEpochDay = row.dateEpochDay,
                payee = row.payee,
                note = row.note,
            ).normalised()
            txDao.insert(record.copy(createdAt = now, updatedAt = now).toEntity())
            inserted++
        }
        inserted
    }

    private fun TransactionRecord.normalised(): TransactionRecord {
        requireValid(type, amountMinor, accountId, toAccountId)
        return if (type == TxType.TRANSFER) {
            copy(categoryId = null)
        } else {
            copy(toAccountId = null)
        }
    }

    private fun RecurringRecord.normalised(): RecurringRecord {
        requireValid(type, amountMinor, accountId, toAccountId)
        return if (type == TxType.TRANSFER) {
            copy(categoryId = null)
        } else {
            copy(toAccountId = null)
        }
    }

    private fun requireValid(type: TxType, amountMinor: Long, accountId: Long, toAccountId: Long?) {
        require(amountMinor > 0) { "amountMinor must be positive" }
        require(amountMinor <= MoneyFormat.MAX_AMOUNT_MINOR) { "Amount is too large" }
        if (type == TxType.TRANSFER) {
            require(toAccountId != null) { "A transfer needs a destination account" }
            require(toAccountId != accountId) { "A transfer needs two different accounts" }
        }
    }

    private companion object {
        const val FALLBACK_CATEGORY_COLOR = 0xFF757575.toInt()

        val SEED_EXPENSE_CATEGORIES = listOf(
            "Groceries" to 0xFF2E7D32.toInt(),
            "Dining" to 0xFFEF6C00.toInt(),
            "Transport" to 0xFF1565C0.toInt(),
            "Rent" to 0xFF6A1B9A.toInt(),
            "Utilities" to 0xFF00838F.toInt(),
            "Health" to 0xFFC62828.toInt(),
            "Shopping" to 0xFFAD1457.toInt(),
            "Entertainment" to 0xFFF9A825.toInt(),
            "Education" to 0xFF3949AB.toInt(),
            "Travel" to 0xFF00ACC1.toInt(),
            "Other" to 0xFF78909C.toInt(),
        )

        val SEED_INCOME_CATEGORIES = listOf(
            "Salary" to 0xFF558B2F.toInt(),
            "Interest" to 0xFF8D6E63.toInt(),
            "Gift" to 0xFFEC407A.toInt(),
            "Other income" to 0xFF546E7A.toInt(),
        )
    }
}
