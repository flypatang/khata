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

    private const val FORMULA_CHARS = "=+-@"

    /** One row per transaction, newest first. date is ISO (2026-12-11), type is the enum name,
     *  amount is MoneyFormat.formatMinor without grouping. Names come from the snapshot's accounts
     *  and categories; a missing reference becomes "". Fields that start with = + - @ are
     *  prefixed with a single quote (') so a spreadsheet does not run them as formulas; this
     *  applies to the account, to_account, category, payee and note columns only. */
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

    /** Reads what export wrote. The first row must be HEADER (case-insensitive). A bad row adds
     *  "Line N: reason" to errors and is skipped. Amount must be positive. A TRANSFER needs a
     *  to_account that differs from account. Strips the leading quote that export added. */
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
        val date = try {
            LocalDate.parse(f[0].trim()).toEpochDay()
        } catch (e: DateTimeException) {
            throw RowError("invalid date '${f[0]}'")
        }
        val type = TxType.values().firstOrNull { it.name == f[1].trim().uppercase() }
            ?: throw RowError("invalid type '${f[1]}'")
        val amount = MoneyFormat.parseMinor(f[2].trim(), fractionDigits)
            ?: throw RowError("invalid amount '${f[2]}'")
        if (amount <= 0) throw RowError("amount must be positive")
        val account = unguard(f[3])
        if (account.isBlank()) throw RowError("account is required")
        val toAccount = unguard(f[4])
        if (type == TxType.TRANSFER) {
            if (toAccount.isBlank()) throw RowError("a transfer needs a to_account")
            if (toAccount == account) throw RowError("to_account must differ from account")
        }
        return CsvTransaction(
            dateEpochDay = date,
            type = type,
            amountMinor = amount,
            account = account,
            toAccount = toAccount,
            category = unguard(f[5]),
            payee = unguard(f[6]),
            note = unguard(f[7]),
        )
    }

    private fun guard(value: String): String =
        if (value.isNotEmpty() && value[0] in FORMULA_CHARS) "'$value" else value

    /** Reverses [guard] only when the quote is the one it added: a quote followed by a formula
     *  character. Other leading quotes are kept as typed. */
    private fun unguard(value: String): String =
        if (value.length >= 2 && value[0] == '\'' && value[1] in FORMULA_CHARS) value.substring(1) else value
}
