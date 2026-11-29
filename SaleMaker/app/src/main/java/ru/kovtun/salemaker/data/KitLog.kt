package ru.kovtun.salemaker.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Протоколы приёма пакетов АПК: что и когда принимали.
 *
 * Хранится в SharedPreferences (последние [MAX] записей, новые сверху) — показывается
 * в «Настройки → Приём пакетов» под кнопкой приёма.
 */
object KitLog {

    private const val PREFS = "kit_log"
    private const val KEY = "list"
    private const val MAX = 25

    data class Entry(
        val at: Long,
        val type: String,
        val kitId: String,
        val city: String,
        val summary: String,
        val warnings: List<String>,
        val ok: Boolean,
    ) {
        /** Строка «28.11.2026 17:20 · Полный пакет · Мурманск». */
        fun title(): String = buildString {
            append(java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale("ru")).format(java.util.Date(at)))
            if (type.isNotBlank()) append(" · ").append(type)
            if (city.isNotBlank()) append(" · ").append(city)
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
                val warnings = ArrayList<String>()
                o.optJSONArray("warnings")?.let { w -> for (k in 0 until w.length()) warnings.add(w.optString(k)) }
                out.add(
                    Entry(
                        at = o.optLong("at", 0),
                        type = o.optString("type"),
                        kitId = o.optString("kit"),
                        city = o.optString("city"),
                        summary = o.optString("summary"),
                        warnings = warnings,
                        ok = o.optBoolean("ok", true),
                    )
                )
            }
        }
        return out.sortedByDescending { it.at }
    }

    fun add(context: Context, entry: Entry) {
        val items = ArrayList<JSONObject>()
        list(context).take(MAX - 1).forEach { e ->
            items.add(
                JSONObject().apply {
                    put("at", e.at)
                    put("type", e.type)
                    put("kit", e.kitId)
                    put("city", e.city)
                    put("summary", e.summary)
                    put("ok", e.ok)
                    put("warnings", JSONArray(e.warnings))
                }
            )
        }
        items.add(
            0,
            JSONObject().apply {
                put("at", entry.at)
                put("type", entry.type)
                put("kit", entry.kitId)
                put("city", entry.city)
                put("summary", entry.summary)
                put("ok", entry.ok)
                put("warnings", JSONArray(entry.warnings))
            }
        )
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    /** Протокол успешного приёма по отчёту импортёра. */
    fun fromReport(report: KitImporter.Report): Entry = Entry(
        at = System.currentTimeMillis(),
        type = report.manifest.typeLabel,
        kitId = report.manifest.kitId,
        city = report.manifest.city.ifBlank { report.kit?.city.orEmpty() },
        summary = report.summary(),
        warnings = report.warnings,
        ok = true,
    )

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
