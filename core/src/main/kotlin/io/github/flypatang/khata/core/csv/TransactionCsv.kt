package io.github.flypatang.khata.core.csv

import io.github.flypatang.khata.core.money.MoneyFormat
import io.github.flypatang.khata.core.model.Snapshot
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.model.TxType
import java.time.DateTimeException
import java.time.LocalDate

data class CsvTransaction(
    val dateEpochDay: Long, val type: TxType, val amountMinor: Long,
    val account: String, val toAccount: String, val category: String,
    val payee: String, val note: String,
)
data class CsvImportResult(val rows: List<CsvTransaction>, val errors: List<String>)

object TransactionCsv {
    val HEADER = listOf("date", "type", "amount", "account", "to_account", "category", "payee", "note")

    /** Characters that make a spreadsheet treat a cell as a formula (tab and CR are included
     *  because some programs strip them and then evaluate what follows). */
    private const val FORMULA_CHARS = "=+-@\t\r"

    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2200

    /** One row per transaction, newest first. date is ISO (2026-12-11), type is the enum name,
     *  amount is MoneyFormat.formatMinor without grouping. Names come from the snapshot's accounts
     *  and categories; a missing reference becomes "". Fields that start with = + - @ tab or CR
     *  are prefixed with a single quote (') so a spreadsheet does not run them as formulas (see
     *  [guard]); this applies to the account, to_account, category, payee and note columns only. */
    fun export(snapshot: Snapshot, fractionDigits: Int): String {
        val accountNames = snapshot.accounts.associate { it.id to it.name }
        val categoryNames = snapshot.categories.associate { it.id to it.name }
        val body = snapshot.transactions
            .sortedWith(compareByDescending<TransactionRecord> { it.dateEpochDay }
                .thenByDescending { it.id })
            .map { t ->
                listOf(
                    LocalDate.ofEpochDay(t.dateEpochDay).toString(),
                    t.type.name,
                    MoneyFormat.formatMinor(t.amountMinor, fractionDigits, grouping = false),
                    guard(accountNames[t.accountId].orEmpty()),
                    guard(t.toAccountId?.let { accountNames[it] }.orEmpty()),
                    guard(t.categoryId?.let { categoryNames[it] }.orEmpty()),
                    guard(t.payee),
                    guard(t.note),
                )
            }
        return Csv.write(listOf(HEADER) + body)
    }

    /** Reads what export wrote. The first row must be HEADER (case-insensitive). Blank lines are
     *  skipped silently. A bad row adds "Line N: reason" to errors and is skipped. Amount must be
     *  positive and at most MoneyFormat.MAX_AMOUNT_MINOR. The date year must be 1900 to 2200.
     *  Account is required. A TRANSFER needs a to_account that differs from account; for other
     *  types to_account is ignored and returned as "", and for TRANSFER the category is "".
     *  Strips the leading quote that export added. */
    fun parse(text: String, fractionDigits: Int): CsvImportResult {
        // Spreadsheet programs often write a byte order mark at the start of a CSV file.
        val records = Csv.parse(text.removePrefix("﻿"))
        val header = records.firstOrNull()
        val headerOk = header != null && header.size == HEADER.size &&
            header.indices.all { header[it].trim().lowercase() == HEADER[it] }
        if (!headerOk) {
            return CsvImportResult(
                emptyList(),
                listOf("Line 1: the first row must be ${HEADER.joinToString(",")}"),
            )
        }

        val rows = mutableListOf<CsvTransaction>()
        val errors = mutableListOf<String>()
        // Line N counts CSV records, so the header is line 1.
        for (index in 1 until records.size) {
            // A blank line is a record with one empty field.
            if (records[index].size == 1 && records[index][0].isEmpty()) continue
            try {
                rows.add(parseRow(records[index], fractionDigits))
            } catch (e: RowError) {
                errors.add("Line ${index + 1}: ${e.message}")
            }
        }
        return CsvImportResult(rows, errors)
    }

    private class RowError(message: String) : IllegalArgumentException(message)

    private fun parseRow(f: List<String>, fractionDigits: Int): CsvTransaction {
        if (f.size != HEADER.size) {
            throw RowError("expected ${HEADER.size} fields, found ${f.size}")
        }
        val parsedDate = try {
            LocalDate.parse(f[0].trim())
        } catch (e: DateTimeException) {
            throw RowError("invalid date '${f[0]}'")
        }
        if (parsedDate.year !in MIN_YEAR..MAX_YEAR) {
            throw RowError("date '${f[0]}' is outside $MIN_YEAR to $MAX_YEAR")
        }
        val type = TxType.values().firstOrNull { it.name == f[1].trim().uppercase() }
            ?: throw RowError("invalid type '${f[1]}'")
        val amount = MoneyFormat.parseMinor(f[2].trim(), fractionDigits)
            ?: throw RowError("invalid amount '${f[2]}'")
        if (amount <= 0) throw RowError("amount must be positive")
        if (amount > MoneyFormat.MAX_AMOUNT_MINOR) throw RowError("amount too large")
        val account = unguard(f[3])
        if (account.isBlank()) throw RowError("account is required")
        val isTransfer = type == TxType.TRANSFER
        val toAccount = if (isTransfer) unguard(f[4]) else ""
        if (isTransfer) {
            if (toAccount.isBlank()) throw RowError("a transfer needs a to_account")
            if (toAccount == account) throw RowError("to_account must differ from account")
        }
        return CsvTransaction(
            dateEpochDay = parsedDate.toEpochDay(),
            type = type,
            amountMinor = amount,
            account = account,
            toAccount = toAccount,
            category = if (isTransfer) "" else unguard(f[5]),
            payee = unguard(f[6]),
            note = unguard(f[7]),
        )
    }

    /** True when a value needs the guard quote: it starts with a formula character, or with a
     *  quote followed by a formula character or another quote. The last case is needed so that
     *  "'=1" and "''=1" do not both encode to "''=1" (which would make guard non-invertible). */
    private fun needsGuard(value: String): Boolean {
        if (value.isEmpty()) return false
        if (value[0] in FORMULA_CHARS) return true
        return value[0] == '\'' && value.length > 1 && (value[1] in FORMULA_CHARS || value[1] == '\'')
    }

    private fun guard(value: String): String = if (needsGuard(value)) "'$value" else value

    /** Reverses [guard]: removes one leading quote when the rest of the value needs a guard.
     *  For every string x, unguard(guard(x)) == x. */
    private fun unguard(value: String): String =
        if (value.length > 1 && value[0] == '\'' && needsGuard(value.substring(1))) value.substring(1) else value
}
