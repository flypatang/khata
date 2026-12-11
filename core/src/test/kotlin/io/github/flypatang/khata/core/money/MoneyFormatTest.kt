package io.github.flypatang.khata.core.money

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MoneyFormatTest {
    @Test
    fun parsesGroupedDecimal() {
        assertEquals(123450L, MoneyFormat.parseMinor("1,234.50"))
    }

    @Test
    fun parsesPlainAndSignedValues() {
        assertEquals(500L, MoneyFormat.parseMinor("5"))
        assertEquals(500L, MoneyFormat.parseMinor("5.00"))
        assertEquals(-500L, MoneyFormat.parseMinor("-5"))
        assertEquals(500L, MoneyFormat.parseMinor("+5"))
        assertEquals(0L, MoneyFormat.parseMinor("0"))
        assertEquals(0L, MoneyFormat.parseMinor("-0"))
    }

    @Test
    fun spaceIsAGroupingSeparator() {
        assertEquals(100000000L, MoneyFormat.parseMinor("1 000 000"))
    }

    @Test
    fun acceptsFractionWithoutIntegerPartAndIntegerWithBarePoint() {
        assertEquals(50L, MoneyFormat.parseMinor(".5"))
        assertEquals(500L, MoneyFormat.parseMinor("5."))
    }

    @Test
    fun rejectsEmptyAndSignOnly() {
        assertNull(MoneyFormat.parseMinor(""))
        assertNull(MoneyFormat.parseMinor("-"))
        assertNull(MoneyFormat.parseMinor("+"))
        assertNull(MoneyFormat.parseMinor("."))
        assertNull(MoneyFormat.parseMinor(","))
    }

    @Test
    fun rejectsLettersSymbolsAndSpuriousPoints() {
        assertNull(MoneyFormat.parseMinor("abc"))
        assertNull(MoneyFormat.parseMinor("12a"))
        assertNull(MoneyFormat.parseMinor("₹12"))
        assertNull(MoneyFormat.parseMinor("1.2.3"))
        assertNull(MoneyFormat.parseMinor("--5"))
        assertNull(MoneyFormat.parseMinor("-+5"))
        assertNull(MoneyFormat.parseMinor("1e3"))
        assertNull(MoneyFormat.parseMinor("1,234.5,6"))
    }

    @Test
    fun groupingAfterDecimalPointIsRejected() {
        assertNull(MoneyFormat.parseMinor("1.234,50"))
    }

    @Test
    fun commaGroupingMustBeInThrees() {
        assertEquals(1234567L * 100, MoneyFormat.parseMinor("1,234,567"))
        assertEquals(123450L, MoneyFormat.parseMinor("1,234.50"))
        assertEquals(1234L * 100, MoneyFormat.parseMinor("1,234"))
        assertNull(MoneyFormat.parseMinor("1,5"))
        assertNull(MoneyFormat.parseMinor("12,34"))
        assertNull(MoneyFormat.parseMinor("1,2345"))
        assertNull(MoneyFormat.parseMinor("1,234,56"))
        assertNull(MoneyFormat.parseMinor("1,,0"))
        assertNull(MoneyFormat.parseMinor(",1"))
        assertNull(MoneyFormat.parseMinor("1,"))
        assertNull(MoneyFormat.parseMinor("1234,567"))
    }

    @Test
    fun spaceGroupingMustBeInThrees() {
        assertEquals(1234567L * 100, MoneyFormat.parseMinor("1 234 567"))
        assertNull(MoneyFormat.parseMinor("1 5"))
        assertNull(MoneyFormat.parseMinor("1  000"))
        assertNull(MoneyFormat.parseMinor("12 34"))
        assertNull(MoneyFormat.parseMinor("1 2345"))
    }

    @Test
    fun mixingGroupingSeparatorsIsRejected() {
        assertNull(MoneyFormat.parseMinor("1,234 567"))
        assertNull(MoneyFormat.parseMinor("1 234,567"))
    }

    @Test
    fun surroundingWhitespaceIsIgnoredIncludingNbsp() {
        assertEquals(500L, MoneyFormat.parseMinor("  5  "))
        assertEquals(500L, MoneyFormat.parseMinor(" 5 "))
        assertEquals(-123450L, MoneyFormat.parseMinor(" -1,234.50\t"))
        assertNull(MoneyFormat.parseMinor("   "))
        assertNull(MoneyFormat.parseMinor("1   2"))
    }

    @Test
    fun maxAmountIsTenToTheFifteenthMinorUnits() {
        assertEquals(1_000_000_000_000_000L, MoneyFormat.MAX_AMOUNT_MINOR)
        assertEquals(MoneyFormat.MAX_AMOUNT_MINOR, MoneyFormat.parseMinor("10,000,000,000,000.00"))
    }

    @Test
    fun rejectsMoreFractionDigitsThanAllowed() {
        assertNull(MoneyFormat.parseMinor("1.001", fractionDigits = 2))
        assertNull(MoneyFormat.parseMinor("1.5", fractionDigits = 0))
        assertEquals(1001L, MoneyFormat.parseMinor("1.001", fractionDigits = 3))
    }

    @Test
    fun fractionDigitsZeroAndThreeScale() {
        assertEquals(1234L, MoneyFormat.parseMinor("1,234", fractionDigits = 0))
        assertEquals(1234567L, MoneyFormat.parseMinor("1,234.567", fractionDigits = 3))
        assertEquals(1230L, MoneyFormat.parseMinor("1.23", fractionDigits = 3))
    }

    @Test
    fun overflowReturnsNull() {
        assertEquals(Long.MAX_VALUE, MoneyFormat.parseMinor("92233720368547758.07"))
        assertNull(MoneyFormat.parseMinor("92233720368547758.08"))
        assertNull(MoneyFormat.parseMinor("99999999999999999999999"))
        assertNull(MoneyFormat.parseMinor("-92233720368547758.09"))
    }

    @Test
    fun longMinValueParses() {
        assertEquals(Long.MIN_VALUE, MoneyFormat.parseMinor("-92233720368547758.08"))
    }

    @Test
    fun leadingZerosAreFine() {
        assertEquals(500L, MoneyFormat.parseMinor("000005.00"))
    }

    @Test
    fun formatsGroupedWithTwoDigits() {
        assertEquals("1,234.50", MoneyFormat.formatMinor(123450L))
    }

    @Test
    fun formatsZeroAndSmallValues() {
        assertEquals("0.00", MoneyFormat.formatMinor(0L))
        assertEquals("0.05", MoneyFormat.formatMinor(5L))
        assertEquals("0.50", MoneyFormat.formatMinor(50L))
    }

    @Test
    fun groupsInThreesAcrossMagnitudes() {
        assertEquals("999.99", MoneyFormat.formatMinor(99999L))
        assertEquals("1,000.00", MoneyFormat.formatMinor(100000L))
        assertEquals("1,000,000.00", MoneyFormat.formatMinor(100000000L))
    }

    @Test
    fun negativeValuesGetLeadingMinus() {
        assertEquals("-1,234.50", MoneyFormat.formatMinor(-123450L))
        assertEquals("-0.05", MoneyFormat.formatMinor(-5L))
    }

    @Test
    fun longMinValueDoesNotCrash() {
        assertEquals("-92,233,720,368,547,758.08", MoneyFormat.formatMinor(Long.MIN_VALUE))
        assertEquals("-9223372036854775808", MoneyFormat.formatMinor(Long.MIN_VALUE, 0, false))
    }

    @Test
    fun longMaxValueFormats() {
        assertEquals("92,233,720,368,547,758.07", MoneyFormat.formatMinor(Long.MAX_VALUE))
    }

    @Test
    fun zeroFractionDigitsHasNoDecimalPoint() {
        assertEquals("1,234", MoneyFormat.formatMinor(1234L, fractionDigits = 0))
        assertEquals("-1,234", MoneyFormat.formatMinor(-1234L, fractionDigits = 0))
        assertEquals("0", MoneyFormat.formatMinor(0L, fractionDigits = 0))
    }

    @Test
    fun threeFractionDigits() {
        assertEquals("1.001", MoneyFormat.formatMinor(1001L, fractionDigits = 3))
        assertEquals("0.001", MoneyFormat.formatMinor(1L, fractionDigits = 3))
    }

    @Test
    fun groupingCanBeTurnedOff() {
        assertEquals("1234567.50", MoneyFormat.formatMinor(123456750L, grouping = false))
        assertEquals("-1234.50", MoneyFormat.formatMinor(-123450L, grouping = false))
    }

    @Test
    fun parseOfFormatRoundTrips() {
        for (v in listOf(0L, 1L, -1L, 99L, 100L, 123456789L, -987654321L, Long.MAX_VALUE, Long.MIN_VALUE + 1)) {
            assertEquals(v, MoneyFormat.parseMinor(MoneyFormat.formatMinor(v)), "value $v")
        }
    }

    @Test
    fun formatOfParseRoundTripsAtThreeDigits() {
        assertEquals("12.345", MoneyFormat.formatMinor(MoneyFormat.parseMinor("12.345", 3)!!, 3))
    }
}
