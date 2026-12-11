package io.github.flypatang.khata.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.flypatang.khata.core.model.AccountType
import io.github.flypatang.khata.core.model.CategoryKind
import io.github.flypatang.khata.core.model.Frequency
import io.github.flypatang.khata.core.model.TxType

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AccountType,
    val openingBalanceMinor: Long = 0,
    val archived: Boolean = false,
    val createdAt: Long = 0,
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: CategoryKind,
    val colorArgb: Int = 0,
    val archived: Boolean = false,
)

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["dateEpochDay"]),
        Index(value = ["accountId"]),
        Index(value = ["categoryId"]),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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

@Entity(
    tableName = "budgets",
    indices = [Index(value = ["categoryId"], unique = true)],
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val categoryId: Long,
    val amountMinor: Long,
)

@Entity(tableName = "recurring")
data class RecurringEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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
    val anchorDayOfMonth: Int = 0,
)
