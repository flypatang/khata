package io.github.flypatang.khata.core.money

/**
 * Converts between user-facing money text and minor units (paise, cents) held in a Long.
 * No floating point is used anywhere.
 */
object MoneyFormat {
    /** The largest amount accepted from users or CSV files: 10^15 minor units (10^13 rupees at
     *  two fraction digits). Far below Long.MAX_VALUE, so sums of a few amounts cannot overflow. */
    const val MAX_AMOUNT_MINOR = 1_000_000_000_000_000L

    /** "1,234.50" -> 123450 for fractionDigits = 2. Accepts an optional leading '-' or '+',
     *  ',' or ' ' as grouping separators, '.' as the decimal separator. Surrounding whitespace
     *  (including U+00A0) is ignored. Grouping is strict: the first group has 1 to 3 digits, each
     *  later group exactly 3, and only one kind of separator is used. Returns null for anything
     *  else: empty text, letters, bad grouping ("1,5", "12,34", "1,,0"), more fraction digits than
     *  allowed, or a value that overflows. */
    fun parseMinor(text: String, fractionDigits: Int = 2): Long? {
        require(fractionDigits >= 0) { "fractionDigits must not be negative" }
        var body = text.trim { it.isWhitespace() || it == ' ' }
        var negative = false
        if (body.startsWith('-')) {
            negative = true
            body = body.substring(1)
        } else if (body.startsWith('+')) {
            body = body.substring(1)
        }

        val point = body.indexOf('.')
        val intText = if (point < 0) body else body.substring(0, point)
        val fracText = if (point < 0) "" else body.substring(point + 1)
        if (!fracText.all { it in '0'..'9' }) return null // also rejects a second point

        val intDigits: String = if (intText.contains(',') || intText.contains(' ')) {
            if (intText.contains(',') && intText.contains(' ')) return null
            val separator = if (intText.contains(',')) ',' else ' '
            val groups = intText.split(separator)
            if (groups.any { g -> g.isEmpty() || !g.all { it in '0'..'9' } }) return null
            if (groups[0].length > 3) return null
            if (groups.drop(1).any { it.length != 3 }) return null
            groups.joinToString("")
        } else {
            if (!intText.all { it in '0'..'9' }) return null
            intText
        }
        if (intDigits.isEmpty() && fracText.isEmpty()) return null
        if (fracText.length > fractionDigits) return null

        val digits = intDigits + fracText.padEnd(fractionDigits, '0')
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
