package io.github.flypatang.khata.core.csv

import kotlin.test.Test
import kotlin.test.assertEquals

class CsvTest {
    @Test
    fun parsesSimpleRows() {
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), Csv.parse("a,b\nc,d\n"))
    }

    @Test
    fun crlfLineEndsWork() {
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), Csv.parse("a,b\r\nc,d\r\n"))
    }

    @Test
    fun trailingNewlineDoesNotAddEmptyRow() {
        assertEquals(listOf(listOf("a")), Csv.parse("a\n"))
        assertEquals(listOf(listOf("a")), Csv.parse("a\r\n"))
        assertEquals(listOf(listOf("a")), Csv.parse("a"))
    }

    @Test
    fun emptyTextHasNoRows() {
        assertEquals(emptyList(), Csv.parse(""))
    }

    @Test
    fun quotedFieldKeepsCommasAndNewlines() {
        assertEquals(
            listOf(listOf("x,y", "line1\nline2", "z")),
            Csv.parse("\"x,y\",\"line1\nline2\",z\n"),
        )
    }

    @Test
    fun doubledQuoteIsEscapedQuote() {
        assertEquals(listOf(listOf("say \"hi\"", "b")), Csv.parse("\"say \"\"hi\"\"\",b\n"))
    }

    @Test
    fun crInsideQuotesIsKept() {
        assertEquals(listOf(listOf("a\rb")), Csv.parse("\"a\rb\"\n"))
    }

    @Test
    fun emptyFieldsAreKept() {
        assertEquals(listOf(listOf("", "", "")), Csv.parse(",,\n"))
        assertEquals(listOf(listOf("a", "")), Csv.parse("a,\n"))
    }

    @Test
    fun emptyQuotedFieldIsEmptyString() {
        assertEquals(listOf(listOf("", "x")), Csv.parse("\"\",x\n"))
    }

    @Test
    fun blankLineInTheMiddleIsARowWithOneEmptyField() {
        assertEquals(listOf(listOf("a"), listOf(""), listOf("b")), Csv.parse("a\n\nb\n"))
    }

    @Test
    fun quoteInsideUnquotedFieldIsLiteral() {
        assertEquals(listOf(listOf("a", "5\" nail", "b")), Csv.parse("a,5\" nail,b\n"))
        assertEquals(listOf(listOf("say \"hi\"")), Csv.parse("say \"hi\"\n"))
    }

    @Test
    fun quoteAfterAQuotedFieldStartIsLiteral() {
        assertEquals(listOf(listOf("x\"y")), Csv.parse("\"x\"\"y\"\n"))
        assertEquals(listOf(listOf("ab", "c")), Csv.parse("\"a\"b,c\n"))
    }

    @Test
    fun charactersAfterClosingQuoteAreAppended() {
        assertEquals(listOf(listOf("ab", "c")), Csv.parse("\"a\"b,c\n"))
        assertEquals(listOf(listOf("a b c", "d")), Csv.parse("\"a\" b c,d\n"))
    }

    @Test
    fun unterminatedQuoteRunsToEndOfInput() {
        assertEquals(listOf(listOf("abc,def\nxyz")), Csv.parse("\"abc,def\nxyz"))
        assertEquals(listOf(listOf("a", "b,c\nd\n")), Csv.parse("a,\"b,c\nd\n"))
        assertEquals(listOf(listOf("")), Csv.parse("\""))
    }

    @Test
    fun quoteAtStartOfFieldAfterCommaStillOpensQuote() {
        assertEquals(listOf(listOf("a", "b,c")), Csv.parse("a,\"b,c\"\n"))
    }

    @Test
    fun writeQuotesOnlyWhenNeeded() {
        assertEquals("plain,\"a,b\",\"q\"\"q\",\"l1\nl2\"\n",
            Csv.write(listOf(listOf("plain", "a,b", "q\"q", "l1\nl2"))))
    }

    @Test
    fun writeQuotesCarriageReturn() {
        assertEquals("\"a\rb\"\n", Csv.write(listOf(listOf("a\rb"))))
    }

    @Test
    fun writeEndsEveryLineWithLf() {
        assertEquals("a,b\nc,d\n", Csv.write(listOf(listOf("a", "b"), listOf("c", "d"))))
    }

    @Test
    fun writeOfNoRowsIsEmpty() {
        assertEquals("", Csv.write(emptyList()))
    }

    @Test
    fun writeThenParseRoundTrips() {
        val rows = listOf(
            listOf("date", "note"),
            listOf("1", "comma, here"),
            listOf("2", "quote \" and\nnewline"),
            listOf("3", ""),
            listOf("4", "cr\rhere"),
            listOf("5", "  spaces  "),
        )
        assertEquals(rows, Csv.parse(Csv.write(rows)))
    }
}
