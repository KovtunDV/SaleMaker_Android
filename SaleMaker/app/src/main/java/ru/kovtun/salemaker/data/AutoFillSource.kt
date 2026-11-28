package ru.kovtun.salemaker.data

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Источник данных для автозаполнения «Сбора данных»: файл Excel/CSV.
 *
 * Читаем первую строку как названия колонок (номер строки задаётся в настройке
 * автозаполнения), остальные строки — записи. Для Excel лист выбирается по имени.
 * Файл читается по SAF-URI, поэтому подходит и «выбранный файл», и сохранённая таблица.
 */
object AutoFillSource {

    data class Table(
        val headers: List<String>,
        val rows: List<Map<String, String>>,
        /** Откуда прочитано — для диагностики и подписи в настройках. */
        val label: String = "",
    ) {
        val isEmpty: Boolean get() = rows.isEmpty() && headers.isEmpty()
    }

    private val cache = HashMap<String, Table>()

    fun clearCache() = cache.clear()

    /** Имена листов Excel (для выбора в настройках). */
    fun sheetNames(context: Context, uri: String): List<String> {
        val file = localFile(context, uri) ?: return emptyList()
        return runCatching { XlsxReader.sheetNames(file) }.getOrDefault(emptyList())
    }

    /** Загружает таблицу по настройке автозаполнения (с кешем по файлу/листу/строке заголовков). */
    fun load(context: Context, fill: AutoFill): Table? {
        if (!fill.isTableSource()) return null
        val key = "${fill.uri}|${fill.sheet}|${fill.headerRow}"
        cache[key]?.let { return it }
        val table = runCatching { read(context, fill) }.getOrNull() ?: return null
        cache[key] = table
        return table
    }

    private fun read(context: Context, fill: AutoFill): Table? {
        val uri = fill.uri
        if (uri.isBlank()) return null
        val name = fill.fileName.ifBlank { Uri.parse(uri).lastPathSegment ?: "таблица" }
        val headerRow = fill.headerRow.coerceAtLeast(1)
        val label = fill.sheet.takeIf { it.isNotBlank() }?.let { "$name · $it" } ?: name

        if (name.lowercase().endsWith(".xlsx") || name.lowercase().endsWith(".xls")) {
            val file = localFile(context, uri) ?: return null
            val rows = ArrayList<Map<Int, String>>()
            XlsxReader.read(file, fill.sheet.ifBlank { null }) { _, cells -> rows.add(cells) }
            return fromIndexedRows(rows, headerRow, label)
        }
        // CSV/TXT
        val text = context.contentResolver.openInputStream(Uri.parse(uri))?.bufferedReader()?.use { it.readText() }
            ?: return null
        return fromCsv(text, headerRow, label)
    }

    /** CSV с «;» (как сохраняет приложение) или «,»; кавычки и переводы строк внутри кавычек поддерживаются. */
    fun fromCsv(text: String, headerRow: Int, label: String = ""): Table {
        val all = parseCsv(text.removePrefix("\ufeff"))
        val start = (headerRow - 1).coerceIn(0, maxOf(0, all.size - 1))
        if (all.isEmpty()) return Table(emptyList(), emptyList(), label)
        val headers = all[start].mapIndexed { i, h -> h.trim().ifBlank { "Столбец ${i + 1}" } }
        val rows = ArrayList<Map<String, String>>()
        for (r in (start + 1) until all.size) {
            val line = all[r]
            if (line.all { it.isBlank() }) continue
            val map = LinkedHashMap<String, String>()
            headers.forEachIndexed { i, h -> map[h] = line.getOrElse(i) { "" }.trim() }
            rows.add(map)
        }
        return Table(headers, rows, label)
    }

    fun fromIndexedRows(rows: List<Map<Int, String>>, headerRow: Int, label: String = ""): Table {
        val start = (headerRow - 1).coerceIn(0, maxOf(0, rows.size - 1))
        if (rows.isEmpty()) return Table(emptyList(), emptyList(), label)
        val headerCells = rows[start]
        val maxCol = maxOf(
            headerCells.keys.maxOrNull() ?: -1,
            rows.drop(start + 1).maxOfOrNull { it.keys.maxOrNull() ?: -1 } ?: -1
        )
        if (maxCol < 0) return Table(emptyList(), emptyList(), label)
        val headers = (0..maxCol).map { i ->
            headerCells[i]?.trim().orEmpty().ifBlank { "Столбец ${i + 1}" }
        }
        val out = ArrayList<Map<String, String>>()
        for (r in (start + 1) until rows.size) {
            val cells = rows[r]
            if (cells.values.all { it.isBlank() }) continue
            val map = LinkedHashMap<String, String>()
            headers.forEachIndexed { i, h -> map[h] = cells[i]?.trim().orEmpty() }
            out.add(map)
        }
        return Table(headers, out, label)
    }

    /** Разбор CSV с поддержкой кавычек. Разделитель определяется по первой строке. */
    fun parseCsv(text: String): List<List<String>> {
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        val sep = if (firstLine.count { it == ';' } >= firstLine.count { it == ',' }) ';' else ','
        val out = ArrayList<List<String>>()
        val row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                    cell.append('"'); i++
                }
                ch == '"' -> quoted = !quoted
                !quoted && ch == sep -> {
                    row.add(cell.toString()); cell.clear()
                }
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row.add(cell.toString()); cell.clear()
                    out.add(ArrayList(row)); row.clear()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            out.add(ArrayList(row))
        }
        return out
    }

    /** Локальная копия документа (XlsxReader работает с File). */
    fun localCopy(context: Context, uri: String): File? = localFile(context, uri)

    /** Локальная копия документа (XlsxReader работает с File). */
    private fun localFile(context: Context, uri: String): File? = runCatching {
        val parsed = Uri.parse(uri)
        val dest = File(context.cacheDir, "autofill_" + (parsed.lastPathSegment?.hashCode() ?: uri.hashCode()) + ".src")
        context.contentResolver.openInputStream(parsed)?.use { input ->
            dest.outputStream().use { out -> input.copyTo(out) }
        } ?: return null
        dest
    }.getOrNull()
}
