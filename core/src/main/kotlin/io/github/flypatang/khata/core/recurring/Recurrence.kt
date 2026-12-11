package io.github.flypatang.khata.core.recurring

import io.github.flypatang.khata.core.model.Frequency
import io.github.flypatang.khata.core.model.RecurringRecord
import java.time.DateTimeException
import java.time.LocalDate

data class DueResult(val dueEpochDays: List<Long>, val nextDateEpochDay: Long, val finished: Boolean)

object Recurrence {
    /** Intervals above this are clamped in [due]; a larger value is never useful and risks date overflow. */
    private const val MAX_INTERVAL = 1000

    /** MONTHLY and YEARLY clamp to the end of a short month (Jan 31 + 1 month = Feb 28/29).
     *  interval < 1 is treated as 1. */
    fun next(date: LocalDate, frequency: Frequency, interval: Int): LocalDate =
        occurrence(date, frequency, interval, 1L, date.dayOfMonth)

    /** Every occurrence from rule.nextDateEpochDay up to and including [todayEpochDay] (and not
     *  after rule.endDateEpochDay), at most [limit] of them. nextDateEpochDay is the first
     *  occurrence not returned. finished is true when that is past endDateEpochDay.
     *  Monthly and yearly steps are computed from the rule's start date times n, and the day of
     *  month is rule.anchorDayOfMonth (or the start date's day when that is 0), clamped to the
     *  month length. A rule on the 31st therefore returns to the 31st after a short month.
     *  Interval is clamped to 1..1000. If date arithmetic leaves the supported range, the series
     *  is treated as exhausted: the occurrences found so far are returned with finished = true,
     *  and nextDateEpochDay is the last computed date (or rule.nextDateEpochDay if none). */
    fun due(rule: RecurringRecord, todayEpochDay: Long, limit: Int = 366): DueResult {
        val interval = rule.interval.coerceIn(1, MAX_INTERVAL)
        val end = rule.endDateEpochDay
        val dues = ArrayList<Long>()
        var lastComputed: Long? = null
        try {
            val anchor = LocalDate.ofEpochDay(rule.nextDateEpochDay)
            val anchorDay = if (rule.anchorDayOfMonth in 1..31) rule.anchorDayOfMonth else anchor.dayOfMonth
            var n = 0L
            while (true) {
                val epochDay = occurrence(anchor, rule.frequency, interval, n, anchorDay).toEpochDay()
                lastComputed = epochDay
                if (epochDay > todayEpochDay) break
                if (end != null && epochDay > end) break
                if (dues.size >= limit) break
                dues.add(epochDay)
                n++
            }
            // n is now the index of the first occurrence not returned.
            val nextDay = occurrence(anchor, rule.frequency, interval, n, anchorDay).toEpochDay()
            return DueResult(
                dueEpochDays = dues,
                nextDateEpochDay = nextDay,
                finished = end != null && nextDay > end,
            )
        } catch (e: DateTimeException) {
            return exhausted(rule, dues, lastComputed)
        } catch (e: ArithmeticException) {
            return exhausted(rule, dues, lastComputed)
        }
    }

    private fun exhausted(rule: RecurringRecord, dues: List<Long>, lastComputed: Long?) = DueResult(
        dueEpochDays = dues.toList(),
        nextDateEpochDay = lastComputed ?: rule.nextDateEpochDay,
        finished = true,
    )

    /** The n-th occurrence counted from [anchor] (n = 0 is the anchor itself). Each one is
     *  computed from the anchor, not from the previous clamped date, so a rule on the 31st stays
     *  on the 31st wherever the month is long enough. For MONTHLY and YEARLY the day is then set
     *  to [anchorDay], clamped to the length of the resulting month. */
    private fun occurrence(anchor: LocalDate, frequency: Frequency, interval: Int, n: Long, anchorDay: Int): LocalDate {
        val step = interval.coerceAtLeast(1).toLong() * n
        return when (frequency) {
            Frequency.DAILY -> anchor.plusDays(step)
            Frequency.WEEKLY -> anchor.plusWeeks(step)
            Frequency.MONTHLY -> anchor.plusMonths(step).withDayOfMonthClamped(anchorDay)
            Frequency.YEARLY -> anchor.plusYears(step).withDayOfMonthClamped(anchorDay)
        }
    }

    private fun LocalDate.withDayOfMonthClamped(day: Int): LocalDate =
        withDayOfMonth(minOf(day, lengthOfMonth()))
}
