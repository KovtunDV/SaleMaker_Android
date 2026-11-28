package ru.kovtun.salemaker.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Произвольный список из пакета АПК (`custom_list`, файл `registry.csv`) как **таблица**,
 * а не как записи реестра.
 *
 * Такой список:
 * - сохраняется в «Сбор данных» отдельной таблицей произвольной ширины (84 колонки — норма);
 * - дублируется в рабочую папку (`<Имя>.csv` и `<Имя>.json`), поэтому его можно открыть
 *   в Excel и указать как источник таблицы в правилах автоподстановки («использовать как справочник»);
 * - открывается на дополнение: можно добавлять строки и править значения.
 */
data class DataList(
    val id: String,
    val name: String,
    val columns: List<String>,
    val rows: List<List<String>>,
    /** Имя файла в пакете (обычно `registry.csv`). */
    val sourceFile: String = "",
    /** Комплект, из которого пришёл список. */
    val kitId: String = "",
    val importedAt: Long = 0,
    val updatedAt: Long = 0,
) {

    fun toJson(): JSONObject {
        val rowsArr = JSONArray()
        rows.forEach { row -> rowsArr.put(JSONArray(row)) }
        return JSONObject().apply {
            put("kind", DataTables.KIND_LIST)
            put("v", 1)
            put("id", id)
            put("name", name)
            put("columns", JSONArray(columns))
            put("rows", rowsArr)
            put("source", sourceFile)
            put("kit", kitId)
            put("imported", importedAt)
            put("updated", if (updatedAt > 0) updatedAt else System.currentTimeMillis())
        }
    }

    /** Строка [index] с количеством ячеек ровно по числу колонок. */
    fun rowAt(index: Int): List<String> {
        val row = rows.getOrNull(index) ?: return List(columns.size) { "" }
        return List(columns.size) { row.getOrElse(it) { "" } }
    }

    fun csvText(): String {
        val sb = StringBuilder("\ufeff")
        sb.append(columns.joinToString(";") { q(it) }).append("\r\n")
        rows.forEach { row ->
            sb.append(List(columns.size) { c -> q(row.getOrElse(c) { "" }) }.joinToString(";")).append("\r\n")
        }
        return sb.toString()
    }

    private fun q(v: String): String {
        val value = v.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()

        fun fromJson(o: JSONObject): DataList {
            val columns = ArrayList<String>()
            o.optJSONArray("columns")?.let { arr ->
                for (i in 0 until arr.length()) columns.add(arr.optString(i))
            }
            val rows = ArrayList<List<String>>()
            o.optJSONArray("rows")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONArray(i) ?: continue
                    val row = ArrayList<String>()
                    for (c in 0 until r.length()) row.add(r.optString(c))
                    rows.add(row)
                }
            }
            return DataList(
                id = o.optString("id").ifBlank { newId() },
                name = o.optString("name"),
                columns = columns,
                rows = rows,
                sourceFile = o.optString("source"),
                kitId = o.optString("kit"),
                importedAt = o.optLong("imported", 0),
                updatedAt = o.optLong("updated", 0),
            )
        }
    }
}

/** Хранение загруженных списков: внутренняя память, рабочая папка, список таблиц. */
object DataLists {

    data class SaveResult(val id: String, val name: String, val inFolder: Boolean, val folderLabel: String)

    /** Сохраняет список (и CSV-копию) и добавляет его в список таблиц «Сбора данных». */
    fun save(context: Context, list: DataList): SaveResult {
        val now = System.currentTimeMillis()
        val model = list.copy(updatedAt = now)
        DataTables.modelFile(context, model.id).writeText(model.toJson().toString(), Charsets.UTF_8)
        DataTables.csvFile(context, model.id).writeText(model.csvText(), Charsets.UTF_8)

        var inFolder = false
        val folder = DataTables.folderLabel(context)
        if (folder.isNotEmpty()) {
            val safe = DataTables.sanitize(model.name)
            val csvOk = DataTables.writeFileToFolder(
                context, "$safe.csv", "text/csv", model.csvText().toByteArray(Charsets.UTF_8)
            )
            val jsonOk = DataTables.writeFileToFolder(
                context, "$safe.json", "application/json", model.toJson().toString().toByteArray(Charsets.UTF_8)
            )
            inFolder = csvOk && jsonOk
        }
        DataTables.putEntry(
            context,
            DataTables.Entry(
                id = model.id,
                name = model.name,
                cols = model.columns.size,
                rows = model.rows.size,
                updatedAt = model.updatedAt,
                inFolder = inFolder,
                kind = DataTables.KIND_LIST,
            )
        )
        return SaveResult(model.id, model.name, inFolder, folder)
    }

    fun load(context: Context, id: String): DataList? {
        val file = DataTables.modelFile(context, id)
        if (!file.exists()) return null
        return runCatching { DataList.fromJson(JSONObject(file.readText(Charsets.UTF_8))) }.getOrNull()
    }

    fun delete(context: Context, id: String) {
        DataTables.modelFile(context, id).delete()
        DataTables.csvFile(context, id).delete()
        DataTables.removeEntry(context, id)
    }

    fun lists(context: Context): List<DataTables.Entry> =
        DataTables.list(context).filter { it.kind == DataTables.KIND_LIST }

    /** Список с таким названием (без учёта регистра) — для «дополнить существующий». */
    fun findByName(context: Context, name: String): DataTables.Entry? {
        val key = name.trim().lowercase()
        if (key.isEmpty()) return null
        return lists(context).firstOrNull { it.name.trim().lowercase() == key }
    }
}
