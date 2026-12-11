package io.github.flypatang.khata.core.csv

/** RFC 4180 reading and writing. Knows nothing about Khata. */
object Csv {
    /** RFC 4180: quoted fields, "" as an escaped quote, commas and newlines inside quotes,
     *  CRLF or LF line ends. A trailing newline does not make an empty last row. */
    fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        // True once anything of the current record has been seen, so a final record without a
        // line end is kept and a trailing line end does not create an extra row.
        var recordActive = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> {
                        inQuotes = true
                        recordActive = true
                    }
                    ',' -> {
                        row.add(field.toString())
                        field.clear()
                        recordActive = true
                    }
                    '\r' -> {
                        // CRLF ends the record at the LF; a lone CR also ends it.
                        if (!(i + 1 < text.length && text[i + 1] == '\n')) {
                            row.add(field.toString())
                            field.clear()
                            rows.add(row)
                            row = mutableListOf()
                            recordActive = false
                        }
                    }
                    '\n' -> {
                        row.add(field.toString())
                        field.clear()
                        rows.add(row)
                        row = mutableListOf()
                        recordActive = false
                    }
                    else -> {
                        field.append(c)
                        recordActive = true
                    }
                }
            }
            i++
        }
        if (recordActive) {
            row.add(field.toString())
            rows.add(row)
        }
        return rows
    }

    /** Quotes a field only when it holds a comma, a quote, CR or LF. Lines end with "\n". */
    fun write(rows: List<List<String>>): String {
        val out = StringBuilder()
        for (row in rows) {
            row.forEachIndexed { index, field ->
                if (index > 0) out.append(',')
                if (field.any { it == ',' || it == '"' || it == '\r' || it == '\n' }) {
                    out.append('"').append(field.replace("\"", "\"\"")).append('"')
                } else {
                    out.append(field)
                }
            }
            out.append('\n')
        }
        return out.toString()
    }
}
