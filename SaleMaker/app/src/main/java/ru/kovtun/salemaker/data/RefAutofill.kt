package ru.kovtun.salemaker.data

import android.content.Context

/** Поля справочника, доступные для автоподстановки в таблицу «Сбор данных». */
object RefFields {
    val list = listOf(
        "serial" to "Серийный номер",
        "pp" to "Номер п/п",
        "type" to "Тип оборудования",
        "name" to "Наименование",
        "inv" to "Инвентарный номер",
        "cost" to "Остаточная стоимость",
        "date" to "Дата",
        "place" to "Местонахождение",
        "os" to "На балансе",
        "act" to "Акт",
    )

    fun label(key: String): String = list.firstOrNull { it.first == key }?.second ?: key

    fun value(row: RefRow, key: String): String = when (key) {
        "serial" -> row.serial
        "pp" -> row.pp
        "type" -> row.type
        "name" -> row.name
        "inv" -> row.inv
        "cost" -> row.cost
        "date" -> row.date
        "place" -> row.place
        "os" -> row.os
        "act" -> row.act
        else -> ""
    }

    /** Строка справочника как запись «колонка → значение» — единый вид с загруженной таблицей. */
    fun rowMap(row: RefRow): Map<String, String> = linkedMapOf(
        "serial" to row.serial,
        "pp" to row.pp,
        "type" to row.type,
        "name" to row.name,
        "inv" to row.inv,
        "cost" to row.cost,
        "date" to row.date,
        "place" to row.place,
        "os" to row.os,
        "act" to row.act,
    )
}

/**
 * Совпадение значения источника с записью источника по правилу поиска.
 * Вынесено отдельно, чтобы правила «жёстко/мягко» проверялись одинаково и были покрыты тестами.
 */
object AutoMatch {

    /** Совпадает ли [src] с одной из колонок поиска записи [row]. */
    fun accepts(
        searchColumns: List<String>,
        row: Map<String, String>,
        src: String,
        exact: Boolean,
    ): Boolean {
        val value = src.trim()
        if (value.isEmpty()) return false
        return searchColumns.any { column ->
            val cell = row[column].orEmpty().trim()
            if (cell.isEmpty()) false
            else if (exact) cell.equals(value, ignoreCase = true)
            else cell.contains(value, ignoreCase = true)
        }
    }
}

/**
 * Автоподстановка значений в таблицу «Сбор данных» по правилу [AutoFill].
 *
 * Источник — справочник комплекта либо загруженный файл Excel/CSV (лист, строка заголовков).
 * Ищем значение входного столбца по колонкам [AutoFill.searchColumns] в заданном порядке,
 * жёстко или мягко. Подставляем выбранные колонки в столбцы таблицы.
 *
 * Если поиск неоднозначен (несколько записей), ручной поиск возвращает все — пользователь
 * выбирает нужную ([pick]); выбор действует, пока значение в источнике не изменилось.
 * Результаты кешируются: на каждый уникальный набор «правило + колонка + текст» — один запрос.
 */
class RefAutofill(private val store: Store, private val kitId: String?) {

    private val cache = HashMap<String, String>()

    /** Выбранная вручную запись и значение источника, при котором сделан выбор. */
    private var pickedRow: Map<String, String>? = null
    private var pickedSource: String = ""

    fun clear() {
        cache.clear()
        pickedRow = null
        pickedSource = ""
    }

    /** Загруженная таблица источника (для формы настроек и таблицы). */
    fun table(context: Context, fill: AutoFill): AutoFillSource.Table? =
        if (fill.isTableSource()) AutoFillSource.load(context, fill) else null

    /** Колонки источника: поля справочника или заголовки загруженной таблицы. */
    fun columns(context: Context, fill: AutoFill): List<String> =
        if (fill.isTableSource()) table(context, fill)?.headers.orEmpty()
        else RefFields.list.map { it.first }

    /** Подпись колонки для интерфейса. */
    fun columnLabel(fill: AutoFill, key: String): String =
        if (fill.isTableSource()) key else RefFields.label(key)

    /** Все записи источника, подходящие под правило. */
    fun matches(context: Context, fill: AutoFill, source: String): List<Map<String, String>> {
        val src = source.trim()
        if (src.isEmpty() || !fill.enabled) return emptyList()
        return if (fill.isTableSource()) {
            val loaded = table(context, fill) ?: return emptyList()
            loaded.rows.filter { row ->
                AutoMatch.accepts(fill.searchColumns, row, src, fill.exact)
            }.take(200)
        } else {
            val kit = kitId ?: return emptyList()
            store.findReferenceMulti(kit, src, fill.searchColumns, exactOnly = fill.exact)
                .map { RefFields.rowMap(it) }
        }
    }

    /** Значение колонки [field] для найденной записи (пусто — не найдено). */
    fun value(context: Context, fill: AutoFill, field: AutoField, source: String): String {
        val src = source.trim()
        if (src.isEmpty() || !fill.enabled) return ""
        val key = "${fill.title}|${field.key}|${fill.searchColumns}|${fill.exact}|${src.uppercase()}"
        cache[key]?.let { return it }
        val row = rowFor(context, fill, src) ?: return ""
        val result = row[field.key].orEmpty()
        if (result.isNotBlank()) cache[key] = result
        return result
    }

    /** Ручной выбор записи из найденных: значения всех столбцов берутся из неё. */
    fun pick(row: Map<String, String>, source: String) {
        pickedRow = row
        pickedSource = source.trim()
        cache.clear()
    }

    fun pickedRow(): Map<String, String>? = pickedRow

    /** Значение из выбранной вручную записи (для превью в окне правки). */
    fun pickedValue(key: String): String = pickedRow?.get(key).orEmpty()

    private fun rowFor(context: Context, fill: AutoFill, src: String): Map<String, String>? {
        val manual = pickedRow
        if (manual != null) {
            if (pickedSource.equals(src, ignoreCase = true)) return manual
            pickedRow = null
            pickedSource = ""
            cache.clear()
        }
        return matches(context, fill, src).firstOrNull()
    }
}
