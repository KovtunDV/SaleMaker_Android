package ru.kovtun.salemaker.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import ru.kovtun.salemaker.AutoColumn
import ru.kovtun.salemaker.DataDraft
import java.util.UUID

/**
 * Шаблоны настроек таблицы «Сбор данных»: число столбцов, их названия, флажки дублей,
 * дополнительные столбцы автоподстановки, режим сканирования и блок.
 *
 * Сохраняются в SharedPreferences приложения и предлагаются при создании новой таблицы.
 */
object DataTemplates {

    private const val PREFS = "data_templates"
    private const val KEY = "list"

    data class Entry(
        val id: String,
        val name: String,
        val cols: Int,
        val autos: Int,
        val updatedAt: Long,
        val titles: List<String> = emptyList(),
    ) {
        /** Понятное описание содержимого: какие столбцы и сколько доп. столбцов. */
        fun summary(): String {
            val names = (0 until cols).map { i ->
                titles.getOrNull(i)?.trim().orEmpty().ifBlank { "Столбец ${i + 1}" }
            }
            val auto = if (autos > 0) " · доп. столбцов: $autos" else ""
            return names.joinToString(", ") + auto
        }
    }

    fun list(context: Context): List<Entry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return emptyList()
        val out = ArrayList<Entry>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val titlesArr = o.optJSONArray("titles") ?: JSONArray()
                val titles = ArrayList<String>()
                for (t in 0 until titlesArr.length()) titles.add(titlesArr.optString(t))
                out.add(
                    Entry(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        cols = o.optInt("cols", 1),
                        autos = o.optJSONArray("autos")?.length() ?: 0,
                        updatedAt = o.optLong("updated", 0),
                        titles = titles,
                    )
                )
            }
        }
        return out.sortedBy { it.name }
    }

    private fun read(context: Context): MutableList<JSONObject> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return ArrayList()
        val out = ArrayList<JSONObject>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    private fun write(context: Context, items: List<JSONObject>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    /** Сохраняет набор настроек под именем; одноимённый шаблон заменяется. */
    fun save(
        context: Context,
        name: String,
        cols: Int,
        titles: List<String>,
        dup: List<Boolean>,
        autos: List<AutoColumn>,
        sequential: Boolean,
        block: Int,
    ): Entry {
        val clean = name.trim().ifBlank { "Шаблон" }
        val items = read(context).filter { it.optString("name") != clean }.toMutableList()
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val autosArr = JSONArray()
        autos.forEach { a ->
            autosArr.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("title", a.title)
                    put("src", a.srcCol)
                    put("keyField", a.keyField)
                    put("field", a.field)
                    put("dup", a.dupCheck)
                }
            )
        }
        items.add(
            JSONObject().apply {
                put("id", id)
                put("name", clean)
                put("cols", cols)
                put("titles", JSONArray(titles))
                put("dup", JSONArray(dup))
                put("autos", autosArr)
                put("seq", sequential)
                put("block", block)
                put("updated", now)
            }
        )
        write(context, items)
        return Entry(id, clean, cols, autos.size, now, titles)
    }

    fun delete(context: Context, id: String) {
        write(context, read(context).filter { it.optString("id") != id })
    }

    /** Применяет шаблон к текущей (обычно только что созданной) таблице. */
    fun apply(context: Context, id: String): Boolean {
        val item = read(context).firstOrNull { it.optString("id") == id } ?: return false
        return runCatching {
            DataDraft.newTable()
            DataDraft.cols = item.optInt("cols", 2).coerceIn(1, DataDraft.MAX_COLS)
            DataDraft.ensure()

            val titles = item.optJSONArray("titles") ?: JSONArray()
            for (i in 0 until minOf(titles.length(), DataDraft.cols)) {
                DataDraft.colTitles[i] = titles.optString(i)
            }
            val dup = item.optJSONArray("dup") ?: JSONArray()
            for (i in 0 until minOf(dup.length(), DataDraft.cols)) {
                DataDraft.inputDup[i] = dup.optBoolean(i)
            }

            DataDraft.autoCols.clear()
            val autos = item.optJSONArray("autos") ?: JSONArray()
            for (i in 0 until autos.length()) {
                val a = autos.optJSONObject(i) ?: continue
                DataDraft.autoCols.add(
                    AutoColumn(
                        id = a.optString("id").ifBlank { UUID.randomUUID().toString() },
                        title = a.optString("title", "Столбец"),
                        srcCol = a.optInt("src", 0).coerceIn(0, DataDraft.cols - 1),
                        keyField = a.optString("keyField", "serial"),
                        field = a.optString("field", "name"),
                        dupCheck = a.optBoolean("dup", false),
                    )
                )
            }
            DataDraft.sequential = item.optBoolean("seq", true)
            DataDraft.block = item.optInt("block", 0).coerceAtLeast(0)
            DataDraft.updatedAt = System.currentTimeMillis()
            true
        }.getOrDefault(false)
    }
}
