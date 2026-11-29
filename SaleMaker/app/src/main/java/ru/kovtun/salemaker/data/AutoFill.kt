package ru.kovtun.salemaker.data

import org.json.JSONArray
import org.json.JSONObject

/** Столбец, который подставляется в таблицу «Сбора данных» по найденной записи. */
data class AutoField(
    /** Ключ в источнике: поле справочника (serial/pp/…) или имя колонки таблицы. */
    val key: String,
    /** Заголовок столбца в таблице: ведущий префикс + имя колонки источника. */
    val title: String,
    /** Отдельно для каждого столбца: проверять дублирование значений. */
    val dupCheck: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("title", title)
        put("dup", dupCheck)
    }

    companion object {
        fun fromJson(o: JSONObject): AutoField {
            val key = o.optString("key")
            return AutoField(
                key = key,
                title = o.optString("title").ifBlank { key },
                dupCheck = o.optBoolean("dup", false),
            )
        }
    }
}

/**
 * Автозаполнение таблицы «Сбора данных» — одно правило на таблицу.
 *
 * Где искать:
 *  - [SOURCE_REFERENCE] — справочник активного комплекта (поля [RefFields]);
 *  - [SOURCE_TABLE] — загруженный файл Excel/CSV: [uri] (SAF), лист [sheet] для Excel,
 *    строка названий колонок [headerRow] (по умолчанию первая).
 *
 * Затем: по каким столбцам и в каком порядке искать ([searchColumns], порядок = приоритет),
 * как искать ([exact]: жёсткий/мягкий) и какие колонки подставить ([fields]) — их названия
 * в таблице = [prefix] + имя колонки источника; дубли проверяются по каждому столбцу отдельно.
 *
 * @param srcCol индекс столбца ввода, значение которого ищем
 */
data class AutoFill(
    var title: String = "Автозаполнение",
    var prefix: String = "",
    var srcCol: Int = 0,
    var source: String = SOURCE_REFERENCE,
    var uri: String = "",
    var fileName: String = "",
    var sheet: String = "",
    var headerRow: Int = 1,
    var searchColumns: List<String> = listOf("serial", "pp"),
    var exact: Boolean = false,
    /**
     * Показывать найденные значения для просмотра перед подстановкой.
     * Если найдено несколько записей — плашка показывается всегда, независимо от настройки.
     */
    var review: Boolean = false,
    var fields: List<AutoField> = emptyList(),
) {

    val enabled: Boolean get() = fields.isNotEmpty()

    /**
     * Нужно ли показывать плашку просмотра найденных данных:
     * несколько совпадений — всегда, одно — только при включённой настройке [review].
     */
    fun needsReview(found: Int): Boolean = found > 1 || (review && found > 0)

    /**
     * Правило с переопределённым режимом поиска и столбцами — так флажки в окне правки ячейки
     * («Жёсткий», выбранные столбцы) действуют и на автозаполнение, а не только на справочник.
     */
    fun withSearch(exactOverride: Boolean, columns: List<String>): AutoFill =
        copy(exact = exactOverride, searchColumns = columns.ifEmpty { searchColumns })

    fun isTableSource(): Boolean = source == SOURCE_TABLE

    /** Короткое описание источника для карточки настройки. */
    fun sourceLabel(): String = when {
        isTableSource() -> {
            val name = fileName.ifBlank { "файл не выбран" }
            if (sheet.isNotBlank()) "$name · лист «$sheet»" else name
        }
        else -> "Справочник АПК"
    }

    /** Заголовок столбца: ведущий префикс + имя колонки источника. */
    fun titleFor(column: String): String = prefix + column

    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("prefix", prefix)
        put("src", srcCol)
        put("review", review)
        put("source", source)
        put("uri", uri)
        put("file", fileName)
        put("sheet", sheet)
        put("headerRow", headerRow)
        put("search", JSONArray(searchColumns))
        put("exact", exact)
        put("fields", JSONArray().apply { fields.forEach { put(it.toJson()) } })
    }

    companion object {
        const val SOURCE_REFERENCE = "reference"
        const val SOURCE_TABLE = "table"

        /** Сколько колонок можно задействовать в поиске (порядок = приоритет). */
        const val MAX_SEARCH = 5

        /** Тап по колонке: включение/выключение в правиле поиска, порядок = порядок включения. */
        fun toggleSearch(selected: List<String>, key: String): List<String> = when {
            key in selected -> if (selected.size == 1) selected else selected - key
            selected.size >= MAX_SEARCH -> selected
            else -> selected + key
        }

        /** Итог чистки правила после смены источника/колонок. */
        data class Cleaned(
            val searchColumns: List<String>,
            val fields: List<AutoField>,
            /** Сколько столбцов подстановки удалено как неактуальные. */
            val dropped: Int,
        )

        /**
         * Смена источника («Где искать») или набора его колонок: убираем из правила
         * неактуальные столбцы поиска и столбцы подстановки — их больше нет в источнике.
         * Если колонки источника неизвестны (не выбран файл) — правило не меняется.
         */
        fun clean(
            searchColumns: List<String>,
            fields: List<AutoField>,
            columns: List<String>,
        ): Cleaned {
            if (columns.isEmpty()) return Cleaned(searchColumns, fields, 0)
            val known = columns.toSet()
            val search = searchColumns.filter { it in known }.ifEmpty { listOf(columns.first()) }
            val kept = fields.filter { it.key in known }
            return Cleaned(search, kept, fields.size - kept.size)
        }

        fun fromJson(o: JSONObject): AutoFill = AutoFill(
            title = o.optString("title", "Автозаполнение"),
            prefix = o.optString("prefix"),
            srcCol = o.optInt("src", 0),
            source = if (o.optString("source") == SOURCE_TABLE) SOURCE_TABLE else SOURCE_REFERENCE,
            uri = o.optString("uri"),
            fileName = o.optString("file"),
            sheet = o.optString("sheet"),
            headerRow = o.optInt("headerRow", 1).coerceAtLeast(1),
            searchColumns = readColumns(o.optJSONArray("search")).ifEmpty {
                if (o.optString("source") == SOURCE_TABLE) emptyList() else listOf("serial", "pp")
            },
            exact = o.optBoolean("exact", false),
            review = o.optBoolean("review", false),
            fields = readFields(o.optJSONArray("fields")),
        )

        /** Совместимость: раньше на таблицу можно было задать несколько автоподстановок. */
        fun fromLegacyAutos(autos: JSONArray): AutoFill {
            if (autos.length() == 0) return AutoFill()
            val first = autos.optJSONObject(0) ?: return AutoFill()
            val fields = ArrayList<AutoField>()
            for (i in 0 until autos.length()) {
                val a = autos.optJSONObject(i) ?: continue
                val key = a.optString("field").ifBlank { "name" }
                fields.add(
                    AutoField(
                        key = key,
                        title = a.optString("title").ifBlank { RefFields.label(key) },
                        dupCheck = a.optBoolean("dup", false),
                    )
                )
            }
            return AutoFill(
                srcCol = first.optInt("src", 0),
                searchColumns = readColumns(first.optJSONArray("search")).ifEmpty {
                    val legacy = first.optString("keyField").ifBlank {
                        if (first.optBoolean("bySerial", true)) "serial" else "pp"
                    }
                    listOf(legacy)
                },
                exact = first.optBoolean("exact", false),
                fields = fields,
            )
        }

        private fun readColumns(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                arr.optString(i).takeIf { it.isNotBlank() }
            }
        }

        private fun readFields(arr: JSONArray?): List<AutoField> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { AutoField.fromJson(it) }
            }
        }
    }
}
