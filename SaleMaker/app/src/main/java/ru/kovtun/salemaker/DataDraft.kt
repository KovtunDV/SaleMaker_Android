package ru.kovtun.salemaker

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import ru.kovtun.salemaker.data.RefFields
import java.io.File
import java.util.UUID

/**
 * Дополнительный столбец таблицы «Сбор данных», значение в который подставляется
 * из справочника комплекта.
 *
 * Правило автоподстановки (с 1.28.0): значение берётся из входного столбца [srcCol]
 * и ищется в справочнике по столбцам [searchFields] в заданном порядке, [exact] —
 * жёсткий (полное совпадение) или мягкий (сначала точное, затем вхождение) поиск.
 * В сам столбец подставляется поле [field]. Если поиск дал несколько карточек,
 * при ручном поиске показывается выбор.
 *
 * @param title    название столбца в таблице
 * @param srcCol   индекс входного столбца, по значению которого ищем в справочнике
 * @param searchFields столбцы справочника для поиска в порядке приоритета (до 3)
 * @param exact    true — только полное совпадение
 * @param field    какое поле справочника брать (serial/pp/type/name/inv/cost/date/place/os/act)
 * @param dupCheck проверять дублирование значений в этом столбце
 */
data class AutoColumn(
    val id: String = UUID.randomUUID().toString(),
    var title: String = "Столбец",
    var srcCol: Int = 0,
    var searchFields: List<String> = listOf("serial", "pp"),
    var exact: Boolean = false,
    var field: String = "name",
    var dupCheck: Boolean = false,
) {

    /** Правило поиска строкой — для списка столбцов и подсказок. */
    fun searchSummary(): String {
        val mode = if (exact) "жёсткий" else "мягкий"
        val fields = searchFields.joinToString(", ") { RefFields.label(it) }
        return "$fields · $mode"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("src", srcCol)
        put("search", JSONArray(searchFields))
        put("exact", exact)
        put("field", field)
        put("dup", dupCheck)
    }

    companion object {
        fun fromJson(o: JSONObject): AutoColumn = AutoColumn(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            title = o.optString("title", "Столбец"),
            srcCol = o.optInt("src", 0),
            searchFields = readSearchFields(o),
            exact = o.optBoolean("exact", false),
            field = o.optString("field", "name"),
            dupCheck = o.optBoolean("dup", false),
        )

        /** Совместимость: раньше был один ключ поиска — keyField или флаг bySerial. */
        private fun readSearchFields(o: JSONObject): List<String> {
            val arr = o.optJSONArray("search")
            if (arr != null && arr.length() > 0) {
                val list = (0 until arr.length()).mapNotNull { i ->
                    arr.optString(i).takeIf { it.isNotBlank() }
                }
                if (list.isNotEmpty()) return list.take(3)
            }
            val legacy = o.optString("keyField").ifBlank {
                if (o.optBoolean("bySerial", true)) "serial" else "pp"
            }
            return listOf(legacy)
        }
    }
}

/**
 * Состояние таблицы «Сбор данных».
 *
 * Строки хранятся «новые сверху»: rows[0] — самая свежая заполненная строка.
 * Над ними всегда находится одна пустая строка ввода (draft); на экране она показывает
 * номер следующей записи (rows.size + 1), а нумерация строк идёт снизу вверх.
 */
object DataDraft {

    const val MAX_COLS = 3
    private const val PREFS = "data_draft"
    private const val KEY_JSON = "json"

    /** Идентификатор сохранённой таблицы (null — ещё не сохранялась). */
    var tableId: String? = null
    var name: String = ""
    var cols: Int = 1
    var sequential: Boolean = true

    /** Сколько сканирований до переключения в просмотр таблицы; 0 — без верификации. */
    var block: Int = 0

    /** Счётчик принятых сканирований в текущем блоке. */
    var scansDone: Int = 0

    var updatedAt: Long = 0

    /** Флажок «проверка дублей» для каждого входного столбца. */
    val inputDup = ArrayList<Boolean>()

    /** Пользовательские названия входных столбцов. */
    val colTitles = ArrayList<String>()

    val autoCols = ArrayList<AutoColumn>()

    /** Заполненные строки, новые сверху. */
    val rows = ArrayList<ArrayList<String>>()

    /** Верхняя строка ввода (всегда пустая после автопереноса). */
    val draft = ArrayList<String>()

    // ------------------------------------------------------------------ размеры

    fun ensure() {
        if (cols !in 1..MAX_COLS) cols = cols.coerceIn(1, MAX_COLS)
        while (inputDup.size < cols) inputDup.add(false)
        while (inputDup.size > cols) inputDup.removeAt(inputDup.size - 1)
        while (colTitles.size < cols) colTitles.add("Столбец ${colTitles.size + 1}")
        while (colTitles.size > cols) colTitles.removeAt(colTitles.size - 1)
        while (draft.size < cols) draft.add("")
        while (draft.size > cols) draft.removeAt(draft.size - 1)
        for (r in rows) {
            while (r.size < cols) r.add("")
            while (r.size > cols) r.removeAt(r.size - 1)
        }
        for (a in autoCols) if (a.srcCol !in 0 until cols) a.srcCol = 0
    }

    /** Название входного столбца (по умолчанию «Столбец N»). */
    fun colTitle(c: Int): String {
        ensure()
        return colTitles.getOrElse(c) { "" }.ifBlank { "Столбец ${c + 1}" }
    }

    /** Всего строк к показу: строка ввода + заполненные. */
    fun rowCount(): Int {
        ensure()
        return rows.size + 1
    }

    fun isEmptyData(): Boolean {
        ensure()
        return rows.isEmpty() && draft.all { it.isBlank() }
    }

    // ------------------------------------------------------------------ ячейки

    /** row = 0 — строка ввода, row = 1..N — заполненные строки. */
    fun cell(row: Int, col: Int): String {
        ensure()
        return if (row == 0) draft.getOrElse(col) { "" } else rows.getOrNull(row - 1)?.getOrElse(col) { "" } ?: ""
    }

    fun rowValues(row: Int): List<String> {
        ensure()
        return if (row == 0) ArrayList(draft) else rows.getOrNull(row - 1) ?: ArrayList()
    }

    fun setCell(row: Int, col: Int, value: String) {
        ensure()
        if (col !in 0 until cols) return
        if (row == 0) {
            draft[col] = value
        } else {
            rows.getOrNull(row - 1)?.let { if (col < it.size) it[col] = value }
        }
        updatedAt = System.currentTimeMillis()
    }

    // ------------------------------------------------------------------ строки

    /**
     * Переносит строку ввода в таблицу и создаёт новую пустую строку ввода.
     * @param force true — переносить даже частично заполненную строку
     * @return true, если строка была перенесена
     */
    fun commitDraft(force: Boolean = false): Boolean {
        ensure()
        if (draft.all { it.isBlank() }) return false
        if (!force && draft.any { it.isBlank() }) return false
        rows.add(0, ArrayList(draft))
        for (i in draft.indices) draft[i] = ""
        updatedAt = System.currentTimeMillis()
        return true
    }

    fun deleteRow(row: Int) {
        ensure()
        if (row in 1..rows.size) {
            rows.removeAt(row - 1)
            updatedAt = System.currentTimeMillis()
        }
    }

    /**
     * Вставляет пустую строку.
     * @param row позиция в списке (1 — над самой свежей записью, rows.size + 1 — под самой старой)
     */
    fun insertRow(row: Int) {
        ensure()
        val at = (row - 1).coerceIn(0, rows.size)
        rows.add(at, ArrayList(List(cols) { "" }))
        updatedAt = System.currentTimeMillis()
    }

    /** Возврат заполненной строки в строку ввода для правки. */
    fun editRow(row: Int) {
        ensure()
        if (row !in 1..rows.size) return
        val r = rows.removeAt(row - 1)
        for (i in draft.indices) draft[i] = r.getOrElse(i) { "" }
        updatedAt = System.currentTimeMillis()
    }

    fun clearAll() {
        ensure()
        rows.clear()
        for (i in draft.indices) draft[i] = ""
        scansDone = 0
        updatedAt = System.currentTimeMillis()
    }

    fun newTable() {
        tableId = null
        name = ""
        sequential = true
        block = 0
        scansDone = 0
        inputDup.clear()
        colTitles.clear()
        autoCols.clear()
        rows.clear()
        draft.clear()
        cols = 1
        ensure()
        updatedAt = System.currentTimeMillis()
    }

    /**
     * Меняет количество входных столбцов, последовательно перенося введённые
     * значения в новую сетку (старые данные не теряются).
     */
    fun changeCols(newCols: Int) {
        ensure()
        val target = newCols.coerceIn(1, MAX_COLS)
        if (target == cols) return

        // значения в хронологическом порядке: старые строки → новые → строка ввода
        val flat = ArrayList<String>()
        for (i in rows.indices.reversed()) flat.addAll(rows[i])
        if (draft.any { it.isNotBlank() }) flat.addAll(draft)
        // хвостовые пустые ячейки не участвуют в переносе
        while (flat.isNotEmpty() && flat.last().isBlank()) flat.removeAt(flat.size - 1)

        rows.clear()
        cols = target
        draft.clear()
        ensure()

        val chunks = ArrayList<ArrayList<String>>()
        var idx = 0
        while (idx < flat.size) {
            val part = ArrayList<String>()
            for (c in 0 until cols) part.add(if (idx < flat.size) flat[idx++] else "")
            chunks.add(part)
        }
        // неполная последняя строка возвращается в строку ввода
        if (chunks.isNotEmpty() && chunks.last().any { it.isBlank() }) {
            val last = chunks.removeAt(chunks.size - 1)
            for (c in 0 until cols) draft[c] = last.getOrElse(c) { "" }
        }
        for (ch in chunks.asReversed()) rows.add(ArrayList(ch))
        ensure()
        updatedAt = System.currentTimeMillis()
    }

    /** Следующая ячейка строки ввода для последовательного сканирования. */
    fun nextDraftCell(afterCol: Int): Int {
        ensure()
        for (c in (afterCol + 1) until cols) if (draft[c].isBlank()) return c
        for (c in 0 until cols) if (draft[c].isBlank()) return c
        return 0
    }

    /** Первая незаполненная ячейка строки ввода. */
    fun firstDraftCell(): Int = nextDraftCell(-1)

    // ------------------------------------------------------------------ дубли

    private fun norm(v: String) = v.trim().uppercase()

    /** Нормализованные значения входного столбца, встречающиеся более одного раза. */
    fun duplicates(col: Int): Set<String> = duplicatesOf(rows.map { it.getOrElse(col) { "" } })

    fun duplicatesOf(values: List<String>): Set<String> {
        val seen = HashMap<String, Int>()
        values.forEach { v ->
            val n = norm(v)
            if (n.isNotEmpty()) seen[n] = (seen[n] ?: 0) + 1
        }
        return seen.filterValues { it > 1 }.keys
    }

    fun isDuplicate(col: Int, value: String): Boolean =
        norm(value).isNotEmpty() && duplicates(col).contains(norm(value))

    // ------------------------------------------------------------------ хранение

    fun toJson(): JSONObject {
        ensure()
        val autos = JSONArray()
        autoCols.forEach { a -> autos.put(a.toJson()) }
        val rowsArr = JSONArray()
        rows.forEach { r -> rowsArr.put(JSONArray(r)) }
        return JSONObject().apply {
            put("v", 4)
            put("id", tableId ?: "")
            put("name", name)
            put("cols", cols)
            put("seq", sequential)
            put("block", block)
            put("updated", if (updatedAt > 0) updatedAt else System.currentTimeMillis())
            put("inputDup", JSONArray(inputDup))
            put("colTitles", JSONArray(colTitles))
            put("autos", autos)
            put("rows", rowsArr)
            put("draft", JSONArray(draft))
        }
    }

    fun fromJson(o: JSONObject) {
        tableId = o.optString("id").ifBlank { null }
        name = o.optString("name")
        cols = o.optInt("cols", 2).coerceIn(1, MAX_COLS)
        sequential = o.optBoolean("seq", true)
        block = o.optInt("block", 0).coerceAtLeast(0)
        updatedAt = o.optLong("updated", 0)

        inputDup.clear(); colTitles.clear(); autoCols.clear(); rows.clear(); draft.clear()

        val dup = o.optJSONArray("inputDup") ?: JSONArray()
        for (i in 0 until dup.length()) inputDup.add(dup.optBoolean(i))

        val titles = o.optJSONArray("colTitles") ?: JSONArray()
        for (i in 0 until titles.length()) colTitles.add(titles.optString(i))

        val autos = o.optJSONArray("autos") ?: JSONArray()
        for (i in 0 until autos.length()) {
            val a = autos.optJSONObject(i) ?: continue
            autoCols.add(AutoColumn.fromJson(a))
        }

        val rs = o.optJSONArray("rows") ?: JSONArray()
        for (i in 0 until rs.length()) {
            val r = rs.optJSONArray(i) ?: continue
            val row = ArrayList<String>()
            for (c in 0 until r.length()) row.add(r.optString(c))
            rows.add(row)
        }

        val dr = o.optJSONArray("draft") ?: JSONArray()
        for (c in 0 until dr.length()) draft.add(dr.optString(c))

        // совместимость со старой версией: плоский список cells
        if (rows.isEmpty() && draft.all { it.isBlank() } && o.has("cells")) {
            val c = o.optInt("cols", 2).coerceIn(1, MAX_COLS)
            val cells = o.optJSONArray("cells")
            val flat = ArrayList<String>()
            if (cells != null) for (i in 0 until cells.length()) flat.add(cells.optString(i))
            while (flat.isNotEmpty() && flat.last().isBlank()) flat.removeAt(flat.size - 1)
            cols = c
            draft.clear()
            ensure()
            var idx = 0
            val chunks = ArrayList<ArrayList<String>>()
            while (idx < flat.size) {
                val part = ArrayList<String>()
                for (k in 0 until c) part.add(if (idx < flat.size) flat[idx++] else "")
                chunks.add(part)
            }
            if (chunks.isNotEmpty() && chunks.last().any { it.isBlank() }) {
                val last = chunks.removeAt(chunks.size - 1)
                for (k in 0 until c) draft[k] = last.getOrElse(k) { "" }
            }
            chunks.forEach { rows.add(it) }
        }

        ensure()
    }

    fun load(context: Context) {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_JSON, null)
        if (raw == null) {
            ensure()
            return
        }
        runCatching { fromJson(JSONObject(raw)) }.onFailure { ensure() }
    }

    fun save(context: Context) {
        ensure()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_JSON, toJson().toString()).apply()
    }

    // ------------------------------------------------------------------ CSV / Excel

    /** Заголовки столбцов: имена входных столбцов + названия столбцов автоподстановки. */
    fun headerRow(): List<String> {
        ensure()
        return (0 until cols).map { colTitle(it) } + autoCols.map { it.title.ifBlank { RefFields.label(it.field) } }
    }

    /** Все строки таблицы (в хронологическом порядке) с заголовком — для CSV и Excel. */
    fun tableRows(autoValues: (List<String>, AutoColumn) -> String): List<List<String>> {
        ensure()
        val out = ArrayList<List<String>>()
        out.add(headerRow())
        for (i in rows.indices.reversed()) {
            val base = rows[i]
            out.add(base.toList() + autoCols.map { a -> autoValues(base, a) })
        }
        if (draft.any { it.isNotBlank() }) {
            out.add(draft.toList() + autoCols.map { a -> autoValues(draft, a) })
        }
        return out
    }

    fun csvText(autoValues: (List<String>, AutoColumn) -> String): String {
        val sb = StringBuilder("\ufeff")
        tableRows(autoValues).forEach { line ->
            sb.append(line.joinToString(";") { q(it) }).append("\r\n")
        }
        return sb.toString()
    }

    private fun q(v: String) = "\"" + v.replace("\"", "\"\"") + "\""

    /** Экспорт в CSV и передача файла (как раньше — через «Поделиться»). */
    fun shareCsv(context: Context, autoValues: (List<String>, AutoColumn) -> String) {
        val file = File(context.cacheDir, "Сбор_данных.csv")
        file.writeText(csvText(autoValues), Charsets.UTF_8)
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Передать таблицу"))
    }
}
