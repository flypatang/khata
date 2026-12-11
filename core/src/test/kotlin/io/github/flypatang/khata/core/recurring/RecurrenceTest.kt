package io.github.flypatang.khata.core.recurring

import io.github.flypatang.khata.core.model.Frequency
import io.github.flypatang.khata.core.model.RecurringRecord
import io.github.flypatang.khata.core.model.TxType
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecurrenceTest {
    private fun d(y: Int, m: Int, day: Int): LocalDate = LocalDate.of(y, m, day)
    private fun e(y: Int, m: Int, day: Int): Long = d(y, m, day).toEpochDay()

    private fun rule(
        next: Long,
        frequency: Frequency = Frequency.MONTHLY,
        interval: Int = 1,
        end: Long? = null,
    ) = RecurringRecord(
        id = 1, type = TxType.EXPENSE, amountMinor = 100, accountId = 1, frequency = frequency,
        interval = interval, nextDateEpochDay = next, endDateEpochDay = end,
    )

    // ---- next ----

    @Test
    fun dailyWeeklyYearlyAdvanceByInterval() {
        assertEquals(d(2026, 3, 11), Recurrence.next(d(2026, 3, 10), Frequency.DAILY, 1))
        assertEquals(d(2026, 3, 13), Recurrence.next(d(2026, 3, 10), Frequency.DAILY, 3))
        assertEquals(d(2026, 3, 17), Recurrence.next(d(2026, 3, 10), Frequency.WEEKLY, 1))
        assertEquals(d(2026, 4, 7), Recurrence.next(d(2026, 3, 10), Frequency.WEEKLY, 4))
        assertEquals(d(2027, 3, 10), Recurrence.next(d(2026, 3, 10), Frequency.YEARLY, 1))
        assertEquals(d(2028, 3, 10), Recurrence.next(d(2026, 3, 10), Frequency.YEARLY, 2))
    }

    @Test
    fun monthlyAdvancesByMonths() {
        assertEquals(d(2026, 4, 15), Recurrence.next(d(2026, 3, 15), Frequency.MONTHLY, 1))
        assertEquals(d(2026, 6, 15), Recurrence.next(d(2026, 3, 15), Frequency.MONTHLY, 3))
    }

    @Test
    fun monthlyFromJan31ClampsToShortMonthEnd() {
        assertEquals(d(2027, 2, 28), Recurrence.next(d(2027, 1, 31), Frequency.MONTHLY, 1))
        assertEquals(d(2028, 2, 29), Recurrence.next(d(2028, 1, 31), Frequency.MONTHLY, 1))
    }

    @Test
    fun yearlyFromLeapDayClampsToFeb28() {
        assertEquals(d(2029, 2, 28), Recurrence.next(d(2028, 2, 29), Frequency.YEARLY, 1))
        assertEquals(d(2032, 2, 29), Recurrence.next(d(2028, 2, 29), Frequency.YEARLY, 4))
    }

    @Test
    fun intervalBelowOneIsTreatedAsOne() {
        assertEquals(d(2026, 3, 11), Recurrence.next(d(2026, 3, 10), Frequency.DAILY, 0))
        assertEquals(d(2026, 3, 11), Recurrence.next(d(2026, 3, 10), Frequency.DAILY, -4))
        assertEquals(d(2026, 4, 10), Recurrence.next(d(2026, 3, 10), Frequency.MONTHLY, 0))
    }

    // ---- due ----

    @Test
    fun nothingDueWhenStartIsInTheFuture() {
        val r = Recurrence.due(rule(next = e(2026, 6, 1)), todayEpochDay = e(2026, 5, 31))
        assertEquals(emptyList(), r.dueEpochDays)
        assertEquals(e(2026, 6, 1), r.nextDateEpochDay)
        assertFalse(r.finished)
    }

    @Test
    fun startDateEqualToTodayIsDue() {
        val r = Recurrence.due(rule(next = e(2026, 6, 1)), todayEpochDay = e(2026, 6, 1))
        assertEquals(listOf(e(2026, 6, 1)), r.dueEpochDays)
        assertEquals(e(2026, 7, 1), r.nextDateEpochDay)
    }

    @Test
    fun everyMissedDailyOccurrenceIsReturned() {
        val r = Recurrence.due(rule(next = e(2026, 6, 1), frequency = Frequency.DAILY), todayEpochDay = e(2026, 6, 4))
        assertEquals(listOf(e(2026, 6, 1), e(2026, 6, 2), e(2026, 6, 3), e(2026, 6, 4)), r.dueEpochDays)
        assertEquals(e(2026, 6, 5), r.nextDateEpochDay)
        assertFalse(r.finished)
    }

    @Test
    fun intervalSkipsOccurrences() {
        val r = Recurrence.due(
            rule(next = e(2026, 1, 1), frequency = Frequency.WEEKLY, interval = 2),
            todayEpochDay = e(2026, 1, 20),
        )
        assertEquals(listOf(e(2026, 1, 1), e(2026, 1, 15)), r.dueEpochDays)
        assertEquals(e(2026, 1, 29), r.nextDateEpochDay)
    }

    @Test
    fun limitCapsTheReturnedOccurrencesAndNextIsTheFirstNotReturned() {
        val r = Recurrence.due(rule(next = e(2026, 6, 1), frequency = Frequency.DAILY), todayEpochDay = e(2026, 6, 30), limit = 3)
        assertEquals(listOf(e(2026, 6, 1), e(2026, 6, 2), e(2026, 6, 3)), r.dueEpochDays)
        assertEquals(e(2026, 6, 4), r.nextDateEpochDay)
        assertFalse(r.finished)
    }

    @Test
    fun defaultLimitIs366() {
        val r = Recurrence.due(rule(next = e(2020, 1, 1), frequency = Frequency.DAILY), todayEpochDay = e(2030, 1, 1))
        assertEquals(366, r.dueEpochDays.size)
        assertEquals(e(2020, 1, 1) + 366, r.nextDateEpochDay)
    }

    @Test
    fun limitZeroReturnsNothingAndKeepsTheStart() {
        val r = Recurrence.due(rule(next = e(2026, 6, 1)), todayEpochDay = e(2026, 12, 1), limit = 0)
        assertEquals(emptyList(), r.dueEpochDays)
        assertEquals(e(2026, 6, 1), r.nextDateEpochDay)
    }

    @Test
    fun endDateStopsOccurrencesAndMarksFinished() {
        val r = Recurrence.due(
            rule(next = e(2026, 6, 1), frequency = Frequency.DAILY, end = e(2026, 6, 2)),
            todayEpochDay = e(2026, 6, 10),
        )
        assertEquals(listOf(e(2026, 6, 1), e(2026, 6, 2)), r.dueEpochDays)
        assertEquals(e(2026, 6, 3), r.nextDateEpochDay)
        assertTrue(r.finished)
    }

    @Test
    fun endDateItselfIsIncluded() {
        val r = Recurrence.due(
            rule(next = e(2026, 6, 1), frequency = Frequency.DAILY, end = e(2026, 6, 3)),
            todayEpochDay = e(2026, 6, 10),
        )
        assertEquals(3, r.dueEpochDays.size)
        assertTrue(r.finished)
    }

    @Test
    fun notFinishedWhileNextIsStillOnOrBeforeEnd() {
        val r = Recurrence.due(
            rule(next = e(2026, 6, 1), frequency = Frequency.DAILY, end = e(2026, 12, 31)),
            todayEpochDay = e(2026, 6, 2),
        )
        assertEquals(e(2026, 6, 3), r.nextDateEpochDay)
        assertFalse(r.finished)
    }

    @Test
    fun startAfterEndIsFinishedWithNothingDue() {
        val r = Recurrence.due(
            rule(next = e(2026, 6, 1), end = e(2026, 5, 1)),
            todayEpochDay = e(2026, 12, 1),
        )
        assertEquals(emptyList(), r.dueEpochDays)
        assertTrue(r.finished)
    }

    @Test
    fun monthlyFromJan31DoesNotDriftWithinOneRun() {
        val r = Recurrence.due(rule(next = e(2027, 1, 31)), todayEpochDay = e(2027, 7, 31))
        assertEquals(
            listOf(
                e(2027, 1, 31), e(2027, 2, 28), e(2027, 3, 31), e(2027, 4, 30),
                e(2027, 5, 31), e(2027, 6, 30), e(2027, 7, 31),
            ),
            r.dueEpochDays,
        )
        assertEquals(e(2027, 8, 31), r.nextDateEpochDay)
    }

    @Test
    fun monthlyFromJan31CountsFromTheStartNotTheClampedDate() {
        // Feb 28 is clamped; March must still be the 31st, not the 28th.
        val r = Recurrence.due(rule(next = e(2027, 1, 31)), todayEpochDay = e(2027, 3, 31))
        assertEquals(e(2027, 3, 31), r.dueEpochDays.last())
    }

    @Test
    fun yearlyFromLeapDayStaysOnLeapDayWhenItExists() {
        val r = Recurrence.due(rule(next = e(2028, 2, 29), frequency = Frequency.YEARLY), todayEpochDay = e(2032, 2, 29))
        assertEquals(listOf(e(2028, 2, 29), e(2029, 2, 28), e(2030, 2, 28), e(2031, 2, 28), e(2032, 2, 29)), r.dueEpochDays)
    }

    @Test
    fun monthlyIntervalOfTwoFromFebruaryUsesStartDayCount() {
        val r = Recurrence.due(rule(next = e(2026, 2, 28), interval = 2), todayEpochDay = e(2026, 8, 31))
        assertEquals(listOf(e(2026, 2, 28), e(2026, 4, 28), e(2026, 6, 28), e(2026, 8, 28)), r.dueEpochDays)
        assertEquals(e(2026, 10, 28), r.nextDateEpochDay)
    }
}
