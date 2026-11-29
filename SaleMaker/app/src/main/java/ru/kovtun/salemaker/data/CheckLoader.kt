package ru.kovtun.salemaker.data

import android.content.Context
import android.net.Uri

/**
 * Загрузка данных для чекования списка: из загруженного списка АПК (`registry.csv`, уже таблица)
 * или из файла рабочей папки (XLSX/CSV).
 *
 * Для файла можно выбрать лист (XLSX), строку заголовков (по умолчанию 1) и диапазон колонок
 * (`A`..`F` или «все»). Нумерация строк в таблице чекования — порядковая из оригинального списка.
 */
object CheckLoader {

    /** Параметры загрузки: лист, строка заголовков (с 1), диапазон колонок (0-based, включительно). */
    data class Options(
        val sheet: String = "",
        val headerRow: Int = 1,
        val colFrom: Int = 0,
        /** -1 — до последней заполненной колонки. */
        val colTo: Int = -1,
    )

    fun sheetNames(context: Context, uri: String): List<String> {
        val file = AutoFillSource.localCopy(context, uri) ?: return emptyList()
        return runCatching { XlsxReader.sheetNames(file) }.getOrDefault(emptyList())
    }

    fun isExcel(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".xlsx") || n.endsWith(".xls")
    }

    /** Имя выбранного документа (SAF отдаёт «msf:…» вместо имени файла). */
    fun displayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "файл"
    }

    /** Таблица из сохранённого списка «Сбора данных». */
    fun fromList(context: Context, listId: String, options: Options = Options()): CheckRules.Table? {
        val list = DataLists.load(context, listId) ?: return null
        val raw = ArrayList<List<String>>()
        raw.add(list.columns)
        list.rows.forEach { raw.add(it) }
        return CheckRules.buildTable(raw, options.headerRow, options.colFrom, options.colTo)
    }

    /** Таблица из файла: XLSX (с выбором листа) или CSV. */
    fun fromFile(
        context: Context,
        uri: String,
        fileName: String,
        options: Options = Options(),
    ): CheckRules.Table? {
        val name = fileName.ifBlank { Uri.parse(uri).lastPathSegment ?: "" }
        val raw: List<List<String>> =
            (if (isExcel(name)) readXlsx(context, uri, options.sheet) else readCsv(context, uri))
                ?: return null
        return CheckRules.buildTable(raw, options.headerRow, options.colFrom, options.colTo)
    }

    private fun readXlsx(context: Context, uri: String, sheet: String): List<List<String>>? {
        val file = AutoFillSource.localCopy(context, uri) ?: return null
        val byRow = sortedMapOf<Int, Map<Int, String>>()
        runCatching { XlsxReader.read(file, sheet.ifBlank { null }) { row, cells -> byRow[row] = cells } }
            .onFailure { return null }
        if (byRow.isEmpty()) return null
        val last = byRow.keys.max()
        val out = ArrayList<List<String>>(last)
        for (r in 1..last) {
            val cells = byRow[r] ?: emptyMap()
            val width = if (cells.isEmpty()) 0 else (cells.keys.maxOrNull() ?: -1) + 1
            out.add(List(width) { cells[it] ?: "" })
        }
        return out
    }

    private fun readCsv(context: Context, uri: String): List<List<String>>? = runCatching {
        val text = context.contentResolver.openInputStream(Uri.parse(uri))
            ?.bufferedReader()?.use { it.readText() } ?: return null
        AutoFillSource.parseCsv(text.removePrefix("\uFEFF"))
    }.getOrNull()

    /** Буквы колонки («A», «AH») → индекс с 0; пусто — -1. */
    fun columnOf(text: String): Int {
        val value = text.trim().uppercase()
        if (value.isEmpty()) return -1
        val letters = value.takeWhile { it in 'A'..'Z' }
        if (letters.isEmpty()) return -1
        return XlsxReader.columnIndex(letters)
    }

    /** Индекс колонки → буквы (для подписи в диалоге). */
    fun columnName(index: Int): String = if (index < 0) "" else XlsxReader.columnName(index)

    /**
     * Таблица из сохранённой записи «Сбора данных» (таблица или загруженный список) —
     * для пакетной сверки со списком. Текущий черновик не затрагивается.
     */
    fun sourceTable(context: Context, entry: DataTables.Entry): CheckRules.Table? {
        if (entry.kind == DataTables.KIND_LIST) {
            val list = DataLists.load(context, entry.id) ?: return null
            return CheckRules.Table(list.columns, list.rows.map { row -> List(list.columns.size) { row.getOrElse(it) { "" } } })
        }
        val file = DataTables.modelFile(context, entry.id)
        if (!file.exists()) return null
        return runCatching {
            val o = org.json.JSONObject(file.readText(Charsets.UTF_8))
            val cols = o.optInt("cols", 1).coerceAtLeast(1)
            val titlesArr = o.optJSONArray("colTitles")
            val columns = (0 until cols).map { i ->
                titlesArr?.optString(i)?.trim()?.ifBlank { null } ?: "Столбец ${i + 1}"
            }
            val rowsArr = o.optJSONArray("rows") ?: org.json.JSONArray()
            val rows = ArrayList<List<String>>()
            for (i in 0 until rowsArr.length()) {
                val r = rowsArr.optJSONArray(i) ?: continue
                if (r.length() == 0) continue
                rows.add((0 until cols).map { c -> r.optString(c) })
            }
            if (rows.isEmpty()) null else CheckRules.Table(columns, rows)
        }.getOrNull()
    }
}
