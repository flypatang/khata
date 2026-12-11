package io.github.flypatang.khata.ui.settings

import io.github.flypatang.khata.core.model.Frequency
import io.github.flypatang.khata.ui.formatDate
import java.time.Instant
import java.time.ZoneId

/** "CASH" -> "Cash", "OTHER_THING" -> "Other_thing". */
internal fun Enum<*>.label(): String = name.lowercase().replaceFirstChar { it.uppercaseChar() }

/** Fixed palette of opaque ARGB colours offered for categories. */
internal val CategoryPalette: List<Int> = listOf(
    0xFF2E7D32.toInt(), 0xFFEF6C00.toInt(), 0xFF1565C0.toInt(), 0xFF6A1B9A.toInt(), 0xFF00838F.toInt(),
    0xFFC62828.toInt(), 0xFFAD1457.toInt(), 0xFFF9A825.toInt(), 0xFF3949AB.toInt(), 0xFF78909C.toInt(),
)

internal fun formatLastBackup(epochMillis: Long, message: String): String {
    if (epochMillis == 0L) return "Never backed up"
    val at = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
    val head = "Last backup ${formatDate(at.toLocalDate().toEpochDay())} at " +
        "%02d:%02d".format(at.hour, at.minute)
    return if (message.isBlank()) head else "$head: $message"
}

/** "Every day", "Every 2 weeks". */
internal fun scheduleText(frequency: Frequency, interval: Int): String {
    val unit = when (frequency) {
        Frequency.DAILY -> "day"
        Frequency.WEEKLY -> "week"
        Frequency.MONTHLY -> "month"
        Frequency.YEARLY -> "year"
    }
    return if (interval == 1) "Every $unit" else "Every $interval ${unit}s"
}
