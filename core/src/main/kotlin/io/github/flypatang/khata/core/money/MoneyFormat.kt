package io.github.flypatang.khata.core.money

/**
 * Converts between user-facing money text and minor units (paise, cents) held in a Long.
 * No floating point is used anywhere.
 */
object MoneyFormat {
    /** "1,234.50" -> 123450 for fractionDigits = 2. Accepts an optional leading '-' or '+',
     *  ',' and ' ' as grouping separators, '.' as the decimal separator. Returns null for anything
     *  else: empty text, letters, more fraction digits than allowed, or a value that overflows. */
    fun parseMinor(text: String, fractionDigits: Int = 2): Long? {
        require(fractionDigits >= 0) { "fractionDigits must not be negative" }
        var body = text
        var negative = false
        if (body.startsWith('-')) {
            negative = true
            body = body.substring(1)
        } else if (body.startsWith('+')) {
            body = body.substring(1)
        }

        val intDigits = StringBuilder()
        val fracDigits = StringBuilder()
        var seenPoint = false
        for (c in body) {
            when {
                c in '0'..'9' -> if (seenPoint) fracDigits.append(c) else intDigits.append(c)
                c == ',' || c == ' ' -> if (seenPoint) return null // grouping only before the point
                c == '.' -> {
                    if (seenPoint) return null
                    seenPoint = true
                }
                else -> return null
            }
        }
        if (intDigits.isEmpty() && fracDigits.isEmpty()) return null
        if (fracDigits.length > fractionDigits) return null

        val digits = intDigits.toString() + fracDigits.toString().padEnd(fractionDigits, '0')
        // toLongOrNull returns null on overflow; the negative form lets Long.MIN_VALUE parse.
        return if (negative) "-$digits".toLongOrNull() else digits.toLongOrNull()
    }

    /** 123450 -> "1,234.50". Groups in threes when [grouping]. Negative values get a leading '-'.
     *  Long.MIN_VALUE must not crash. With fractionDigits = 0 there is no decimal point. */
    fun formatMinor(minor: Long, fractionDigits: Int = 2, grouping: Boolean = true): String {
        require(fractionDigits >= 0) { "fractionDigits must not be negative" }
        // Working on the string avoids negating Long.MIN_VALUE, which overflows.
        val raw = minor.toString().removePrefix("-")
        val padded = raw.padStart(fractionDigits + 1, '0')
        val intPart = padded.substring(0, padded.length - fractionDigits)
        val fracPart = padded.substring(padded.length - fractionDigits)
        val intText = if (grouping) {
            intPart.reversed().chunked(3).joinToString(",").reversed()
        } else {
            intPart
        }
        val sign = if (minor < 0) "-" else ""
        return if (fractionDigits == 0) sign + intText else "$sign$intText.$fracPart"
    }
}
