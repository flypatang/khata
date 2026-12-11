package io.github.flypatang.khata.core.recurring

import io.github.flypatang.khata.core.model.Frequency
import io.github.flypatang.khata.core.model.RecurringRecord
import java.time.LocalDate

data class DueResult(val dueEpochDays: List<Long>, val nextDateEpochDay: Long, val finished: Boolean)

object Recurrence {
    /** MONTHLY and YEARLY clamp to the end of a short month (Jan 31 + 1 month = Feb 28/29).
     *  interval < 1 is treated as 1. */
    fun next(date: LocalDate, frequency: Frequency, interval: Int): LocalDate =
        occurrence(date, frequency, interval, 1L)

    /** Every occurrence from rule.nextDateEpochDay up to and including [todayEpochDay] (and not
     *  after rule.endDateEpochDay), at most [limit] of them. nextDateEpochDay is the first
     *  occurrence not returned. finished is true when that is past endDateEpochDay.
     *  Monthly steps are computed from the rule's start date times n, so a rule on the 31st does
     *  not drift to the 28th for ever after February. */
    fun due(rule: RecurringRecord, todayEpochDay: Long, limit: Int = 366): DueResult {
        val anchor = LocalDate.ofEpochDay(rule.nextDateEpochDay)
        val end = rule.endDateEpochDay
        val dues = ArrayList<Long>()
        var n = 0L
        while (true) {
            val occurrence = occurrence(anchor, rule.frequency, rule.interval, n)
            val epochDay = occurrence.toEpochDay()
            if (epochDay > todayEpochDay) break
            if (end != null && epochDay > end) break
            if (dues.size >= limit) break
            dues.add(epochDay)
            n++
        }
        // n is now the index of the first occurrence not returned.
        val nextDay = occurrence(anchor, rule.frequency, rule.interval, n).toEpochDay()
        return DueResult(
            dueEpochDays = dues,
            nextDateEpochDay = nextDay,
            finished = end != null && nextDay > end,
        )
    }

    /** The n-th occurrence counted from [anchor] (n = 0 is the anchor itself). Computing each
     *  one from the anchor, rather than stepping from the previous clamped date, keeps a rule on
     *  the 31st on the 31st wherever the month is long enough. */
    private fun occurrence(anchor: LocalDate, frequency: Frequency, interval: Int, n: Long): LocalDate {
        val step = interval.coerceAtLeast(1).toLong() * n
        return when (frequency) {
            Frequency.DAILY -> anchor.plusDays(step)
            Frequency.WEEKLY -> anchor.plusWeeks(step)
            Frequency.MONTHLY -> anchor.plusMonths(step)
            Frequency.YEARLY -> anchor.plusYears(step)
        }
    }
}
