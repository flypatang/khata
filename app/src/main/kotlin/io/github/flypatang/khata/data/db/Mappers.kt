package io.github.flypatang.khata.data.db

import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.BudgetRecord
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.model.RecurringRecord
import io.github.flypatang.khata.core.model.TransactionRecord

fun AccountEntity.toRecord(): AccountRecord =
    AccountRecord(id, name, type, openingBalanceMinor, archived, createdAt)

fun AccountRecord.toEntity(): AccountEntity =
    AccountEntity(id, name, type, openingBalanceMinor, archived, createdAt)

fun CategoryEntity.toRecord(): CategoryRecord =
    CategoryRecord(id, name, kind, colorArgb, archived)

fun CategoryRecord.toEntity(): CategoryEntity =
    CategoryEntity(id, name, kind, colorArgb, archived)

fun TransactionEntity.toRecord(): TransactionRecord =
    TransactionRecord(id, type, amountMinor, accountId, toAccountId, categoryId, dateEpochDay, payee, note, createdAt, updatedAt)

fun TransactionRecord.toEntity(): TransactionEntity =
    TransactionEntity(id, type, amountMinor, accountId, toAccountId, categoryId, dateEpochDay, payee, note, createdAt, updatedAt)

fun BudgetEntity.toRecord(): BudgetRecord = BudgetRecord(id, categoryId, amountMinor)

fun BudgetRecord.toEntity(): BudgetEntity = BudgetEntity(id, categoryId, amountMinor)

fun RecurringEntity.toRecord(): RecurringRecord =
    RecurringRecord(id, type, amountMinor, accountId, toAccountId, categoryId, payee, note, frequency, interval, nextDateEpochDay, endDateEpochDay, anchorDayOfMonth)

fun RecurringRecord.toEntity(): RecurringEntity =
    RecurringEntity(id, type, amountMinor, accountId, toAccountId, categoryId, payee, note, frequency, interval, nextDateEpochDay, endDateEpochDay, anchorDayOfMonth)
