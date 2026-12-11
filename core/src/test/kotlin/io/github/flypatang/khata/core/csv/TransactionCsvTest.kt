package io.github.flypatang.khata.core.csv

import io.github.flypatang.khata.core.model.AccountRecord
import io.github.flypatang.khata.core.model.AccountType
import io.github.flypatang.khata.core.model.CategoryKind
import io.github.flypatang.khata.core.model.CategoryRecord
import io.github.flypatang.khata.core.model.Snapshot
import io.github.flypatang.khata.core.model.TransactionRecord
import io.github.flypatang.khata.core.model.TxType
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TransactionCsvTest {
    private val day = LocalDate.of(2026, 12, 11).toEpochDay()

    private val accounts = listOf(
        AccountRecord(1, "Cash", AccountType.CASH),
        AccountRecord(2, "HDFC", AccountType.BANK),
    )
    private val categories = listOf(
        CategoryRecord(10, "Food", CategoryKind.EXPENSE),
        CategoryRecord(11, "Salary", CategoryKind.INCOME),
    )

    private fun snapshot(vararg transactions: TransactionRecord) = Snapshot(
        exportedAt = 0,
        accounts = accounts,
        categories = categories,
        transactions = transactions.toList(),
    )

    private fun tx(
        id: Long,
        type: TxType,
        amount: Long,
        account: Long = 1,
        to: Long? = null,
        category: Long? = null,
        day: Long = this.day,
        payee: String = "",
        note: String = "",
    ) = TransactionRecord(
        id = id, type = type, amountMinor = amount, accountId = account, toAccountId = to,
        categoryId = category, dateEpochDay = day, payee = payee, note = note,
    )

    private fun parseOk(text: String, fd: Int = 2): List<CsvTransaction> {
        val result = TransactionCsv.parse(text, fd)
        assertEquals(emptyList(), result.errors, "unexpected errors")
        return result.rows
    }

    @Test
    fun headerIsTheEightColumnsInOrder() {
        assertEquals(
            listOf("date", "type", "amount", "account", "to_account", "category", "payee", "note"),
            TransactionCsv.HEADER,
        )
    }

    @Test
    fun exportWritesHeaderAndIsoDateTypeAndPlainAmount() {
        val text = TransactionCsv.export(snapshot(tx(1, TxType.EXPENSE, 123450, category = 10, payee = "Cafe")), 2)
        val lines = text.lines()
        assertEquals("date,type,amount,account,to_account,category,payee,note", lines[0])
        assertEquals("2026-12-11,EXPENSE,1234.50,Cash,,Food,Cafe,", lines[1])
    }

    @Test
    fun exportIsNewestFirstWithIdAsTieBreak() {
        val text = TransactionCsv.export(
            snapshot(
                tx(1, TxType.EXPENSE, 100, day = day - 5, payee = "old"),
                tx(2, TxType.EXPENSE, 100, day = day, payee = "same-day-low-id"),
                tx(3, TxType.EXPENSE, 100, day = day, payee = "same-day-high-id"),
            ),
            2,
        )
        val payees = TransactionCsv.parse(text, 2).rows.map { it.payee }
        assertEquals(listOf("same-day-high-id", "same-day-low-id", "old"), payees)
    }

    @Test
    fun exportUsesNamesAndEmptyForMissingReferences() {
        val text = TransactionCsv.export(
            snapshot(
                tx(1, TxType.TRANSFER, 500, account = 1, to = 2),
                tx(2, TxType.EXPENSE, 100, account = 99, category = 77),
            ),
            2,
        )
        val lines = text.lines()
        // Newest first: the EXPENSE row (day, id 2) precedes the transfer (day, id 1).
        assertEquals("2026-12-11,EXPENSE,1.00,,,,,", lines[1])
        assertEquals("2026-12-11,TRANSFER,5.00,Cash,HDFC,,,", lines[2])
    }

    @Test
    fun exportPrefixesFormulaLikeFieldsWithQuoteInTextColumns() {
        val text = TransactionCsv.export(
            snapshot(
                tx(
                    1, TxType.EXPENSE, 100, category = 10,
                    payee = "=HYPERLINK(\"x\")", note = "+1",
                ),
            ),
            2,
        )
        assertTrue(text.contains(",\"'=HYPERLINK(\"\"x\"\")\",'+1\n"), text)
    }

    @Test
    fun exportPrefixesEachFormulaCharacterInAllTextColumns() {
        val accountsWithFormulas = listOf(
            AccountRecord(1, "-minus", AccountType.CASH),
            AccountRecord(2, "@at", AccountType.BANK),
        )
        val cats = listOf(CategoryRecord(10, "=eq", CategoryKind.EXPENSE))
        val snap = Snapshot(
            exportedAt = 0,
            accounts = accountsWithFormulas,
            categories = cats,
            transactions = listOf(
                TransactionRecord(
                    id = 1, type = TxType.TRANSFER, amountMinor = 5, accountId = 1, toAccountId = 2,
                    dateEpochDay = day, payee = "+p", note = "-n",
                ),
            ),
        )
        val row = TransactionCsv.export(snap, 2).lines()[1]
        assertEquals("2026-12-11,TRANSFER,0.05,'-minus,'@at,,'+p,'-n", row)
    }

    @Test
    fun exportDoesNotPrefixOtherColumnsOrNonFormulaText() {
        val text = TransactionCsv.export(
            snapshot(tx(1, TxType.INCOME, 100, category = 11, payee = "-5 is a date", note = "plain")),
            2,
        )
        val row = text.lines()[1]
        // Only the text columns are guarded. The amount column is never prefixed, and the payee
        // starts with "-" so it gets the quote.
        assertEquals("2026-12-11,INCOME,1.00,Cash,,Salary,'-5 is a date,plain", row)
    }

    @Test
    fun exportWithNoFractionDigitsWritesWholeAmounts() {
        val text = TransactionCsv.export(snapshot(tx(1, TxType.EXPENSE, 12345, category = 10)), 0)
        assertEquals("2026-12-11,EXPENSE,12345,Cash,,Food,,", text.lines()[1])
    }

    @Test
    fun exportQuotesFieldsWithCommas() {
        val text = TransactionCsv.export(snapshot(tx(1, TxType.EXPENSE, 100, note = "rice, dal")), 2)
        assertTrue(text.contains(",\"rice, dal\"\n"), text)
    }

    @Test
    fun roundTripReproducesTransactionsWithNames() {
        val transactions = listOf(
            tx(1, TxType.EXPENSE, 123450, category = 10, payee = "Big Bazaar", note = "groceries, weekly"),
            tx(2, TxType.INCOME, 5000000, account = 2, category = 11, payee = "Employer"),
            tx(3, TxType.TRANSFER, 2500, account = 1, to = 2, payee = "ATM \"top up\"", day = day - 3),
            tx(4, TxType.EXPENSE, 1, account = 2, payee = "multi\nline", note = "=danger"),
        )
        val rows = parseOk(TransactionCsv.export(snapshot(*transactions.toTypedArray()), 2))

        assertEquals(4, rows.size)
        // Export is newest first.
        val expected = listOf(
            CsvTransaction(day, TxType.EXPENSE, 1, "HDFC", "", "", "multi\nline", "=danger"),
            CsvTransaction(day, TxType.INCOME, 5000000, "HDFC", "", "Salary", "Employer", ""),
            CsvTransaction(day, TxType.EXPENSE, 123450, "Cash", "", "Food", "Big Bazaar", "groceries, weekly"),
            CsvTransaction(day - 3, TxType.TRANSFER, 2500, "Cash", "HDFC", "", "ATM \"top up\"", ""),
        )
        assertEquals(expected, rows)
    }

    @Test
    fun roundTripKeepsLeadingQuoteThatIsNotAnExportPrefix() {
        val rows = parseOk(TransactionCsv.export(snapshot(tx(1, TxType.EXPENSE, 100, note = "'quoted")), 2))
        assertEquals("'quoted", rows.single().note)
    }

    @Test
    fun parseReadsExportedFormulaPrefixBackToOriginal() {
        val rows = parseOk(
            "date,type,amount,account,to_account,category,payee,note\n" +
                "2026-12-11,EXPENSE,1.00,Cash,,,'=SUM(A1),'-x\n",
        )
        assertEquals("=SUM(A1)", rows.single().payee)
        assertEquals("-x", rows.single().note)
    }

    @Test
    fun parseHeaderIsCaseInsensitive() {
        val result = TransactionCsv.parse(
            "DATE,Type,AMOUNT,account,To_Account,category,payee,NOTE\n" +
                "2026-12-11,expense,1.00,Cash,,,,\n",
            2,
        )
        assertEquals(emptyList(), result.errors)
        assertEquals(TxType.EXPENSE, result.rows.single().type)
    }

    @Test
    fun parseAcceptsByteOrderMark() {
        val rows = parseOk("﻿" + TransactionCsv.export(snapshot(tx(1, TxType.EXPENSE, 100)), 2))
        assertEquals(1, rows.size)
    }

    @Test
    fun parseRejectsMissingOrWrongHeader() {
        val empty = TransactionCsv.parse("", 2)
        assertEquals(emptyList(), empty.rows)
        assertEquals(1, empty.errors.size)
        assertTrue(empty.errors.single().startsWith("Line 1:"))

        val wrongOrder = TransactionCsv.parse("type,date,amount,account,to_account,category,payee,note\n", 2)
        assertEquals(emptyList(), wrongOrder.rows)
        assertTrue(wrongOrder.errors.single().startsWith("Line 1:"))

        val noHeader = TransactionCsv.parse("2026-12-11,EXPENSE,1.00,Cash,,,,\n", 2)
        assertEquals(emptyList(), noHeader.rows)
        assertEquals(1, noHeader.errors.size)
    }

    @Test
    fun headerOnlyGivesNoRowsAndNoErrors() {
        val result = TransactionCsv.parse("date,type,amount,account,to_account,category,payee,note\n", 2)
        assertEquals(emptyList(), result.rows)
        assertEquals(emptyList(), result.errors)
    }

    @Test
    fun badRowsAreSkippedWithLineNumbers() {
        val text = "date,type,amount,account,to_account,category,payee,note\n" +
            "2026-12-11,EXPENSE,1.00,Cash,,,ok,\n" +
            "not-a-date,EXPENSE,1.00,Cash,,,,\n" +
            "2026-12-11,SPEND,1.00,Cash,,,,\n" +
            "2026-12-11,EXPENSE,abc,Cash,,,,\n" +
            "2026-12-11,EXPENSE,1.00,Cash,,,\n" +
            "2026-12-11,EXPENSE,1.00,,,,,\n" +
            "2026-12-11,EXPENSE,1.00,Cash,,,ok2,\n"
        val result = TransactionCsv.parse(text, 2)
        assertEquals(listOf("ok", "ok2"), result.rows.map { it.payee })
        assertEquals(5, result.errors.size)
        assertTrue(result.errors[0].startsWith("Line 3: "), result.errors[0])
        assertTrue(result.errors[1].startsWith("Line 4: "), result.errors[1])
        assertTrue(result.errors[2].startsWith("Line 5: "), result.errors[2])
        assertTrue(result.errors[3].startsWith("Line 6: "), result.errors[3])
        assertTrue(result.errors[4].startsWith("Line 7: "), result.errors[4])
    }

    @Test
    fun amountMustBePositive() {
        val text = "date,type,amount,account,to_account,category,payee,note\n" +
            "2026-12-11,EXPENSE,0,Cash,,,,\n" +
            "2026-12-11,EXPENSE,-5,Cash,,,,\n"
        val result = TransactionCsv.parse(text, 2)
        assertEquals(emptyList(), result.rows)
        assertEquals(2, result.errors.size)
        assertTrue(result.errors.all { it.contains("positive") }, result.errors.toString())
    }

    @Test
    fun amountIsParsedWithFractionDigits() {
        val text = "date,type,amount,account,to_account,category,payee,note\n" +
            "2026-12-11,EXPENSE,1.5,Cash,,,,\n"
        assertEquals(1500L, parseOk(text, 3).single().amountMinor)
        assertEquals(150L, parseOk(text, 2).single().amountMinor)
        val tooPrecise = TransactionCsv.parse(text, 0)
        assertEquals(1, tooPrecise.errors.size)
    }

    @Test
    fun transferNeedsToAccount() {
        val result = TransactionCsv.parse(
            "date,type,amount,account,to_account,category,payee,note\n" +
                "2026-12-11,TRANSFER,1.00,Cash,,,,\n",
            2,
        )
        assertEquals(emptyList(), result.rows)
        assertTrue(result.errors.single().startsWith("Line 2: "))
    }

    @Test
    fun transferToSameAccountIsRejected() {
        val result = TransactionCsv.parse(
            "date,type,amount,account,to_account,category,payee,note\n" +
                "2026-12-11,TRANSFER,1.00,Cash,Cash,,,\n",
            2,
        )
        assertEquals(emptyList(), result.rows)
        assertEquals(1, result.errors.size)
    }

    @Test
    fun transferWithDistinctAccountsIsAccepted() {
        val rows = parseOk(
            "date,type,amount,account,to_account,category,payee,note\n" +
                "2026-12-11,TRANSFER,1.00,Cash,HDFC,,,\n",
        )
        assertEquals("HDFC", rows.single().toAccount)
    }

    @Test
    fun accountIsRequiredForEveryType() {
        val result = TransactionCsv.parse(
            "date,type,amount,account,to_account,category,payee,note\n" +
                "2026-12-11,INCOME,1.00, ,,,,\n",
            2,
        )
        assertEquals(emptyList(), result.rows)
        assertEquals(1, result.errors.size)
    }

    private val header = "date,type,amount,account,to_account,category,payee,note\n"

    @Test
    fun guardRoundTripsForHostileNotesThroughExportAndParse() {
        val hostile = listOf(
            "=1+1", "'=1", "''=1", "'-x", "\t=1", "\r=1", "'", "''", "-5", "@x", "plain", "",
            "+", "'''", "'x", "=", "\"quoted\"", "a=b", "'@x",
        )
        for (value in hostile) {
            val text = TransactionCsv.export(
                snapshot(tx(1, TxType.EXPENSE, 100, category = 10, note = value)),
                2,
            )
            val result = TransactionCsv.parse(text, 2)
            assertEquals(emptyList(), result.errors, "errors for '$value'")
            assertEquals(value, result.rows.single().note, "round trip of '$value'")
        }
    }

    @Test
    fun guardPrefixesFormulaStartsAndQuoteRunsThatWouldBeAmbiguous() {
        val text = TransactionCsv.export(
            snapshot(
                tx(1, TxType.EXPENSE, 100, category = 10, note = "'=1"),
                tx(2, TxType.EXPENSE, 100, category = 10, note = "''=1"),
                tx(3, TxType.EXPENSE, 100, category = 10, note = "'x"),
            ),
            2,
        )
        // Export is newest first, so the ids 3, 2, 1 come out in that order.
        val notes = text.lines().drop(1).filter { it.isNotEmpty() }.map { it.substringAfterLast(',') }
        assertEquals(listOf("'x", "'''=1", "''=1"), notes)
    }

    @Test
    fun blankLinesAreSkippedWithoutErrors() {
        val result = TransactionCsv.parse(
            header + "\n2026-12-11,EXPENSE,1.00,Cash,,,ok,\n\n\n2026-12-11,EXPENSE,2.00,Cash,,,ok2,\n\n",
            2,
        )
        assertEquals(emptyList(), result.errors)
        assertEquals(listOf("ok", "ok2"), result.rows.map { it.payee })
    }

    @Test
    fun blankLineStillCountsTowardLineNumbers() {
        val result = TransactionCsv.parse(header + "\n2026-12-11,SPEND,1.00,Cash,,,,\n", 2)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single().startsWith("Line 3: "), result.errors.single())
    }

    @Test
    fun amountAboveMaximumIsRejected() {
        val text = header +
            "2026-12-11,EXPENSE,10000000000000.00,Cash,,,max,\n" +
            "2026-12-11,EXPENSE,10000000000000.01,Cash,,,too-big,\n"
        val result = TransactionCsv.parse(text, 2)
        assertEquals(listOf("max"), result.rows.map { it.payee })
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single().contains("amount too large"), result.errors.single())
    }

    @Test
    fun yearOutsideOneThousandNineHundredToTwoThousandTwoHundredIsRejected() {
        val text = header +
            "1900-01-01,EXPENSE,1.00,Cash,,,lo,\n" +
            "1899-12-31,EXPENSE,1.00,Cash,,,too-early,\n" +
            "2200-12-31,EXPENSE,1.00,Cash,,,hi,\n" +
            "2201-01-01,EXPENSE,1.00,Cash,,,too-late,\n"
        val result = TransactionCsv.parse(text, 2)
        assertEquals(listOf("lo", "hi"), result.rows.map { it.payee })
        assertEquals(2, result.errors.size)
        assertTrue(result.errors[0].startsWith("Line 3: "), result.errors[0])
        assertTrue(result.errors[1].startsWith("Line 5: "), result.errors[1])
    }

    @Test
    fun toAccountIsClearedForNonTransferRows() {
        val row = parseOk(header + "2026-12-11,EXPENSE,1.00,Cash,HDFC,Food,,\n").single()
        assertEquals("", row.toAccount)
        assertEquals("Food", row.category)
    }

    @Test
    fun categoryIsClearedForTransferRows() {
        val row = parseOk(header + "2026-12-11,TRANSFER,1.00,Cash,HDFC,Food,,\n").single()
        assertEquals("HDFC", row.toAccount)
        assertEquals("", row.category)
    }

    @Test
    fun quotedFieldWithStrayQuoteParsesAsLiteral() {
        val row = parseOk(header + "2026-12-11,EXPENSE,1.00,Cash,,,5\" nail,\n").single()
        assertEquals("5\" nail", row.payee)
    }

    @Test
    fun wrongFieldCountIsAnError() {
        val result = TransactionCsv.parse(
            "date,type,amount,account,to_account,category,payee,note\n" +
                "2026-12-11,EXPENSE,1.00,Cash,,,,,extra\n" +
                "2026-12-11,EXPENSE,1.00\n",
            2,
        )
        assertEquals(emptyList(), result.rows)
        assertEquals(2, result.errors.size)
        assertTrue(result.errors[0].startsWith("Line 2: "))
        assertTrue(result.errors[1].startsWith("Line 3: "))
    }

    @Test
    fun blankOptionalColumnsAreAccepted() {
        val row = parseOk(
            "date,type,amount,account,to_account,category,payee,note\n" +
                "2026-12-11,EXPENSE,1.00,Cash,,,,\n",
        ).single()
        assertEquals(CsvTransaction(day, TxType.EXPENSE, 100, "Cash", "", "", "", ""), row)
    }
}
