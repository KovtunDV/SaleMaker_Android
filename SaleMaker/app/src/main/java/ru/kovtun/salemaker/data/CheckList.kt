package ru.kovtun.salemaker.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Строка чекования: номер из оригинального списка, значения колонок и внесённое значение сверки. */
data class CheckRow(
    val number: Int,
    val cells: List<String>,
    val mark: String = "",
) {
    val marked: Boolean get() = mark.isNotBlank()

    fun cell(index: Int): String = cells.getOrElse(index) { "" }
}

/** Порядок строк в таблице чекования. */
enum class CheckSort(val key: String, val label: String) {
    UNMARKED_FIRST("unmarked", "Не найденные сверху"),
    SOURCE("source", "Исходный порядок"),
    ASC("asc", "По возрастанию"),
    DESC("desc", "По убыванию");

    companion object {
        fun of(key: String?): CheckSort = values().firstOrNull { it.key == key } ?: SOURCE
    }
}

/** Итог поиска введённого значения по таблице чекования. */
sealed interface CheckResult {
    /** Совпадений нет. */
    data object NotFound : CheckResult

    /** Найдена ровно одна свободная строка — можно вносить значение. */
    data class Write(val row: CheckRow) : CheckResult

    /** Несколько подходящих строк — оператор выбирает, в какую вносить. */
    data class Choose(val candidates: List<CheckRow>) : CheckResult

    /** Все найденные строки уже заполнены — спросить «переписать / отказаться». */
    data class Duplicate(val row: CheckRow) : CheckResult
}

/**
 * Правила чекования списка (чистая логика, покрыта тестами):
 * загрузка таблицы из исходных строк, поиск значения, порядок строк.
 *
 * Поиск повторяет правила поиска по справочнику: сначала точное совпадение по включённым
 * столбцам, затем (в мягком режиме) вхождение части значения.
 */
object CheckRules {

    data class Table(val columns: List<String>, val rows: List<List<String>>)

    /**
     * Собирает таблицу из «сырых» строк файла: заголовки из [headerRow] (с 1),
     * значения колонок [colFrom]..[colTo] (0-based, включительно).
     */
    fun buildTable(rawRows: List<List<String>>, headerRow: Int, colFrom: Int, colTo: Int): Table? {
        if (rawRows.isEmpty()) return null
        val headerIndex = (headerRow - 1).coerceIn(0, rawRows.size - 1)
        val header = rawRows[headerIndex]
        if (header.isEmpty()) return null
        val from = colFrom.coerceIn(0, header.size - 1)
        val to = if (colTo < 0) header.size - 1 else colTo.coerceAtMost(header.size - 1)
        if (to < from) return null
        val columns = (from..to).map { i ->
            header.getOrElse(i) { "" }.trim().ifBlank { "Колонка ${i + 1}" }
        }
        val rows = ArrayList<List<String>>()
        for (r in (headerIndex + 1) until rawRows.size) {
            val line = rawRows[r]
            if (line.all { it.isBlank() }) continue
            rows.add((from..to).map { i -> line.getOrElse(i) { "" }.trim() })
        }
        return Table(columns, rows)
    }

    /** Поиск значения по включённым столбцам. */
    fun find(
        rows: List<CheckRow>,
        query: String,
        searchCols: List<Int>,
        hard: Boolean,
    ): List<CheckRow> {
        val q = query.trim().uppercase()
        val fields = searchCols.distinct()
        if (q.isEmpty() || fields.isEmpty()) return emptyList()
        val exact = rows.filter { row -> fields.any { row.cell(it).trim().uppercase() == q } }
        if (exact.isNotEmpty() || hard) return exact
        return rows.filter { row -> fields.any { row.cell(it).trim().uppercase().contains(q) } }
    }

    /**
     * Что делать с введённым значением:
     * одна свободная строка — писать; несколько — выбирать; все заполнены — спрашивать.
     */
    fun resolve(
        rows: List<CheckRow>,
        query: String,
        searchCols: List<Int>,
        hard: Boolean,
    ): CheckResult {
        val found = find(rows, query, searchCols, hard)
        if (found.isEmpty()) return CheckResult.NotFound
        val free = found.filter { !it.marked }
        return when {
            free.size == 1 -> CheckResult.Write(free[0])
            free.size > 1 -> CheckResult.Choose(free)
            found.size == 1 -> CheckResult.Duplicate(found[0])
            else -> CheckResult.Choose(found)
        }
    }

    /** Порядок строк для показа. */
    fun sorted(rows: List<CheckRow>, sort: CheckSort): List<CheckRow> = when (sort) {
        CheckSort.SOURCE, CheckSort.ASC -> rows.sortedBy { it.number }
        CheckSort.DESC -> rows.sortedByDescending { it.number }
        // не найденные сверху, внутри — по номеру
        CheckSort.UNMARKED_FIRST -> rows.sortedWith(compareBy({ it.marked }, { it.number }))
    }

    /** Заголовок строки для диалога выбора: номер и первые непустые значения. */
    fun rowCaption(row: CheckRow, columns: List<String>, limit: Int = 3): String {
        val values = columns.indices
            .mapNotNull { i -> row.cell(i).takeIf { it.isNotBlank() }?.let { columns[i] + ": " + it } }
            .take(limit)
        return "№ ${row.number}" + if (values.isEmpty()) "" else " — " + values.joinToString(", ")
    }

    /**
     * Столбцы поиска по умолчанию: сначала «серийные», инвентарные и номерные колонки,
     * затем любые другие — всего до трёх.
     */
    fun defaultSearchColumns(columns: List<String>): List<Int> {
        if (columns.isEmpty()) return emptyList()
        val priority = listOf("серийн", "инв", "номер", "наимен")
        val picked = LinkedHashSet<Int>()
        priority.forEach { key ->
            val index = columns.indexOfFirst { it.lowercase().contains(key) }
            if (index >= 0 && picked.size < 3) picked.add(index)
        }
        var i = 0
        while (picked.size < 3 && i < columns.size) {
            picked.add(i)
            i++
        }
        return picked.toList()
    }
}

/**
 * Текущая сессия чекования: таблица, поиск, порядок строк, настройки режима.
 * Хранится в памяти и сохраняется в `files/check_session.json`.
 */
object CheckList {


    var title: String = ""
    var sourceLabel: String = ""
    var columns: List<String> = emptyList()
    var rows: List<CheckRow> = emptyList()
    var searchCols: List<Int> = emptyList()
    var hard: Boolean = false
    var sort: CheckSort = CheckSort.SOURCE
    var sequential: Boolean = true

    /** Значение, пришедшее из сканера; экран забирает его и сбрасывает (сразу в разбор). */
    var pendingScan: String? = null

    /** Значение из сканера — только подставить в поле ввода (разовый цикл, без поиска). */
    var pendingField: String? = null

    /** Идентификатор сохранённой сессии чекования (файл `check_<id>.json`). */
    var sessionId: String = ""

    /** Запись в списке сохранённых сессий. */
    data class SessionEntry(
        val id: String,
        val name: String,
        val source: String,
        val marked: Int,
        val total: Int,
        val updatedAt: Long,
    )

    val total: Int get() = rows.size
    val markedCount: Int get() = rows.count { it.marked }

    fun isLoaded(): Boolean = rows.isNotEmpty() || columns.isNotEmpty()

    /** Новая таблица чекования: новая сессия, отметки сбрасываются. */
    fun start(title: String, sourceLabel: String, table: CheckRules.Table) {
        this.title = title
        this.sourceLabel = sourceLabel
        columns = table.columns
        rows = table.rows.mapIndexed { i, cells -> CheckRow(number = i + 1, cells = cells) }
        searchCols = CheckRules.defaultSearchColumns(table.columns)
        pendingScan = null
        sessionId = ""
    }

    fun mark(number: Int, value: String) {
        rows = rows.map { if (it.number == number) it.copy(mark = value) else it }
    }

    fun clearMark(number: Int) {
        rows = rows.map { if (it.number == number) it.copy(mark = "") else it }
    }

    fun clearMarks() {
        rows = rows.map { it.copy(mark = "") }
    }

    fun clearAll() {
        title = ""
        sourceLabel = ""
        columns = emptyList()
        rows = emptyList()
        searchCols = emptyList()
        pendingScan = null
        sessionId = ""
    }

    fun visibleRows(): List<CheckRow> = CheckRules.sorted(rows, sort)

    // ------------------------------------------------------------------ хранение

    fun toJson(): JSONObject {
        val rowsArr = JSONArray()
        rows.forEach { row ->
            rowsArr.put(
                JSONObject().apply {
                    put("n", row.number)
                    put("c", JSONArray(row.cells))
                    if (row.mark.isNotBlank()) put("m", row.mark)
                }
            )
        }
        return JSONObject().apply {
            put("v", 2)
            put("id", sessionId)
            put("title", title)
            put("source", sourceLabel)
            put("columns", JSONArray(columns))
            put("rows", rowsArr)
            put("search", JSONArray(searchCols))
            put("hard", hard)
            put("sort", sort.key)
            put("seq", sequential)
        }
    }

    fun fromJson(o: JSONObject) {
        sessionId = o.optString("id")
        title = o.optString("title")
        sourceLabel = o.optString("source")
        val cols = ArrayList<String>()
        o.optJSONArray("columns")?.let { arr -> for (i in 0 until arr.length()) cols.add(arr.optString(i)) }
        columns = cols
        val parsed = ArrayList<CheckRow>()
        o.optJSONArray("rows")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val cells = ArrayList<String>()
                r.optJSONArray("c")?.let { c -> for (k in 0 until c.length()) cells.add(c.optString(k)) }
                parsed.add(
                    CheckRow(
                        number = r.optInt("n", i + 1),
                        cells = cells,
                        mark = r.optString("m"),
                    )
                )
            }
        }
        rows = parsed
        val search = ArrayList<Int>()
        o.optJSONArray("search")?.let { arr -> for (i in 0 until arr.length()) search.add(arr.optInt(i)) }
        searchCols = search.filter { it in cols.indices }
        hard = o.optBoolean("hard", false)
        sort = CheckSort.of(o.optString("sort"))
        sequential = o.optBoolean("seq", true)
    }

    /** Сохраняет сессию в `files/check_<id>.json` и обновляет список сессий. */
    fun save(context: Context) {
        if (!isLoaded()) return
        if (sessionId.isBlank()) sessionId = java.util.UUID.randomUUID().toString()
        runCatching {
            fileOf(context, sessionId).writeText(toJson().toString(), Charsets.UTF_8)
            putSession(context, SessionEntry(sessionId, title, sourceLabel, markedCount, total, System.currentTimeMillis()))
        }
    }

    /** Загружает последнюю сохранённую сессию (совместимо со старым `check_session.json`). */
    fun load(context: Context) {
        val legacy = File(context.filesDir, LEGACY_FILE)
        if (legacy.exists()) {
            runCatching {
                fromJson(JSONObject(legacy.readText(Charsets.UTF_8)))
                sessionId = ""
                save(context)
                legacy.delete()
            }
            return
        }
        val last = sessions(context).maxByOrNull { it.updatedAt } ?: return
        open(context, last.id)
    }

    /** Сохранённые сессии чекования, свежие сверху. */
    fun sessions(context: Context): List<SessionEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_INDEX, null) ?: return emptyList()
        val out = ArrayList<SessionEntry>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    SessionEntry(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        source = o.optString("source"),
                        marked = o.optInt("marked", 0),
                        total = o.optInt("total", 0),
                        updatedAt = o.optLong("updated", 0),
                    )
                )
            }
        }
        return out.filter { fileOf(context, it.id).exists() }.sortedByDescending { it.updatedAt }
    }

    /** Открывает сохранённую сессию для дозаполнения. */
    fun open(context: Context, id: String): Boolean {
        val file = fileOf(context, id)
        if (!file.exists()) return false
        return runCatching {
            fromJson(JSONObject(file.readText(Charsets.UTF_8)))
            sessionId = id
            pendingScan = null
            true
        }.getOrDefault(false)
    }

    /** Удаляет текущую сессию (файл и запись в списке). */
    fun delete(context: Context) {
        val id = sessionId
        clearAll()
        if (id.isNotBlank()) deleteSession(context, id)
    }

    fun deleteSession(context: Context, id: String) {
        fileOf(context, id).delete()
        removeSession(context, id)
        if (sessionId == id) sessionId = ""
    }

    private fun fileOf(context: Context, id: String): File =
        File(context.filesDir, "check_$id.json")

    private fun putSession(context: Context, entry: SessionEntry) {
        val entries = sessions(context).filter { it.id != entry.id }.toMutableList()
        entries.add(entry)
        putIndex(context, entries)
    }

    private fun removeSession(context: Context, id: String) {
        putIndex(context, sessions(context).filter { it.id != id })
    }

    private fun putIndex(context: Context, entries: List<SessionEntry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("name", e.name)
                    put("source", e.source)
                    put("marked", e.marked)
                    put("total", e.total)
                    put("updated", e.updatedAt)
                }
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_INDEX, arr.toString()).apply()
    }
}

private const val LEGACY_FILE = "check_session.json"
private const val PREFS = "check_sessions"
private const val KEY_INDEX = "index"
