package ru.kovtun.salemaker.data

/**
 * Чтение CSV пакета АПК по правилам `docs/APK_PACKAGE_PARSING.md`, раздел 7:
 * кодировка UTF-8 с необязательным BOM, разделитель `;` (или `,`), CRLF,
 * первая запись — заголовки, поля с разделителем/кавычками/переводом строки
 * заключаются в `"..."`, внутренние кавычки удваиваются.
 */
object Csv {

    data class Table(val headers: List<String>, val rows: List<List<String>>)

    /** Разделитель по первой записи: `;` или `,` (вне кавычек). */
    fun delimiterOf(text: String): Char {
        val first = firstRecord(text)
        var semicolons = 0
        var commas = 0
        var quoted = false
        var i = 0
        while (i < first.length) {
            val ch = first[i]
            when {
                ch == '"' -> quoted = !quoted
                !quoted && ch == ';' -> semicolons++
                !quoted && ch == ',' -> commas++
            }
            i++
        }
        return if (commas > semicolons) ',' else ';'
    }

    fun parse(text: String, delimiter: Char? = null): Table {
        val parser = Parser(text, delimiter ?: delimiterOf(text))
        val headers = parser.next() ?: emptyList()
        val rows = ArrayList<List<String>>()
        while (true) {
            val row = parser.next() ?: break
            if (row.all { it.isBlank() }) continue        // пустые строки в конце игнорируются
            rows.add(row)
        }
        return Table(headers.map { it.trim() }, rows)
    }

    /** Заголовки и построчный обход без материализации всех строк сразу. */
    inline fun forEachRow(
        text: String,
        delimiter: Char? = null,
        onHeader: (List<String>) -> Unit,
        onRow: (Int, List<String>) -> Unit,
    ) {
        val parser = Parser(text, delimiter ?: delimiterOf(text))
        val headers = parser.next() ?: run { onHeader(emptyList()); return }
        onHeader(headers.map { it.trim() })
        var index = 0
        while (true) {
            val row = parser.next() ?: break
            if (row.all { it.isBlank() }) continue
            index++
            onRow(index, row)
        }
    }

    private fun firstRecord(text: String): String {
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '"') {
                if (quoted && i + 1 < text.length && text[i + 1] == '"') {
                    sb.append('"'); i += 2; continue
                }
                quoted = !quoted
            } else if (!quoted && (ch == '\r' || ch == '\n')) {
                break
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    /** Пошаговый разбор записей с поддержкой кавычек и переводов строки внутри значения. */
    class Parser(text: String, private val delimiter: Char) {
        private val chars = if (text.isNotEmpty() && text[0] == '\uFEFF') text.substring(1) else text
        private var pos = 0

        fun next(): List<String>? {
            if (pos >= chars.length) return null
            val cells = ArrayList<String>()
            val sb = StringBuilder()
            var quoted = false
            while (pos < chars.length) {
                val ch = chars[pos]
                when {
                    quoted -> when {
                        ch == '"' && pos + 1 < chars.length && chars[pos + 1] == '"' -> {
                            sb.append('"'); pos += 2
                        }
                        ch == '"' -> { quoted = false; pos++ }
                        else -> { sb.append(ch); pos++ }
                    }
                    ch == '"' && sb.isEmpty() -> { quoted = true; pos++ }
                    ch == delimiter -> { cells.add(sb.toString()); sb.setLength(0); pos++ }
                    ch == '\r' -> {
                        pos++
                        if (pos < chars.length && chars[pos] == '\n') pos++
                        cells.add(sb.toString())
                        return cells
                    }
                    ch == '\n' -> {
                        pos++
                        cells.add(sb.toString())
                        return cells
                    }
                    else -> { sb.append(ch); pos++ }
                }
            }
            if (cells.isEmpty() && sb.isEmpty()) return null
            cells.add(sb.toString())
            return cells
        }
    }

    /** Строка CSV: поля с разделителем, кавычками и переводами строки экранируются. */
    fun line(cells: List<String>, delimiter: Char = ';'): String = cells.joinToString(delimiter.toString()) { cell ->
        val value = cell.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        if (value.contains(delimiter) || value.contains('"')) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}

/**
 * Индекс колонок CSV: сопоставление по нормализованному имени.
 * Если в манифесте передан список колонок по порядку (`registry.columns`), имена берутся
 * из него — так дубликаты заголовков («Номер пакета» дважды) различаются по позиции.
 */
class ColumnIndex(
    val headers: List<String>,
    declared: List<String>? = null,
) {
    val effective: List<String> =
        if (!declared.isNullOrEmpty() && declared.size == headers.size) declared else headers

    private val keys = effective.map { key(it) }

    /** Позиция колонки по имени (первое совпадение) или -1. */
    fun indexOf(name: String): Int {
        val k = key(name)
        if (k.isEmpty()) return -1
        val exact = keys.indexOf(k)
        if (exact >= 0) return exact
        // «Акт УИ» против «акт УИ», «ОС (на балансе/Внесистемный учет)» и т.п.
        return keys.indexOfFirst { it.isNotEmpty() && (it.startsWith(k) || k.startsWith(it)) }
    }

    fun positionsOf(name: String): List<Int> {
        val k = key(name)
        return keys.indices.filter { keys[it] == k }
    }

    fun value(row: List<String>, name: String): String {
        val i = indexOf(name)
        return if (i >= 0 && i < row.size) row[i] else ""
    }

    fun name(position: Int): String = effective.getOrElse(position) { "" }

    companion object {
        /** Ключ сравнения: регистр, «ё», пробелы и знаки препинания не важны. */
        fun key(name: String): String = buildString {
            name.lowercase().forEach { ch ->
                when {
                    ch == 'ё' -> append('е')
                    ch in 'a'..'z' || ch in 'а'..'я' || ch in '0'..'9' -> append(ch)
                }
            }
        }
    }
}
